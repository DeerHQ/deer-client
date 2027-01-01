package deer.client.sqltools.refactor;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * La struttura di un'istruzione letta dai token: i blocchi (query e sottoquery), le loro sorgenti,
 * le voci della lista, i nomi usati e che cosa vede ciascun blocco.
 */
final class SqlOutline {
    static final Set<String> RESERVED = Set.of("SELECT", "FROM", "WHERE", "AND", "OR", "NOT", "NULL", "IS", "IN",
            "AS", "ON", "USING", "JOIN", "INNER", "LEFT", "RIGHT", "FULL", "OUTER", "CROSS", "NATURAL", "LATERAL",
            "GROUP", "BY", "HAVING", "ORDER", "LIMIT", "OFFSET", "FETCH", "UNION", "INTERSECT", "EXCEPT", "MINUS",
            "ALL", "ANY", "SOME", "EXISTS", "BETWEEN", "LIKE", "ILIKE", "CASE", "WHEN", "THEN", "ELSE", "END",
            "ASC", "DESC", "NULLS", "DISTINCT", "WITH", "RECURSIVE", "UPDATE", "SET", "DELETE", "INSERT", "INTO",
            "VALUES", "TRUE", "FALSE", "OVER", "PARTITION", "ROWS", "ROW", "WINDOW", "FOR", "QUALIFY", "CAST",
            "ONLY", "TOP", "NEXT", "RETURNING", "CURRENT_DATE", "CURRENT_TIME", "CURRENT_TIMESTAMP",
            "CURRENT_USER", "SYSDATE", "ROWNUM", "INTERVAL", "ESCAPE", "COLLATE", "MATERIALIZED", "CONNECT",
            "START", "PRIOR", "PIVOT", "UNPIVOT", "APPLY", "STRAIGHT_JOIN", "FILTER", "WITHIN");
    private static final Set<String> SET_OPERATORS = Set.of("UNION", "INTERSECT", "EXCEPT", "MINUS");
    private static final Set<String> CLAUSES = Set.of("FROM", "WHERE", "GROUP", "HAVING", "ORDER", "LIMIT",
            "OFFSET", "FETCH", "WINDOW", "FOR", "QUALIFY", "SET", "RETURNING", "CONNECT", "START");

    static final class Cte {
        int name;
        List<String> columns = new ArrayList<>();
        Block body;
    }

    static final class Source {
        String schema;
        String name;
        int first = -1;
        int last = -1;
        int alias = -1;
        int end;
        Cte cte;
        Block derived;
        boolean function;
        boolean comma;
        boolean joined;
        List<String> columns = new ArrayList<>();
        Block block;
    }

    static final class Item {
        int from;
        int to;
        int alias = -1;
    }

    static final class Block {
        int start;
        int end;
        Block outer;
        Cte cteOf;
        Source derivedOf;
        /** Il primo ramo di una UNION e l'ultimo; senza UNION sono il blocco stesso. */
        Block first;
        Block last;
        final List<Source> sources = new ArrayList<>();
        final List<Item> items = new ArrayList<>();
        final List<int[]> clauses = new ArrayList<>();

        /** Da dopo la parola della clausola fino alla prossima; {@code null} se non c'è. */
        int[] clause(String word, SqlOutline o) {
            for (int i = 0; i < clauses.size(); i++) {
                if (o.word(clauses.get(i)[0]).equals(word)) {
                    return new int[] {clauses.get(i)[0] + 1, i + 1 < clauses.size() ? clauses.get(i + 1)[0] : end};
                }
            }
            return null;
        }
    }

    /** Un nome usato: {@code a.b.c}, o {@code a.*}. */
    record Ref(int first, int last, boolean star, Block block) {
        int parts() {
            return (last - first) / 2 + 1;
        }
    }

    final String sql;
    final SqlFlavor flavor;
    final List<Token> t;
    final int[] match;
    final Block[] owner;
    final List<Block> blocks = new ArrayList<>();
    final List<Cte> ctes = new ArrayList<>();
    final List<Ref> refs = new ArrayList<>();
    private final boolean[] defined;
    boolean balanced = true;

    SqlOutline(String sql, SqlFlavor flavor) {
        this.sql = sql;
        this.flavor = flavor;
        t = new SqlLexer(flavor).tokenize(sql).stream().filter(Token::significant)
                .filter(k -> k.type() != TokenType.SEMICOLON && k.type() != TokenType.SLASH_TERMINATOR).toList();
        match = new int[t.size()];
        owner = new Block[t.size()];
        defined = new boolean[t.size()];
        List<Integer> open = new ArrayList<>();
        for (int i = 0; i < t.size(); i++) {
            match[i] = -1;
            if (is(i, "(")) {
                open.add(i);
            } else if (is(i, ")")) {
                if (open.isEmpty()) {
                    balanced = false;
                } else {
                    int o = open.removeLast();
                    match[o] = i;
                    match[i] = o;
                }
            }
        }
        balanced &= open.isEmpty();
        if (balanced && !t.isEmpty()) {
            query(0, t.size(), null, null, null, new ArrayList<>());
            references();
        }
    }

