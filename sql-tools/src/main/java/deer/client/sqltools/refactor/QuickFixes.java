package deer.client.sqltools.refactor;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import deer.client.sql.TokenType;
import deer.client.sqltools.CatalogView;
import deer.client.sqltools.ColumnRef;
import deer.client.sqltools.TableRef;
import deer.client.sqltools.refactor.SqlOutline.Block;
import deer.client.sqltools.refactor.SqlOutline.Item;
import deer.client.sqltools.refactor.SqlOutline.Ref;
import deer.client.sqltools.refactor.SqlOutline.Source;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Le correzioni rapide: nascono dalla struttura della query e dal catalogo già in memoria, cambiano
 * solo il testo e non eseguono nulla. Nei dialetti senza una grammatica completa si offrono solo
 * quelle che non chiedono di capire a fondo la query.
 */
public final class QuickFixes {
    /** Le azioni. */
    public enum Kind {
        EXPAND_STAR, QUALIFY, ADD_ALIAS, EQ_NULL, COMMA_JOIN, ORDER_NUMBER
    }

    /** Perché un'azione non si può fare. */
    public enum Reason {
        CATALOG_NOT_LOADED, AMBIGUOUS_COLUMN, UNKNOWN_SOURCE
    }

    /** Un pezzo di testo da sostituire, nelle posizioni dello script. */
    public record Edit(int start, int end, String text) {}

    /**
     * @param edits le modifiche, vuote se l'azione non è disponibile
     * @param unavailable perché non è disponibile, o {@code null}
     */
    public record Fix(Kind kind, List<Edit> edits, Reason unavailable) {
        /** Vero se dopo la correzione la query può dare un risultato diverso. */
        public boolean changesResult() {
            return kind == Kind.EQ_NULL;
        }
    }

    private static final Set<String> FULL_GRAMMAR = Set.of("postgresql", "oracle", "sqlite");
    private static final Set<Kind> SAFE = Set.of(Kind.ADD_ALIAS, Kind.EQ_NULL, Kind.ORDER_NUMBER);

    private final SqlFlavor flavor;
    private final CatalogView catalog;
    private final UnaryOperator<String> quote;

    public QuickFixes(SqlFlavor flavor, CatalogView catalog, UnaryOperator<String> quote) {
        this.flavor = flavor;
        this.catalog = catalog == null ? CatalogView.EMPTY : catalog;
        this.quote = quote;
    }

    /** Il testo con le modifiche applicate. */
    public static String apply(String text, List<Edit> edits) {
        StringBuilder out = new StringBuilder(text);
        edits.stream().sorted(Comparator.comparingInt(Edit::start).thenComparingInt(Edit::end).reversed())
                .forEach(e -> out.replace(e.start(), e.end(), e.text()));
        return out.toString();
    }

    /** Vero se in questo dialetto si offre anche la rinomina. */
    public boolean fullGrammar() {
        return FULL_GRAMMAR.contains(flavor.name());
    }

    private record Found(int from, int to, Fix fix) {}

    /** Le azioni disponibili nel punto del cursore. */
    public List<Fix> at(String script, int caret) {
        Optional<SqlStatement> statement = statementAt(script, caret);
        if (statement.isEmpty()) {
            return List.of();
        }
        int offset = statement.get().start();
        Map<Kind, Fix> out = new LinkedHashMap<>();
        for (Found f : find(statement.get().text())) {
            if (caret - offset >= f.from() && caret - offset <= f.to()) {
                out.putIfAbsent(f.fix().kind(), shift(f.fix(), offset));
            }
        }
        return List.copyOf(out.values());
    }

    /** Le modifiche di «Correggi tutti nello script» per un tipo di azione. */
    public List<Edit> all(String script, Kind kind) {
        List<Edit> out = new ArrayList<>();
        for (SqlStatement s : new SqlScriptSplitter(flavor).split(script)) {
            List<Edit> here = new ArrayList<>();
            for (Found f : find(s.text())) {
                List<Edit> edits = shift(f.fix(), s.start()).edits();
                // Due correzioni sullo stesso testo: vale la prima.
                if (f.fix().kind() == kind && edits.stream().noneMatch(e -> here.stream()
                        .anyMatch(o -> e.start() < o.end() && o.start() < e.end() || e.equals(o)))) {
                    here.addAll(edits);
                }
            }
            out.addAll(here);
        }
        return out;
    }

