package deer.client.sqltools.check;

import deer.client.sql.ScriptModel;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import deer.client.sqltools.CatalogView;
import deer.client.sqltools.ColumnRef;
import deer.client.sqltools.TableRef;
import deer.client.sqltools.check.Diagnostic.Severity;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Il linter SQL: regole su ciò che di solito è un errore o un costo, da
 * mostrare come avvisi mentre si scrive. Lavora sui token del lexer scritto a
 * mano, quindi vale per ogni dialetto, anche dentro i blocchi procedurali; le
 * regole che chiedono il catalogo (colonne che accettano NULL, indici) usano
 * solo ciò che è già caricato.
 *
 * <p>Un commento {@code -- lint:ignore regola} (o {@code /* lint:ignore regola *}{@code /})
 * dentro un'istruzione, o subito prima, spegne la regola per quell'istruzione;
 * {@code lint:ignore all} le spegne tutte. Più regole si separano con virgole o spazi.
 */
public final class SqlLinter {
    private static final Pattern IGNORE = Pattern.compile("(?i)lint:ignore\\s+([a-z0-9_,\\s-]+)");
    private static final Set<String> CLAUSE_ENDS = Set.of("WHERE", "GROUP", "ORDER", "HAVING", "LIMIT", "UNION",
            "EXCEPT", "INTERSECT", "MINUS", "WINDOW", "OFFSET", "FETCH", "RETURNING", "FOR", "CONNECT", "START", "QUALIFY");
    private static final Set<String> UNIT_LEADERS = Set.of("BEGIN", "THEN", "ELSE", "LOOP", "DECLARE", "AS", "IS");

    /** Le regole del linter, con il nome che si scrive in {@code lint:ignore}. */
    public enum Rule {
        /** {@code SELECT *}: colonne che cambiano con la tabella e dati che non servono. */
        SELECT_STAR("select-star", Severity.WARNING),
        /** {@code UPDATE} o {@code DELETE} senza {@code WHERE}: tocca tutte le righe. */
        MISSING_WHERE("missing-where", Severity.WARNING),
        /** {@code JOIN} senza {@code ON} né {@code USING}: prodotto cartesiano. */
        JOIN_WITHOUT_CONDITION("join-without-condition", Severity.WARNING),
        /** {@code NOT IN (sottoquery)} su una colonna che può essere NULL: nessuna riga. */
        NOT_IN_NULLABLE("not-in-nullable", Severity.WARNING),
        /** {@code = NULL} invece di {@code IS NULL}: mai vero. */
        EQUALS_NULL("equals-null", Severity.WARNING),
        /** {@code LIKE '%...'} su una colonna con indice: l'indice non si usa. */
        LEADING_WILDCARD("leading-wildcard", Severity.INFO),
        /** Tabelle separate da virgole nel {@code FROM}: un join implicito, cartesiano senza condizione. */
        IMPLICIT_JOIN("implicit-join", Severity.WARNING),
        /** {@code ORDER BY 1}: l'ordine cambia se cambia la lista di {@code SELECT}. */
        ORDER_BY_ORDINAL("order-by-ordinal", Severity.WARNING);

        private final String id;
        private final Severity severity;

        Rule(String id, Severity severity) {
            this.id = id;
            this.severity = severity;
        }

        /** @return il nome della regola, per esempio {@code select-star} */
        public String id() {
            return id;
        }

        /** @return la gravità con cui la regola segnala */
        public Severity severity() {
            return severity;
        }

        /**
         * La regola con questo nome.
         *
         * @param id il nome, senza distinguere le maiuscole
         * @return la regola, vuota se non c'è
         */
        public static Optional<Rule> byId(String id) {
            for (Rule r : values()) {
                if (r.id.equalsIgnoreCase(id == null ? "" : id.strip())) {
                    return Optional.of(r);
                }
            }
            return Optional.empty();
        }
    }

    private final Set<Rule> enabled;
    private final CatalogView catalog;

    /**
     * @param enabled le regole accese
     * @param catalog il catalogo, con ciò che è già caricato; {@code null} per nessuno
     */
    public SqlLinter(Set<Rule> enabled, CatalogView catalog) {
        this.enabled = enabled.isEmpty() ? EnumSet.noneOf(Rule.class) : EnumSet.copyOf(enabled);
        this.catalog = catalog == null ? CatalogView.EMPTY : catalog;
    }

    /**
     * Gli avvisi dello script.
     *
     * @param script il testo
     * @param flavor il dialetto
     * @return gli avvisi, nell'ordine del testo
     */
    public List<Diagnostic> lint(String script, SqlFlavor flavor) {
        return lint(script, flavor, () -> false);
    }

    /**
     * Gli avvisi dello script, con la possibilità di smettere a metà.
     *
     * @param script il testo
     * @param flavor il dialetto
     * @param cancelled diventa vero quando il risultato non serve più: si guarda a ogni istruzione
     * @return gli avvisi, nell'ordine del testo
     * @throws CancellationException se {@code cancelled} è diventato vero
     */
    public List<Diagnostic> lint(String script, SqlFlavor flavor, BooleanSupplier cancelled) {
        if (enabled.isEmpty()) {
            return new ArrayList<>();
        }
        String masked = maskCommands(script);
        return lintMasked(masked, flavor, new SqlScriptSplitter(flavor).split(masked), cancelled);
    }

    /**
     * Gli avvisi di uno script e quanto è costato averli.
     *
     * @param diagnostics gli avvisi, nell'ordine del testo
     * @param read le istruzioni di cui il linter ha dovuto leggere i token, perché non erano in cache
     */
    public record Reading(List<Diagnostic> diagnostics, int read) {}

    /**
     * Gli avvisi di uno script già senza comandi e già diviso, con una cache
     * per istruzione: il lexer e le regole rileggono solo le istruzioni che
     * la cache non ha, e delle altre si riprendono gli avvisi tenuti, spostati
     * dove l'istruzione sta adesso. Ciò che passa da un'istruzione all'altra
     * (un commento {@code lint:ignore} attaccato alla fine di quella prima),
     * le regole accese e il catalogo si applicano ogni volta agli avvisi
     * tenuti, senza rileggere i token. Gli avvisi sono gli stessi di
     * {@link #lint(String, SqlFlavor)}.
     *
     * @param masked il modello del testo dato da {@link #maskCommands(String)}
     * @param cache ciò che il linter ha già letto, lo stesso a ogni analisi
     * @param cancelled diventa vero quando il risultato non serve più: si guarda a ogni istruzione
     * @return gli avvisi, nell'ordine del testo, e il conto delle istruzioni lette
     * @throws CancellationException se {@code cancelled} è diventato vero; ciò che è già letto resta in cache
     */
    public Reading lintMasked(ScriptModel masked, LintCache cache, BooleanSupplier cancelled) {
        List<Diagnostic> out = new ArrayList<>();
        if (enabled.isEmpty()) {
            return new Reading(out, 0);
        }
        String text = masked.text();
        SqlFlavor flavor = masked.flavor();
        SqlLexer lexer = new SqlLexer(flavor);
        int read = 0;
        int base = 0;
        StatementLint pending = null;
        int pendingBase = 0;
        for (SqlStatement s : masked.statements()) {
            if (cancelled.getAsBoolean()) {
                throw new CancellationException();
            }
            // Quasi sempre il testo dell'istruzione è già quel tratto: la stessa stringa di prima,
            // con l'hash già calcolato. È diverso solo se il tratto finisce con spazi.
            String part = s.text().length() == s.end() - s.start() ? s.text() : text.substring(s.start(), s.end());
            LintCache.Key key = new LintCache.Key(flavor,
                    (flavor.slashTerminator() || flavor.batches()) && SqlLexer.lineStartAt(text, base),
                    base == s.start() ? "" : text.substring(base, s.start()), part);
            StatementLint lint = cache.get(key);
            if (lint == null) {
                lint = read(lexer, text, base, s);
                if (lint.reusable()) {
                    cache.put(key, lint);
                }
                read++;
            }
            if (pending != null) {
                // Un commento che comincia proprio dove finisce l'istruzione di prima vale anche per lei.
                emit(pending, pendingBase, lint.headSuppressed(), out);
            }
            pending = lint;
            pendingBase = base;
            base = s.end();
        }
        if (pending != null) {
            emit(pending, pendingBase, headSuppressed(lexer, text, base), out);
        }
        out.sort(java.util.Comparator.comparingInt(Diagnostic::start));
        return new Reading(out, read);
    }

    /**
     * Un avviso di un'istruzione prima di sapere se la regola è accesa e che cosa dice il catalogo.
     *
     * @param rule la regola
     * @param severity la gravità
     * @param start inizio, contato dall'inizio del tratto letto
     * @param end fine, contata allo stesso modo
     * @param args gli argomenti del messaggio
     * @param condition che cosa chiedere al catalogo perché l'avviso valga; {@code null} se vale sempre
     */
    record Finding(Rule rule, Severity severity, int start, int end, List<String> args, Condition condition) {}

    /** Ciò che un avviso chiede al catalogo di adesso. */
    sealed interface Condition permits Indexed, MaybeNull {
        boolean holds(CatalogView catalog);
    }

    /** {@code LIKE '%...'}: vale se la colonna, nella tabella che il catalogo le trova, ha un indice. */
    private record Indexed(String qualifier, String column, Map<String, TableRef> tables, List<TableRef> tableList)
            implements Condition {
        @Override
        public boolean holds(CatalogView catalog) {
            Optional<TableRef> table = tableOf(catalog);
            return table.isPresent() && catalog.indexed(table.get(), column).orElse(false);
        }

        /** La tabella della colonna: per alias, o l'unica che la ha. */
        private Optional<TableRef> tableOf(CatalogView catalog) {
            if (qualifier != null) {
                return Optional.ofNullable(tables.get(qualifier.toLowerCase(Locale.ROOT)));
            }
            TableRef found = null;
            for (TableRef r : tableList) {
                Optional<List<ColumnRef>> columns = catalog.loadedColumns(r);
                if (columns.isPresent() && columns.get().stream().anyMatch(c -> c.name().equalsIgnoreCase(column))) {
                    if (found != null && !found.equals(r)) {
                        return Optional.empty();
                    }
                    found = r;
                }
            }
            if (found == null && tableList.size() == 1) {
                found = tableList.getFirst();
            }
            return Optional.ofNullable(found);
        }
    }

    /** {@code NOT IN (sottoquery)}: non vale se il catalogo dice che la colonna non accetta NULL. */
    private record MaybeNull(String column, boolean qualified, TableRef table, TableRef byAlias)
            implements Condition {
        @Override
        public boolean holds(CatalogView catalog) {
            TableRef target = qualified && byAlias != null ? byAlias : table;
            return target == null || !catalog.nullable(target, column).map(n -> !n).orElse(false);
        }
    }

    /**
     * Ciò che il linter tiene di un'istruzione e del tratto che la precede.
     *
     * @param findings gli avvisi di tutte le regole
     * @param suppressed le regole spente dai commenti del tratto
     * @param headSuppressed le regole spente da un commento che comincia proprio all'inizio del
     *     tratto: vale anche per l'istruzione di prima
     * @param reusable falso se un token esce dal tratto, e ciò che si è letto dipende da ciò che segue
     */
    record StatementLint(List<Finding> findings, Set<Rule> suppressed, Set<Rule> headSuppressed,
            boolean reusable) {}

    /** Legge i token di un'istruzione e del tratto che la precede, da {@code base}, e ne dà gli avvisi. */
    private static StatementLint read(SqlLexer lexer, String text, int base, SqlStatement s) {
        Set<Rule> active = EnumSet.allOf(Rule.class);
        Set<Rule> head = EnumSet.noneOf(Rule.class);
        List<Token> tokens = new ArrayList<>();
        boolean reusable = true;
        SqlLexer.Cursor c = lexer.cursor(text, base);
        while (c.next() && c.start() < s.end()) {
            if (c.end() > s.end()) {
                reusable = false;
            }
            if (c.type() == TokenType.COMMENT) {
                String comment = text.substring(c.start(), c.end());
                suppress(comment, active);
                if (c.start() == base) {
                    head = suppressedBy(comment);
                }
            } else if (c.type() != TokenType.WHITESPACE && c.start() >= s.start() && c.end() <= s.end()) {
                tokens.add(new Token(c.type(), c.start(), c.end(), text.substring(c.start(), c.end())));
            }
        }
        List<Finding> findings = new ArrayList<>();
        for (List<Token> unit : units(tokens)) {
            new Unit(unit, base, findings).run();
        }
        return new StatementLint(List.copyOf(findings), EnumSet.complementOf(EnumSet.copyOf(active)), head, reusable);
    }

    /** Le regole spente da un commento che comincia proprio a {@code at}: nessuna se lì non c'è un commento. */
    private static Set<Rule> headSuppressed(SqlLexer lexer, String text, int at) {
        if (at < text.length()) {
            SqlLexer.Cursor c = lexer.cursor(text, at);
            if (c.next() && c.type() == TokenType.COMMENT) {
                return suppressedBy(text.substring(c.start(), c.end()));
            }
        }
        return EnumSet.noneOf(Rule.class);
    }

    private static Set<Rule> suppressedBy(String comment) {
        Set<Rule> active = EnumSet.allOf(Rule.class);
        suppress(comment, active);
        return EnumSet.complementOf(EnumSet.copyOf(active));
    }

    /** Dagli avvisi tenuti di un'istruzione a quelli da mostrare: regole accese, commenti, catalogo di adesso. */
    private void emit(StatementLint lint, int base, Set<Rule> headOfNext, List<Diagnostic> out) {
        if (lint.findings().isEmpty()) {
            return;
        }
        Set<Rule> active = EnumSet.copyOf(enabled);
        active.removeAll(lint.suppressed());
        active.removeAll(headOfNext);
        emit(lint.findings(), base, active, out);
    }

    private void emit(List<Finding> findings, int base, Set<Rule> active, List<Diagnostic> out) {
        for (Finding f : findings) {
            if (active.contains(f.rule()) && (f.condition() == null || f.condition().holds(catalog))) {
                out.add(new Diagnostic(f.start() + base, f.end() + base, f.severity(), f.rule().id(), f.args()));
            }
        }
    }

    private List<Diagnostic> lintMasked(String masked, SqlFlavor flavor, List<SqlStatement> statements,
            BooleanSupplier cancelled) {
        List<Diagnostic> out = new ArrayList<>();
        SqlLexer lexer = new SqlLexer(flavor);
        List<Token> all = lexer.tokenize(masked);
        int previousEnd = 0;
        for (SqlStatement s : statements) {
            if (cancelled.getAsBoolean()) {
                throw new CancellationException();
            }
            // I token sono in ordine e uno dopo l'altro: per ogni istruzione si guardano solo i suoi,
            // non tutti quelli dello script.
            Set<Rule> active = EnumSet.copyOf(enabled);
            for (int i = firstFrom(all, previousEnd); i < all.size() && all.get(i).start() <= s.end(); i++) {
                Token t = all.get(i);
                if (t.type() == TokenType.COMMENT) {
                    suppress(t.text(), active);
                }
            }
            previousEnd = s.end();
            if (active.isEmpty()) {
                continue;
            }
            List<Token> tokens = new ArrayList<>();
            for (int i = firstFrom(all, s.start()); i < all.size() && all.get(i).end() <= s.end(); i++) {
                Token t = all.get(i);
                if (t.significant()) {
                    tokens.add(t);
                }
            }
            List<Finding> findings = new ArrayList<>();
            for (List<Token> unit : units(tokens)) {
                new Unit(unit, 0, findings).run();
            }
            emit(findings, 0, active, out);
        }
        out.sort(java.util.Comparator.comparingInt(Diagnostic::start));
        return out;
    }

    /** L'indice del primo token che comincia a {@code position} o dopo. */
    private static int firstFrom(List<Token> tokens, int position) {
        int low = 0;
        int high = tokens.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (tokens.get(mid).start() < position) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        return low;
    }

    /** Le regole spente da un commento {@code lint:ignore}. */
    static void suppress(String comment, Set<Rule> active) {
        Matcher m = IGNORE.matcher(comment);
        while (m.find()) {
            for (String id : m.group(1).split("[,\\s]+")) {
                if (id.equalsIgnoreCase("all")) {
                    active.clear();
                } else {
                    Rule.byId(id).ifPresent(active::remove);
                }
            }
        }
    }

    /**
     * Le righe dei comandi del client ({@code @set}...) diventano spazi: non sono SQL.
     *
     * @param script il testo dell'editor
     * @return il testo che il linter legge, lungo uguale; lo stesso oggetto se non ha comandi
     */
    public static String maskCommands(String script) {
        if (script.indexOf('@') < 0) {
            return script;
        }
        StringBuilder sb = new StringBuilder(script);
        int lineStart = 0;
        while (lineStart <= script.length()) {
            int nl = script.indexOf('\n', lineStart);
            int lineEnd = nl < 0 ? script.length() : nl;
            int first = lineStart;
            while (first < lineEnd && (script.charAt(first) == ' ' || script.charAt(first) == '\t')) {
                first++;
            }
            if (first < lineEnd && script.charAt(first) == '@') {
                for (int i = first; i < lineEnd; i++) {
                    sb.setCharAt(i, ' ');
                }
            }
            if (nl < 0) {
                break;
            }
            lineStart = nl + 1;
        }
        return sb.toString();
    }

    /** Le parti di un'istruzione separate da punto e virgola: le istruzioni di un blocco procedurale. */
    private static List<List<Token>> units(List<Token> tokens) {
        List<List<Token>> out = new ArrayList<>();
        List<Token> current = new ArrayList<>();
        for (Token t : tokens) {
            if (t.type() == TokenType.SEMICOLON) {
                if (!current.isEmpty()) {
                    out.add(current);
                }
                current = new ArrayList<>();
            } else {
                current.add(t);
            }
        }
        if (!current.isEmpty()) {
            out.add(current);
        }
        return out;
    }

    private static String up(Token t) {
        return t.text().toUpperCase(Locale.ROOT);
    }

    private static boolean isName(Token t) {
        return t.type() == TokenType.IDENTIFIER || t.type() == TokenType.QUOTED_IDENTIFIER;
    }

    private static String unquote(String text) {
        if (text.length() >= 2 && (text.charAt(0) == '"' || text.charAt(0) == '`' || text.charAt(0) == '[')) {
            return text.substring(1, text.length() - 1);
        }
        return text;
    }

    /**
     * Le regole su una parte di istruzione. Non guarda né le regole accese né
     * il catalogo: dà gli avvisi di tutte, e ciò che dipende dal catalogo
     * resta una domanda ({@link Condition}) da fargli dopo.
     */
    private static final class Unit {
        final List<Token> t;
        /** Da dove si contano le posizioni degli avvisi. */
        final int base;
        final List<Finding> out;
        final int[] depth;
        /** Alias o nome visibile della tabella, verso la tabella. */
        final Map<String, TableRef> tables = new HashMap<>();
        final List<TableRef> tableList = new ArrayList<>();

        Unit(List<Token> tokens, int base, List<Finding> out) {
            this.t = tokens;
            this.base = base;
            this.out = out;
            this.depth = new int[tokens.size()];
            int d = 0;
            for (int i = 0; i < tokens.size(); i++) {
                String s = tokens.get(i).text();
                if (s.equals(")")) {
                    d = Math.max(0, d - 1);
                }
                depth[i] = d;
                if (s.equals("(")) {
                    d++;
                }
            }
        }

        String word(int i) {
            return i >= 0 && i < t.size() ? up(t.get(i)) : "";
        }

        void add(Rule rule, int from, int to, List<String> args) {
            add(rule, rule.severity(), from, to, args, null);
        }

        void add(Rule rule, Severity severity, int from, int to, List<String> args, Condition condition) {
            out.add(new Finding(rule, severity, t.get(from).start() - base, t.get(to).end() - base, args,
                    condition));
        }

        void run() {
            collectTables();
            for (int i = 0; i < t.size(); i++) {
                String w = word(i);
                switch (w) {
                    case "*" -> selectStar(i);
                    case "UPDATE", "DELETE" -> missingWhere(i);
                    case "JOIN" -> joinCondition(i);
                    case "NULL" -> equalsNull(i);
                    case "LIKE", "ILIKE" -> leadingWildcard(i);
                    case "FROM" -> implicitJoin(i);
                    case "ORDER" -> orderByOrdinal(i);
                    case "IN" -> notIn(i);
                    default -> {
                    }
                }
            }
        }

        // --- Tabelle della parte, per le regole che chiedono il catalogo -----------------------

        void collectTables() {
            for (int i = 0; i < t.size(); i++) {
                String w = word(i);
                boolean starter = w.equals("JOIN") || w.equals("UPDATE") || w.equals("INTO")
                        || w.equals("FROM") && !word(i - 1).equals("DISTINCT");
                if (!starter || i + 1 >= t.size() || !isName(t.get(i + 1))) {
                    continue;
                }
                int j = i + 1;
                String schema = null;
                String name = unquote(t.get(j).text());
                if (j + 2 < t.size() && word(j + 1).equals(".") && isName(t.get(j + 2))) {
                    schema = name;
                    name = unquote(t.get(j + 2).text());
                    j += 2;
                }
                TableRef ref = new TableRef(schema, name, TableRef.Kind.TABLE);
                tableList.add(ref);
                tables.put(name.toLowerCase(Locale.ROOT), ref);
                int a = j + 1;
                if (word(a).equals("AS")) {
                    a++;
                }
                if (a < t.size() && isName(t.get(a))) {
                    tables.put(unquote(t.get(a).text()).toLowerCase(Locale.ROOT), ref);
                }
            }
        }

        // --- Regole ------------------------------------------------------------------------------

        void selectStar(int i) {
            String before = word(i - 1);
            boolean qualified = before.equals(".");
            if (!(before.equals("SELECT") || before.equals("DISTINCT") || before.equals("ALL") || before.equals(",")
                    || qualified)) {
                return;
            }
            // La SELECT di questa lista: dentro EXISTS (SELECT * ...) l'asterisco non costa nulla.
            int s = i - 1;
            while (s >= 0 && !(word(s).equals("SELECT") && depth[s] == depth[i])) {
                s--;
            }
            if (s < 0 || s >= 2 && word(s - 1).equals("(") && word(s - 2).equals("EXISTS")) {
                return;
            }
            int from = qualified && i >= 2 ? i - 2 : i;
            add(Rule.SELECT_STAR, from, i, List.of(qualified ? t.get(i - 2).text() + ".*" : "*"));
        }

        void missingWhere(int i) {
            String before = word(i - 1);
            if (!(i == 0 || before.equals(")") || UNIT_LEADERS.contains(before) || startsCteBody(i))) {
                return;
            }
            if (word(i).equals("UPDATE") && (before.equals("FOR") || before.equals("DO"))) {
                return;
            }
            int last = i;
            for (int j = i + 1; j < t.size(); j++) {
                if (depth[j] < depth[i]) {
                    break;
                }
                if (depth[j] == depth[i] && word(j).equals("WHERE")) {
                    return;
                }
                last = j;
            }
            int to = Math.min(last, i + (word(i).equals("DELETE") && word(i + 1).equals("FROM") ? 2 : 1));
            add(Rule.MISSING_WHERE, i, to, List.of(word(i)));
        }

        /** L'inizio di una CTE, anche con la scelta di materializzazione. */
        private boolean startsCteBody(int i) {
            if (!word(i - 1).equals("(")) {
                return false;
            }
            int as = i - 2;
            if (word(as).equals("MATERIALIZED")) {
                as -= word(as - 1).equals("NOT") ? 2 : 1;
            }
            return word(as).equals("AS");
        }

        void joinCondition(int i) {
            // Il tipo del JOIN può avere più parole: NATURAL LEFT OUTER JOIN.
            int type = i - 1;
            while (Set.of("OUTER", "LEFT", "RIGHT", "FULL", "INNER").contains(word(type))) {
                type--;
            }
            if (word(i - 1).equals("CROSS") || word(type).equals("NATURAL")) {
                return;
            }
            int last = i;
            for (int j = i + 1; j < t.size(); j++) {
                if (depth[j] < depth[i]) {
                    break;
                }
                if (depth[j] == depth[i]) {
                    String w = word(j);
                    if (w.equals("ON") || w.equals("USING")) {
                        return;
                    }
                    if (w.equals("JOIN") || w.equals(",") || CLAUSE_ENDS.contains(w)
                            || Set.of("LEFT", "RIGHT", "INNER", "FULL", "CROSS", "NATURAL").contains(w)) {
                        break;
                    }
                }
                last = j;
            }
            add(Rule.JOIN_WITHOUT_CONDITION, i, Math.min(last, i + 1), List.of());
        }

        void equalsNull(int i) {
            boolean after = word(i - 1).equals("=") && !word(i - 2).equals(":")
                    || word(i - 1).equals(">") && word(i - 2).equals("<")
                    || word(i - 1).equals("=") && word(i - 2).equals("!");
            boolean before = word(i + 1).equals("=") || word(i + 1).equals("!") && word(i + 2).equals("=")
                    || word(i + 1).equals("<") && word(i + 2).equals(">");
            if (!after && !before) {
                return;
            }
            if (inAssignment(i)) {
                return;
            }
            int from = after ? (word(i - 1).equals("=") && !word(i - 2).equals("!") ? i - 1 : i - 2) : i;
            int to = before ? (word(i + 1).equals("=") ? i + 1 : i + 2) : i;
            boolean negated = word(from).equals("!") || word(from).equals("<") || word(to).equals(">")
                    || word(i + 1).equals("!");
            add(Rule.EQUALS_NULL, from, to, List.of(negated ? "IS NOT NULL" : "IS NULL"));
        }

        /** Vero se il token sta in una lista di assegnazioni ({@code SET a = NULL}) o è un valore predefinito. */
        boolean inAssignment(int i) {
            for (int j = i - 1; j >= 0; j--) {
                if (depth[j] > depth[i]) {
                    continue;
                }
                if (depth[j] < depth[i]) {
                    return false;
                }
                String w = word(j);
                if (w.equals("SET")) {
                    return true;
                }
                if (w.equals("WHERE") || w.equals("ON") || w.equals("HAVING") || w.equals("WHEN")
                        || w.equals("AND") || w.equals("OR") || w.equals("SELECT") || w.equals("IF")
                        || w.equals("CASE")) {
                    return false;
                }
            }
            return false;
        }

        void leadingWildcard(int i) {
            if (i + 1 >= t.size() || t.get(i + 1).type() != TokenType.STRING) {
                return;
            }
            String literal = t.get(i + 1).text();
            int quote = literal.indexOf('\'');
            if (quote < 0 || quote + 1 >= literal.length() || literal.charAt(quote + 1) != '%') {
                return;
            }
            int c = word(i - 1).equals("NOT") ? i - 2 : i - 1;
            if (c < 0 || !isName(t.get(c))) {
                return;
            }
            String column = unquote(t.get(c).text());
            String qualifier = c >= 2 && word(c - 1).equals(".") ? unquote(t.get(c - 2).text()) : null;
            add(Rule.LEADING_WILDCARD, Rule.LEADING_WILDCARD.severity(), qualifier != null ? c - 2 : c, i + 1,
                    List.of(column), new Indexed(qualifier, column, tables, tableList));
        }

        void implicitJoin(int i) {
            if (word(i - 1).equals("DISTINCT")) {
                return;
            }
            boolean where = false;
            List<Integer> commas = new ArrayList<>();
            for (int j = i + 1; j < t.size(); j++) {
                if (depth[j] < depth[i]) {
                    break;
                }
                if (depth[j] != depth[i]) {
                    continue;
                }
                String w = word(j);
                if (w.equals("WHERE")) {
                    where = true;
                    break;
                }
                if (CLAUSE_ENDS.contains(w) || w.equals("SET")) {
                    break;
                }
                if (w.equals(",")) {
                    commas.add(j);
                }
            }
            for (int comma : commas) {
                int to = comma + 1 < t.size() ? comma + 1 : comma;
                add(Rule.IMPLICIT_JOIN, where ? Severity.INFO : Severity.WARNING, comma, to,
                        List.of(where ? "where" : "cartesian"), null);
            }
        }

        void orderByOrdinal(int i) {
            if (!word(i + 1).equals("BY") || !ordersQuery(i)) {
                return;
            }
            boolean itemStart = true;
            for (int j = i + 2; j < t.size(); j++) {
                if (depth[j] < depth[i]) {
                    break;
                }
                if (depth[j] > depth[i]) {
                    itemStart = false;
                    continue;
                }
                String w = word(j);
                if (w.equals(",")) {
                    itemStart = true;
                    continue;
                }
                if (CLAUSE_ENDS.contains(w) && !w.equals("ORDER")) {
                    break;
                }
                if (itemStart && t.get(j).type() == TokenType.NUMBER
                        && t.get(j).text().chars().allMatch(c -> c >= '0' && c <= '9')) {
                    String next = word(j + 1);
                    if (next.isEmpty() || next.equals(",") || next.equals("ASC") || next.equals("DESC")
                            || next.equals("NULLS") || next.equals(")") || CLAUSE_ENDS.contains(next)) {
                        add(Rule.ORDER_BY_ORDINAL, j, j, List.of(t.get(j).text()));
                    }
                }
                itemStart = false;
            }
        }

        /**
         * Vero se l'ORDER BY ordina una query. Dentro una finestra ({@code OVER (ORDER BY 1)}) o
         * una funzione ({@code array_agg(x ORDER BY 1)}) il numero è una costante, non una colonna.
         */
        boolean ordersQuery(int i) {
            int open = i - 1;
            while (open >= 0 && depth[open] >= depth[i]) {
                open--;
            }
            if (open < 0) {
                return true;
            }
            int first = open + 1;
            while (word(first).equals("(")) {
                first++;
            }
            return Set.of("SELECT", "WITH", "VALUES", "TABLE", "FROM").contains(word(first));
        }

        void notIn(int i) {
            if (!word(i - 1).equals("NOT") || !word(i + 1).equals("(") || !word(i + 2).equals("SELECT")) {
                return;
            }
            int s = i + 3;
            if (word(s).equals("DISTINCT")) {
                s++;
            }
            String column = null;
            String qualifier = null;
            int columnEnd = s + 1;
            if (s < t.size() && isName(t.get(s))) {
                column = unquote(t.get(s).text());
                if (word(s + 1).equals(".") && s + 2 < t.size() && isName(t.get(s + 2))) {
                    qualifier = column;
                    column = unquote(t.get(s + 2).text());
                    columnEnd += 2;
                }
            }
            // La tabella della sottoquery: dopo il suo FROM.
            TableRef table = null;
            for (int j = s; j < t.size() && depth[j] > depth[i]; j++) {
                if (word(j).equals("FROM") && depth[j] == depth[i] + 1 && j + 1 < t.size() && isName(t.get(j + 1))) {
                    String name = unquote(t.get(j + 1).text());
                    String schema = null;
                    if (word(j + 2).equals(".") && j + 3 < t.size()) {
                        schema = name;
                        name = unquote(t.get(j + 3).text());
                    }
                    table = new TableRef(schema, name, TableRef.Kind.TABLE);
                    if (column != null && isColumnProjection(columnEnd, j)
                            && hasNonNullFilter(s, columnEnd, j, depth[j])) {
                        return;
                    }
                    break;
                }
            }
            Condition maybeNull = column == null ? null : new MaybeNull(column, qualifier != null, table,
                    qualifier == null ? null : tables.get(qualifier.toLowerCase(Locale.ROOT)));
            add(Rule.NOT_IN_NULLABLE, Rule.NOT_IN_NULLABLE.severity(), i - 1, i + 2,
                    List.of(column == null ? "?" : column), maybeNull);
        }

        /** Una sola colonna, eventualmente con il suo alias di proiezione. */
        private boolean isColumnProjection(int end, int from) {
            return end == from || end + 1 == from && isName(t.get(end))
                    || end + 2 == from && word(end).equals("AS") && isName(t.get(end + 1));
        }

        /** Il WHERE della sottoquery garantisce che la colonna proiettata abbia un valore. */
        private boolean hasNonNullFilter(int column, int columnEnd, int from, int level) {
            int where = -1;
            int end = -1;
            int j = from + 1;
            for (; j < t.size() && depth[j] >= level; j++) {
                if (depth[j] != level) {
                    continue;
                }
                String w = word(j);
                switch (w) {
                    // Un altro ramo o il raggruppamento possono produrre NULL dopo il filtro.
                    case "UNION", "INTERSECT", "EXCEPT", "MINUS", "GROUP" -> {
                        return false;
                    }
                    case "WHERE" -> where = j + 1;
                    default -> {
                        if (where >= 0 && end < 0 && CLAUSE_ENDS.contains(w)) {
                            end = j;
                        }
                    }
                }
            }
            return where >= 0 && hasMandatoryNonNullTest(column, columnEnd, where, end < 0 ? j : end, level);
        }

        /** Controlla solo le condizioni obbligatorie del WHERE, allo stesso livello della sottoquery. */
        private boolean hasMandatoryNonNullTest(int column, int columnEnd, int start, int end, int level) {
            int term = start;
            int cases = 0;
            boolean between = false;
            boolean found = false;
            for (int j = start; j < end; j++) {
                if (depth[j] != level) {
                    continue;
                }
                String w = word(j);
                if (w.equals("CASE")) {
                    cases++;
                } else if (cases > 0) {
                    if (w.equals("END")) {
                        cases--;
                    }
                } else if (w.equals("OR") || w.equals("XOR")) {
                    return false;
                } else if (w.equals("BETWEEN")) {
                    between = true;
                } else if (w.equals("AND")) {
                    if (!between) {
                        found |= isNonNullTest(column, columnEnd, term, j);
                        term = j + 1;
                    }
                    between = false;
                }
            }
            return found || isNonNullTest(column, columnEnd, term, end);
        }

        private boolean isNonNullTest(int column, int columnEnd, int start, int end) {
            while (start < end && word(start).equals("(") && word(end - 1).equals(")")) {
                start++;
                end--;
            }
            int length = columnEnd - column;
            if (end - start != length + 3 || !word(end - 3).equals("IS")
                    || !word(end - 2).equals("NOT") || !word(end - 1).equals("NULL")) {
                return false;
            }
            for (int k = 0; k < length; k++) {
                // Il dialetto o la collation possono distinguere due nomi con maiuscole diverse.
                if (!t.get(column + k).text().equals(t.get(start + k).text())) {
                    return false;
                }
            }
            return true;
        }
    }
}