    boolean is(int i, String text) {
        return i >= 0 && i < t.size() && t.get(i).text().equals(text);
    }

    String word(int i) {
        if (i < 0 || i >= t.size()) {
            return "";
        }
        TokenType type = t.get(i).type();
        return type == TokenType.KEYWORD || type == TokenType.IDENTIFIER
                ? t.get(i).text().toUpperCase(Locale.ROOT) : "";
    }

    boolean isName(int i) {
        if (i < 0 || i >= t.size()) {
            return false;
        }
        TokenType type = t.get(i).type();
        return type == TokenType.QUOTED_IDENTIFIER
                || (type == TokenType.IDENTIFIER || type == TokenType.KEYWORD) && !RESERVED.contains(word(i))
                        && (Character.isLetter(t.get(i).text().charAt(0)) || t.get(i).text().charAt(0) == '_');
    }

    /** Il nome come lo confronta il database. */
    String key(String written) {
        if (written.length() >= 2 && "\"`[".indexOf(written.charAt(0)) >= 0) {
            String body = written.substring(1, written.length() - 1);
            // Solo PostgreSQL e Oracle distinguono le maiuscole fra virgolette.
            return exact() ? body : body.toLowerCase(Locale.ROOT);
        }
        return stored(written);
    }

    String stored(String plain) {
        return switch (flavor.name()) {
            case "oracle", "snowflake" -> plain.toUpperCase(Locale.ROOT);
            default -> plain.toLowerCase(Locale.ROOT);
        };
    }

    private boolean exact() {
        return Set.of("postgresql", "oracle", "snowflake").contains(flavor.name());
    }

    /** Il nome di un token, per il confronto. */
    String name(int i) {
        return key(t.get(i).text());
    }

    String visible(Source s) {
        return s.alias >= 0 ? name(s.alias) : s.last >= 0 ? name(s.last) : "";
    }

    String text(int from, int to) {
        return sql.substring(t.get(from).start(), t.get(to - 1).end());
    }

    private int skip(int i) {
        return is(i, "(") && match[i] > i ? match[i] + 1 : i + 1;
    }

    private void query(int lo, int hi, Block outer, Cte cteOf, Source derivedOf, List<Cte> visibleCtes) {
        List<Cte> scope = new ArrayList<>(visibleCtes);
        int i = lo;
        if (word(i).equals("WITH")) {
            i++;
            if (word(i).equals("RECURSIVE")) {
                i++;
            }
            while (i < hi && isName(i)) {
                Cte cte = new Cte();
                cte.name = i;
                defined[i] = true;
                int j = i + 1;
                if (is(j, "(")) {
                    for (int k = j + 1; k < match[j]; k++) {
                        if (isName(k)) {
                            cte.columns.add(name(k));
                            defined[k] = true;
                        }
                    }
                    j = match[j] + 1;
                }
                while (j < hi && !is(j, "(")) {
                    j++;
                }
                if (j >= hi) {
                    return;
                }
                ctes.add(cte);
                scope.add(cte);
                query(j + 1, match[j], outer, cte, null, scope);
                i = match[j] + 1;
                if (!is(i, ",")) {
                    break;
                }
                i++;
            }
        }
        List<Block> branches = new ArrayList<>();
        int start = i;
        for (int k = i; k <= hi; k = k < hi ? skip(k) : hi + 1) {
            if (k == hi || SET_OPERATORS.contains(word(k))) {
                if (k > start) {
                    Block b = new Block();
                    b.start = start;
                    b.end = k;
                    b.outer = outer;
                    b.cteOf = cteOf;
                    b.derivedOf = derivedOf;
                    branches.add(b);
                    blocks.add(b);
                }
                start = k + (word(k + 1).equals("ALL") || word(k + 1).equals("DISTINCT") ? 2 : 1);
            }
        }
        for (Block b : branches) {
            b.first = branches.getFirst();
            b.last = branches.getLast();
            block(b, scope);
        }
        if (cteOf != null && !branches.isEmpty()) {
            cteOf.body = branches.getFirst();
        }
        if (derivedOf != null && !branches.isEmpty()) {
            derivedOf.derived = branches.getFirst();
        }
    }