    Optional<SqlStatement> statementAt(String script, int caret) {
        SqlStatement best = null;
        for (SqlStatement s : new SqlScriptSplitter(flavor).split(script)) {
            if (s.start() <= caret) {
                best = s;
            }
        }
        // Dopo il punto e virgola della stessa riga il cursore è ancora sull'istruzione.
        if (best == null || caret > best.end() && script.substring(best.end(), caret).contains("\n")) {
            return Optional.empty();
        }
        return Optional.of(best);
    }

    private static Fix shift(Fix fix, int by) {
        return new Fix(fix.kind(), fix.edits().stream()
                .map(e -> new Edit(e.start() + by, e.end() + by, e.text())).toList(), fix.unavailable());
    }

    private List<Found> find(String sql) {
        SqlOutline o = new SqlOutline(sql, flavor);
        List<Found> out = new ArrayList<>();
        if (!o.balanced) {
            return out;
        }
        equalsNull(o, out);
        for (Block b : o.blocks) {
            addAlias(o, b, out);
            orderNumber(o, b, out);
            if (fullGrammar()) {
                expandStar(o, b, out);
                qualify(o, b, out);
                commaJoin(o, b, out);
            }
        }
        if (!fullGrammar()) {
            out.removeIf(f -> !SAFE.contains(f.fix().kind()));
        }
        return out;
    }

    private static Found found(SqlOutline o, int first, int last, Kind kind, List<Edit> edits) {
        return new Found(o.t.get(first).start(), o.t.get(last).end(), new Fix(kind, edits, null));
    }

    private static Found refused(SqlOutline o, int first, int last, Kind kind, Reason why) {
        return new Found(o.t.get(first).start(), o.t.get(last).end(), new Fix(kind, List.of(), why));
    }

    private static Edit replace(SqlOutline o, int first, int last, String text) {
        return new Edit(o.t.get(first).start(), o.t.get(last).end(), text);
    }

    // ------------------------------------------------------------ = NULL

    private static void equalsNull(SqlOutline o, List<Found> out) {
        for (int i = 1; i < o.t.size(); i++) {
            if (!o.word(i).equals("NULL")) {
                continue;
            }
            int op = i - 1;
            while (op > 0 && o.t.get(op - 1).type() == TokenType.OPERATOR
                    && o.t.get(op - 1).end() == o.t.get(op).start() && "<!^".contains(o.t.get(op - 1).text())) {
                op--;
            }
            String operator = o.sql.substring(o.t.get(op).start(), o.t.get(i - 1).end());
            String replacement = switch (operator) {
                case "=" -> "IS NULL";
                case "<>", "!=", "^=" -> "IS NOT NULL";
                default -> null;
            };
            if (replacement == null || !inCondition(o, op)) {
                continue;
            }
            int left = op - 1;
            while (left >= 2 && o.is(left - 1, ".")) {
                left -= 2;
            }
            String before = op > 0 && o.t.get(op - 1).end() == o.t.get(op).start() ? " " : "";
            out.add(found(o, Math.max(left, 0), i, Kind.EQ_NULL,
                    List.of(replace(o, op, i, before + replacement))));
        }
    }

    /** Vero se il confronto è una condizione e non un'assegnazione. */
    private static boolean inCondition(SqlOutline o, int from) {
        for (int i = from - 1; i >= 0; i--) {
            if (o.is(i, ")")) {
                i = o.match[i];
                continue;
            }
            switch (o.word(i)) {
                case "WHERE", "ON", "HAVING", "AND", "OR", "WHEN", "NOT" -> {
                    return true;
                }
                case "SET", "SELECT", "VALUES", "DECLARE", "DEFAULT" -> {
                    return false;
                }
                default -> {
                }
            }
        }
        return false;
    }

    // ------------------------------------------------------------ colonne

    /** Le colonne di una sorgente, come vanno scritte; vuoto se non si conoscono. */
    private Optional<Map<String, String>> columns(SqlOutline o, Source s, int depth) {
        Map<String, String> out = new LinkedHashMap<>();
        if (!s.columns.isEmpty()) {
            s.columns.forEach(c -> out.put(c, written(o, c)));
            return Optional.of(out);
        }
        if (s.function || depth > 8) {
            return Optional.empty();
        }
        if (s.cte != null && !s.cte.columns.isEmpty()) {
            s.cte.columns.forEach(c -> out.put(c, written(o, c)));
            return Optional.of(out);
        }
        Block inner = s.derived != null ? s.derived : s.cte != null ? s.cte.body : null;
        if (inner != null) {
            for (Item item : inner.items) {
                if (o.is(item.to - 1, "*")) {
                    for (Source from : inner.sources) {
                        if (item.to - item.from > 1 && !o.visible(from).equals(o.name(item.to - 3))) {
                            continue;
                        }
                        Optional<Map<String, String>> more = columns(o, from, depth + 1);
                        if (more.isEmpty()) {
                            return Optional.empty();
                        }
                        out.putAll(more.get());
                    }
                    continue;
                }
                int name = item.alias >= 0 ? item.alias : o.isName(item.to - 1) ? item.to - 1 : -1;
                if (name < 0) {
                    return Optional.empty();
                }
                out.put(o.name(name), o.t.get(name).text());
            }
            return Optional.of(out);
        }
        if (s.name == null || s.cte != null) {
            return Optional.empty();
        }
        String schema = s.schema == null ? null : catalog.schemas().stream()
                .filter(n -> o.stored(n).equals(o.stored(s.schema))).findFirst().orElse(s.schema);
        Optional<TableRef> table = catalog.loadedTables(schema).flatMap(all -> all.stream()
                .filter(x -> x.name().equals(s.name)).findFirst()
                .or(() -> all.stream().filter(x -> x.name().equalsIgnoreCase(s.name)).findFirst()));
        if (table.isEmpty()) {
            return Optional.empty();
        }
        Optional<List<ColumnRef>> loaded = catalog.loadedColumns(table.get());
        if (loaded.isEmpty()) {
            // Comincia il caricamento: la volta dopo ci sono.
            catalog.columns(table.get());
            return Optional.empty();
        }
        loaded.get().forEach(c -> out.put(o.stored(c.name()), written(o, c.name())));
        return Optional.of(out);
    }

    private String written(SqlOutline o, String column) {
        boolean plain = column.matches("[\\p{L}_][\\p{L}\\p{N}_$]*") && o.stored(column).equals(column)
                && !SqlOutline.RESERVED.contains(column.toUpperCase(java.util.Locale.ROOT));
        return plain ? column : quote.apply(column);
    }

    private static String prefix(SqlOutline o, Source s) {
        int token = s.alias >= 0 ? s.alias : s.last;
        return token < 0 ? null : o.t.get(token).text();
    }

    private void expandStar(SqlOutline o, Block b, List<Found> out) {
        for (Item item : b.items) {
            int star = item.to - 1;
            boolean bare = item.to - item.from == 1;
            if (!o.is(star, "*") || !bare && !o.is(star - 1, ".")) {
                continue;
            }
            List<Source> from = bare ? b.sources : b.sources.stream()
                    .filter(s -> o.visible(s).equals(o.name(star - 2))).toList();
            int[] clause = b.clause("FROM", o);
            boolean merged = false;
            for (int i = clause == null ? b.end : clause[0]; clause != null && i < clause[1]; i++) {
                // Con USING e NATURAL l'asterisco dà le colonne comuni una volta sola.
                merged |= bare && (o.word(i).equals("USING") || o.word(i).equals("NATURAL"));
            }
            if (from.isEmpty() || merged) {
                out.add(refused(o, item.from, star, Kind.EXPAND_STAR, Reason.UNKNOWN_SOURCE));
                continue;
            }
            List<String> names = new ArrayList<>();
            Reason why = null;
            for (Source s : from) {
                Optional<Map<String, String>> columns = columns(o, s, 0);
                if (columns.isEmpty() || columns.get().isEmpty()) {
                    why = Reason.CATALOG_NOT_LOADED;
                    break;
                }
                String prefix = !bare || from.size() > 1 ? prefix(o, s) : null;
                if (prefix == null && from.size() > 1) {
                    why = Reason.UNKNOWN_SOURCE;
                    break;
                }
                columns.get().values().forEach(c -> names.add(prefix == null ? c : prefix + "." + c));
            }
            out.add(why != null ? refused(o, item.from, star, Kind.EXPAND_STAR, why)
                    : found(o, item.from, star, Kind.EXPAND_STAR,
                            List.of(replace(o, item.from, star, String.join(", ", names)))));
        }
    }