    private void block(Block b, List<Cte> scope) {
        for (int i = b.start; i < b.end; i++) {
            owner[i] = b;
        }
        for (int i = b.start; i < b.end; i = skip(i)) {
            String w = word(i);
            if (CLAUSES.contains(w) && !(w.equals("FROM") && word(i - 1).equals("DISTINCT"))) {
                b.clauses.add(new int[] {i});
            }
        }
        String first = word(b.start);
        if (first.equals("SELECT")) {
            int i = b.start + 1;
            while (word(i).equals("DISTINCT") || word(i).equals("ALL")) {
                i++;
            }
            if (word(i).equals("TOP")) {
                i = skip(i + 1);
            }
            int end = b.clauses.isEmpty() ? b.end : b.clauses.getFirst()[0];
            int from = i;
            for (int k = i; k <= end; k = k < end ? skip(k) : end + 1) {
                if (k == end || is(k, ",")) {
                    if (k > from) {
                        b.items.add(item(from, k));
                    }
                    from = k + 1;
                }
            }
        }
        if (first.equals("UPDATE")) {
            source(b, b.start + 1, b.end, scope);
        }
        int[] from = b.clause("FROM", this);
        if (from != null) {
            int i = source(b, from[0], from[1], scope);
            boolean joined = false;
            boolean comma = false;
            while (i < from[1]) {
                if (is(i, ",")) {
                    comma = true;
                    i = source(b, i + 1, from[1], scope);
                } else if (word(i).equals("JOIN") || word(i).equals("APPLY")) {
                    joined = true;
                    i = source(b, i + 1, from[1], scope);
                } else {
                    i = skip(i);
                }
            }
            for (Source s : b.sources) {
                s.comma = comma;
                s.joined = joined;
            }
        }
        // Le sottoquery che non sono sorgenti: vedono questo blocco.
        for (int i = b.start; i < b.end; i++) {
            if (is(i, "(") && owner[i + 1] == b && (word(i + 1).equals("SELECT") || word(i + 1).equals("WITH"))) {
                query(i + 1, match[i], b, null, null, scope);
                i = match[i];
            }
        }
    }

    private Item item(int from, int to) {
        Item item = new Item();
        item.from = from;
        item.to = to;
        int last = to - 1;
        if (last > from && isName(last) && !is(last - 1, ".") && (word(last - 1).equals("AS")
                || word(last - 1).equals("END") || is(last - 1, ")") || isName(last - 1)
                || t.get(last - 1).type() == TokenType.STRING || t.get(last - 1).type() == TokenType.NUMBER)) {
            item.alias = last;
            defined[last] = true;
        }
        return item;
    }

    private int source(Block b, int i, int hi, List<Cte> scope) {
        if (word(i).equals("ONLY")) {
            i++;
        }
        boolean lateral = word(i).equals("LATERAL");
        if (lateral) {
            i++;
        }
        if (i >= hi) {
            return hi;
        }
        Source s = new Source();
        s.block = b;
        if (is(i, "(")) {
            if (word(i + 1).equals("SELECT") || word(i + 1).equals("WITH")) {
                query(i + 1, match[i], lateral ? b : b.outer, null, s, scope);
                i = match[i] + 1;
            } else {
                return i + 1;
            }
        } else if (isName(i)) {
            s.first = i;
            while (is(i + 1, ".") && isName(i + 2)) {
                i += 2;
            }
            s.last = i;
            s.name = name(i);
            s.schema = i - 2 >= s.first ? name(i - 2) : null;
            for (int k = s.first; k <= i; k++) {
                defined[k] = true;
            }
            i++;
            if (is(i, "(")) {
                s.function = true;
                i = match[i] + 1;
            } else if (s.schema == null) {
                for (Cte c : scope) {
                    if (name(c.name).equals(s.name)) {
                        s.cte = c;
                    }
                }
            }
        } else {
            return i + 1;
        }
        s.end = i;
        int alias = word(i).equals("AS") ? i + 1 : i;
        if (alias < hi && isName(alias)) {
            s.alias = alias;
            defined[alias] = true;
            i = alias + 1;
            if (is(i, "(")) {
                for (int k = i + 1; k < match[i]; k++) {
                    if (isName(k)) {
                        s.columns.add(name(k));
                        defined[k] = true;
                    }
                }
                i = match[i] + 1;
            }
            s.end = i;
        }
        b.sources.add(s);
        return i;
    }

    private void references() {
        for (int i = 0; i < t.size(); i++) {
            if (defined[i] || !isName(i) || is(i - 1, ".") || word(i - 1).equals("AS") || is(i - 1, "::")
                    || is(i - 1, ":") || owner[i] == null) {
                continue;
            }
            int last = i;
            while (is(last + 1, ".") && isName(last + 2)) {
                last += 2;
            }
            boolean star = is(last + 1, ".") && is(last + 2, "*");
            if (!is(last + 1, "(")) {
                refs.add(new Ref(i, last, star, owner[i]));
            }
            i = last;
        }
    }

    /** La sorgente che il qualificatore indica, cercata dal blocco verso l'esterno. */
    Source resolve(Block from, String qualifier) {
        for (Block b = from; b != null; b = b.outer) {
            for (Source s : b.sources) {
                if (visible(s).equals(qualifier)) {
                    return s;
                }
            }
        }
        return null;
    }

    static boolean inside(Block b, Block ancestor) {
        for (; b != null; b = b.outer) {
            if (b == ancestor) {
                return true;
            }
        }
        return false;
    }
}