    private void qualify(SqlOutline o, Block b, List<Found> out) {
        List<Ref> bare = o.refs.stream().filter(r -> r.block() == b && r.parts() == 1 && !r.star()
                && !isOutputName(o, b, r)).toList();
        if (bare.isEmpty() || b.sources.isEmpty()) {
            return;
        }
        Map<Source, Map<String, String>> columns = new LinkedHashMap<>();
        for (Block scope = b; scope != null; scope = scope.outer) {
            for (Source s : scope.sources) {
                Optional<Map<String, String>> known = columns(o, s, 0);
                if (known.isEmpty()) {
                    out.add(refused(o, b.start, b.end - 1, Kind.QUALIFY, Reason.CATALOG_NOT_LOADED));
                    return;
                }
                columns.put(s, known.get());
            }
        }
        List<Edit> edits = new ArrayList<>();
        for (Ref r : bare) {
            for (Block scope = b; scope != null; scope = scope.outer) {
                List<Source> with = scope.sources.stream()
                        .filter(s -> columns.get(s).containsKey(o.name(r.first()))).toList();
                if (with.size() > 1 || with.size() == 1 && prefix(o, with.getFirst()) == null) {
                    out.add(refused(o, b.start, b.end - 1, Kind.QUALIFY, Reason.AMBIGUOUS_COLUMN));
                    return;
                }
                if (with.size() == 1) {
                    int at = o.t.get(r.first()).start();
                    edits.add(new Edit(at, at, prefix(o, with.getFirst()) + "."));
                    break;
                }
            }
        }
        if (!edits.isEmpty()) {
            out.add(found(o, b.start, b.end - 1, Kind.QUALIFY, edits));
        }
    }

    /** Un alias della lista usato in ORDER BY, GROUP BY o HAVING: non è una colonna. */
    private static boolean isOutputName(SqlOutline o, Block b, Ref r) {
        for (String word : List.of("ORDER", "GROUP", "HAVING")) {
            int[] c = b.clause(word, o);
            if (c != null && r.first() >= c[0] && r.first() < c[1]) {
                return b.first.items.stream().anyMatch(i -> i.alias >= 0 && o.name(i.alias).equals(o.name(r.first())));
            }
        }
        return false;
    }

    // ------------------------------------------------------------ alias

    private static void addAlias(SqlOutline o, Block b, List<Found> out) {
        for (Source s : b.sources) {
            if (s.alias >= 0 || s.last < 0 || s.function || !o.word(b.start).equals("SELECT")) {
                continue;
            }
            String alias = freshAlias(o, s);
            int end = o.t.get(s.last).end();
            List<Edit> edits = new ArrayList<>(List.of(new Edit(end, end, " " + alias)));
            for (Ref r : o.refs) {
                int qualifierEnd = r.star() ? r.last() : r.last() - 2;
                if (qualifierEnd >= r.first() && o.resolve(r.block(), o.name(qualifierEnd)) == s) {
                    edits.add(replace(o, r.first(), qualifierEnd, alias));
                }
            }
            out.add(found(o, s.first, s.last, Kind.ADD_ALIAS, edits));
        }
    }

    private static String freshAlias(SqlOutline o, Source s) {
        String written = o.t.get(s.last).text().replaceAll("[\"`\\[\\]]", "");
        StringBuilder initials = new StringBuilder();
        for (String part : written.split("[_\\s]+|(?<=\\p{Ll})(?=\\p{Lu})")) {
            if (!part.isEmpty() && Character.isLetter(part.charAt(0))) {
                initials.append(Character.toLowerCase(part.charAt(0)));
            }
        }
        String base = initials.isEmpty() ? "t" : initials.toString();
        List<String> taken = o.t.stream().map(k -> o.key(k.text())).toList();
        String alias = base;
        for (int n = 2; taken.contains(o.key(alias))
                || SqlOutline.RESERVED.contains(alias.toUpperCase(java.util.Locale.ROOT)); n++) {
            alias = base + n;
        }
        return alias;
    }

    // ------------------------------------------------------------ ORDER BY

    private static void orderNumber(SqlOutline o, Block b, List<Found> out) {
        int[] order = b.clause("ORDER", o);
        Block select = b.first;
        if (order == null) {
            return;
        }
        for (int i = order[0] + 1; i < order[1]; i++) {
            if (o.t.get(i).type() != TokenType.NUMBER || !(o.is(i - 1, ",") || o.word(i - 1).equals("BY"))
                    || !(i + 1 == order[1] || o.is(i + 1, ",") || o.word(i + 1).equals("ASC")
                            || o.word(i + 1).equals("DESC") || o.word(i + 1).equals("NULLS"))
                    || !o.t.get(i).text().matches("\\d{1,4}")) {
                continue;
            }
            int n = Integer.parseInt(o.t.get(i).text());
            if (n < 1 || n > select.items.size()
                    || select.items.subList(0, n).stream().anyMatch(x -> o.is(x.to - 1, "*"))) {
                continue;
            }
            Item item = select.items.get(n - 1);
            String name;
            if (item.alias >= 0) {
                name = o.t.get(item.alias).text();
            } else if (o.isName(item.to - 1) && (item.to - item.from == 1 || o.is(item.to - 2, "."))) {
                name = b.first == b.last ? o.text(item.from, item.to) : o.t.get(item.to - 1).text();
            } else if (b.first == b.last && !o.text(item.from, item.to).contains("--")) {
                name = o.text(item.from, item.to);
            } else {
                continue;
            }
            out.add(found(o, i, i, Kind.ORDER_NUMBER, List.of(replace(o, i, i, name))));
        }
    }

    // ------------------------------------------------------------ JOIN

    private void commaJoin(SqlOutline o, Block b, List<Found> out) {
        int[] from = b.clause("FROM", o);
        if (from == null || b.sources.size() < 2 || !b.sources.getFirst().comma || b.sources.getFirst().joined
                || o.sql.contains("(+)")) {
            return;
        }
        List<int[]> conditions = new ArrayList<>();
        int[] where = b.clause("WHERE", o);
        boolean or = false;
        if (where != null) {
            int start = where[0];
            boolean between = false;
            int cases = 0;
            for (int i = where[0]; i < where[1]; i++) {
                if (o.is(i, "(")) {
                    i = o.match[i];
                    continue;
                }
                String w = o.word(i);
                cases += w.equals("CASE") ? 1 : w.equals("END") ? -1 : 0;
                between |= w.equals("BETWEEN");
                or |= cases == 0 && w.equals("OR");
                if (cases == 0 && w.equals("AND")) {
                    if (between) {
                        between = false;
                    } else {
                        conditions.add(new int[] {start, i});
                        start = i + 1;
                    }
                }
            }
            conditions.add(new int[] {start, where[1]});
        }
        Map<Integer, Source> moved = new LinkedHashMap<>();
        for (int c = 0; !or && c < conditions.size(); c++) {
            Source target = joinedBy(o, b, conditions.get(c));
            if (target != null) {
                moved.put(c, target);
            }
        }
        List<Edit> edits = new ArrayList<>();
        for (int k = 1; k < b.sources.size(); k++) {
            Source s = b.sources.get(k);
            int comma = b.sources.get(k - 1).end;
            while (comma < from[1] && !o.is(comma, ",")) {
                comma++;
            }
            if (comma >= from[1]) {
                return;
            }
            String on = String.join(" AND ", moved.entrySet().stream().filter(e -> e.getValue() == s)
                    .map(e -> o.text(conditions.get(e.getKey())[0], conditions.get(e.getKey())[1])).toList());
            edits.add(replace(o, comma, comma, on.isEmpty() ? " CROSS JOIN" : " JOIN"));
            if (!on.isEmpty()) {
                int end = o.t.get(s.end - 1).end();
                edits.add(new Edit(end, end, " ON " + on));
            }
        }
        if (!moved.isEmpty() && moved.size() == conditions.size()) {
            edits.add(cut(o, where[0] - 1, where[1] - 1));
        } else {
            boolean kept = false;
            for (int c = 0; c < conditions.size(); c++) {
                int[] x = conditions.get(c);
                if (!moved.containsKey(c)) {
                    kept = true;
                } else if (kept) {
                    edits.add(cut(o, x[0] - 1, x[1] - 1));
                } else {
                    edits.add(cut(o, x[0], x[1]));
                }
            }
        }
        out.add(found(o, from[0] - 1, (where == null ? from[1] : where[1]) - 1, Kind.COMMA_JOIN, edits));
    }

    /** Toglie i token e lo spazio prima; un commento in mezzo resta. */
    private static Edit cut(SqlOutline o, int first, int last) {
        int start = first > 0 ? o.t.get(first - 1).end() : 0;
        if (!o.sql.substring(start, o.t.get(first).start()).isBlank()) {
            start = o.t.get(first).start();
        }
        return new Edit(start, o.t.get(last).end(), "");
    }

    /** La sorgente a cui la condizione si lega, o {@code null} se deve restare in WHERE. */
    private static Source joinedBy(SqlOutline o, Block b, int[] condition) {
        List<Integer> used = new ArrayList<>();
        for (int i = condition[0]; i < condition[1]; i++) {
            if (o.word(i).equals("SELECT")) {
                return null;
            }
        }
        for (Ref r : o.refs) {
            if (r.first() >= condition[0] && r.first() < condition[1]) {
                if (r.parts() < 2) {
                    return null;
                }
                Source s = o.resolve(r.block(), o.name(r.last() - 2));
                if (s == null) {
                    return null;
                }
                int at = b.sources.indexOf(s);
                if (at >= 0 && !used.contains(at)) {
                    used.add(at);
                }
            }
        }
        return used.size() < 2 ? null : b.sources.get(used.stream().mapToInt(Integer::intValue).max().orElseThrow());
    }
}
