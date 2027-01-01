package deer.client.sqltools.why;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Scompone una SELECT nei suoi passi (tabella iniziale, JOIN, condizioni del WHERE, raggruppamento, DISTINCT,
 * limite), ognuno con l'SQL che ne conta le righe, fatto con i pezzi di testo scritti dall'utente. È una lista di
 * ciò che si sa scomporre con certezza: per il resto dà un motivo, mai un risultato approssimato.
 */
public final class RowFunnel {
    /** Perché una query non si scompone. */
    public enum Reason {
        NOT_SELECT, SEVERAL_STATEMENTS, SET_OPERATION, RECURSIVE_CTE, COMMA_JOIN, NO_FROM, UNKNOWN_FUNCTION,
        WRITES, CLAUSE, SYNTAX
    }

    public enum Kind { FROM, JOIN, OUTER_JOIN, WHERE, GROUP, HAVING, AGGREGATE, DISTINCT, LIMIT }

    public enum Cause {
        NULL_VALUES, SPACES, LETTER_CASE, EQUALS_NULL, EMPTY_SUBQUERY, NULL_IN_SUBQUERY, DUPLICATE_KEY,
        OUTER_CANCELLED
    }

    /**
     * Un controllo su un passo sospetto.
     *
     * @param countSql il conteggio che sostiene la causa; {@code null} se la causa si legge dal testo
     * @param whenZero vero se la causa c'è quando il conteggio è zero
     */
    public record Probe(Cause cause, String countSql, boolean whenZero) {}

    /**
     * Un passo dell'imbuto.
     *
     * @param label il pezzo di query dell'utente
     * @param droppedSql le righe che il passo scarta, o {@code null}
     * @param repeatedSql le chiavi ripetute di un JOIN, o {@code null}
     */
    public record Step(Kind kind, String label, String countSql, String droppedSql, String repeatedSql,
            List<Probe> probes) {}

    /**
     * La query principale o una CTE.
     *
     * @param name il nome della CTE; {@code null} per la query principale
     * @param reason perché non si scompone; {@code null} se si scompone
     * @param detail la parola che ha fermato la scomposizione, o vuoto
     */
    public record Query(String name, List<Step> steps, Reason reason, String detail) {}

    private static final class Unsupported extends RuntimeException {
        private final Reason reason;
        private final String detail;

        private Unsupported(Reason reason, String detail) {
            super(reason.name(), null, false, false);
            this.reason = reason;
            this.detail = detail;
        }
    }

    /** Funzioni senza effetti: una funzione che non è qui non si esegue. */
    private static final Set<String> SAFE = Set.of("ABS", "ACOS", "ASIN", "ATAN", "AVG", "CAST", "CEIL", "CEILING",
            "CHAR_LENGTH", "COALESCE", "CONCAT", "CONCAT_WS", "CONVERT", "COS", "COUNT", "DATE", "DATEADD",
            "DATEDIFF", "DATEPART", "DATE_PART", "DATE_TRUNC", "DATE_FORMAT", "DAY", "DECODE", "DENSE_RANK", "EXP",
            "EXTRACT", "FIRST_VALUE", "FLOOR", "GREATEST", "GROUP_CONCAT", "IFNULL", "IIF", "INITCAP", "INSTR",
            "ISNULL", "LAG", "LAST_VALUE", "LEAD", "LEAST", "LEFT", "LEN", "LENGTH", "LISTAGG", "LN", "LOG",
            "LOWER", "LPAD", "LTRIM", "MAX", "MIN", "MOD", "MONTH", "NULLIF", "NVL", "NVL2", "POSITION", "POWER",
            "RANK", "REPLACE", "RIGHT", "ROUND", "ROW_NUMBER", "RPAD", "RTRIM", "SIGN", "SIN", "SQRT",
            "STRFTIME", "STRING_AGG", "SUBSTR", "SUBSTRING", "SUM", "TAN", "TO_CHAR", "TO_DATE", "TO_NUMBER",
            "TO_TIMESTAMP", "TRIM", "TRUNC", "TRY_CAST", "UPPER", "YEAR", "ARRAY_AGG", "BOOL_AND", "BOOL_OR");
    /** Parole che possono stare davanti a una parentesi senza essere una funzione. */
    private static final Set<String> BEFORE_PAREN = Set.of("ALL", "AND", "ANY", "AS", "BETWEEN", "BY", "CASE",
            "DISTINCT", "ELSE", "EXISTS", "FROM", "HAVING", "IN", "JOIN", "LIKE", "NOT", "ON", "OR", "OVER",
            "SELECT", "SOME", "THEN", "TOP", "USING", "VALUES", "WHEN", "WHERE", "WITH", "FILTER", "GROUP",
            "CHAR", "VARCHAR", "NVARCHAR", "DECIMAL", "NUMERIC", "VARCHAR2", "TIMESTAMP");
    private static final Set<String> WRITE_WORDS = Set.of("INSERT", "UPDATE", "DELETE", "MERGE", "INTO", "NEXTVAL",
            "SETVAL", "DROP", "ALTER", "CREATE", "TRUNCATE", "GRANT", "REVOKE", "CALL", "EXEC", "EXECUTE");
    private static final Set<String> AGGREGATES = Set.of("COUNT", "SUM", "AVG", "MIN", "MAX", "STRING_AGG",
            "GROUP_CONCAT", "LISTAGG", "ARRAY_AGG", "BOOL_AND", "BOOL_OR");
    private static final Set<String> JOIN_WORDS = Set.of("JOIN", "INNER", "LEFT", "RIGHT", "FULL", "CROSS",
            "NATURAL");

    private final String text;
    private final List<Token> tokens;

    private RowFunnel(String text, SqlFlavor flavor) {
        this.text = text;
        this.tokens = new SqlLexer(flavor).tokenize(text).stream().filter(Token::significant).toList();
    }

    /**
     * Scompone un'istruzione: prima la query principale, poi le CTE. Se la principale non si può eseguire
     * senza rischi o non si capisce, c'è solo lei, con il motivo.
     */
    public static List<Query> of(String sql, SqlFlavor flavor) {
        RowFunnel f = new RowFunnel(sql == null ? "" : sql, flavor);
        try {
            return f.queries();
        } catch (Unsupported e) {
            return List.of(new Query(null, List.of(), e.reason, e.detail));
        }
    }

    private List<Query> queries() {
        int end = tokens.size();
        while (end > 0 && is(end - 1, ";")) {
            end--;
        }
        checkSafety(end);
        int at = 0;
        List<String> names = new ArrayList<>();
        List<String> definitions = new ArrayList<>();
        List<int[]> bodies = new ArrayList<>();
        if (end > 0 && is(0, "WITH")) {
            at = 1;
            if (at < end && is(at, "RECURSIVE")) {
                throw new Unsupported(Reason.RECURSIVE_CTE, "");
            }
            do {
                int start = at;
                String name = tokens.get(at).text();
                at++;
                if (is(at, "(")) {
                    at = close(at, end) + 1;
                }
                require(at < end && is(at, "AS"));
                at++;
                while (at < end && !is(at, "(")) {
                    at++;
                }
                require(at < end);
                int closing = close(at, end);
                // Una CTE che nomina se stessa è ricorsiva anche senza RECURSIVE.
                for (int i = at + 1; i < closing - 1; i++) {
                    if ((is(i, "FROM") || is(i, "JOIN")) && tokens.get(i + 1).text().equalsIgnoreCase(name)) {
                        throw new Unsupported(Reason.RECURSIVE_CTE, name);
                    }
                }
                names.add(name);
                definitions.add(slice(start, closing + 1));
                bodies.add(new int[] {at + 1, closing});
                at = closing + 1;
            } while (at < end && is(at, ",") && ++at > 0);
        }
        List<Query> out = new ArrayList<>();
        out.add(query(null, at, end, with(definitions)));
        for (int i = 0; i < names.size(); i++) {
            out.add(query(names.get(i), bodies.get(i)[0], bodies.get(i)[1], with(definitions.subList(0, i))));
        }
        return out;
    }

    private static String with(List<String> definitions) {
        return definitions.isEmpty() ? "" : "WITH " + String.join(",\n", definitions) + "\n";
    }

    private void checkSafety(int end) {
        for (int i = 0; i < end; i++) {
            Token t = tokens.get(i);
            if (is(i, ";")) {
                throw new Unsupported(Reason.SEVERAL_STATEMENTS, "");
            }
            if (t.type() == TokenType.PARAMETER) {
                throw new Unsupported(Reason.SYNTAX, t.text());
            }
            if (word(t) && WRITE_WORDS.contains(upper(i))) {
                throw new Unsupported(Reason.WRITES, t.text());
            }
            if (i + 1 < end && is(i + 1, "(") && (word(t) || t.type() == TokenType.QUOTED_IDENTIFIER)) {
                boolean qualified = i > 0 && is(i - 1, ".");
                // «WITH nome (colonne) AS»: non è una chiamata.
                boolean cteColumns = i > 0 && (is(i - 1, "WITH") || is(i - 1, ",") && followedByAs(i + 1, end));
                if (!cteColumns && (qualified || t.type() == TokenType.QUOTED_IDENTIFIER
                        || !SAFE.contains(upper(i)) && !BEFORE_PAREN.contains(upper(i)))) {
                    throw new Unsupported(Reason.UNKNOWN_FUNCTION, t.text());
                }
            }
        }
    }

    private boolean followedByAs(int open, int end) {
        int closing = close(open, end);
        return closing + 1 < end && is(closing + 1, "AS") && closing + 2 < end && is(closing + 2, "(");
    }

    private Query query(String name, int from, int to, String with) {
        try {
            return new Query(name, steps(from, to, with), null, "");
        } catch (Unsupported e) {
            return new Query(name, List.of(), e.reason, e.detail);
        }
    }

    private record Join(Kind kind, int start, int end, String alias, int source, int sourceEnd, int on) {}

    private List<Step> steps(int start, int end, String with) {
        if (start >= end || !is(start, "SELECT")) {
            throw new Unsupported(Reason.NOT_SELECT, "");
        }
        int from = -1;
        int where = -1;
        int group = -1;
        int having = -1;
        int order = -1;
        int limit = -1;
        int depth = 0;
        for (int i = start + 1; i < end; i++) {
            if (is(i, "(")) {
                depth++;
            } else if (is(i, ")")) {
                depth--;
            }
            if (depth != 0 || !word(tokens.get(i)) || is(i - 1, ".")) {
                continue;
            }
            switch (upper(i)) {
                case "FROM" -> {
                    if (from < 0 && !is(i - 1, "DISTINCT")) {
                        from = i;
                    }
                }
                case "WHERE" -> where = i;
                case "GROUP" -> group = is(i - 1, "WITHIN") ? group : i;
                case "HAVING" -> having = i;
                case "ORDER" -> order = i;
                case "LIMIT", "OFFSET", "FETCH" -> limit = limit < 0 ? i : limit;
                case "UNION", "INTERSECT", "EXCEPT", "MINUS" ->
                    throw new Unsupported(Reason.SET_OPERATION, upper(i));
                case "FOR", "WINDOW", "QUALIFY", "CONNECT", "PIVOT", "UNPIVOT", "APPLY", "LATERAL" ->
                    throw new Unsupported(Reason.CLAUSE, upper(i));
                default -> { }
            }
        }
        require(depth == 0);
        if (from < 0) {
            throw new Unsupported(Reason.NO_FROM, "");
        }
        boolean distinct = is(start + 1, "DISTINCT");
        if (distinct && is(start + 2, "ON")) {
            throw new Unsupported(Reason.CLAUSE, "DISTINCT ON");
        }
        boolean top = is(start + 1, "TOP") || distinct && is(start + 2, "TOP");
        int whereEnd = first(end, group, having, order, limit);
        int fromEnd = first(whereEnd, where);
        List<Join> joins = joins(from + 1, fromEnd);
        Join base = joins.getFirst();

        List<Step> steps = new ArrayList<>();
        String source = "FROM " + slice(base.start, base.end);
        steps.add(new Step(Kind.FROM, slice(base.start, base.end), with + "SELECT COUNT(*) " + source, null, null,
                List.of()));
        for (Join j : joins.subList(1, joins.size())) {
            String before = source;
            source = before + "\n" + slice(j.start, j.end);
            steps.add(join(j, with, before, source));
        }

        List<String> conditions = new ArrayList<>();
        if (where >= 0) {
            for (int[] c : conditions(where + 1, whereEnd)) {
                String before = source + filter(conditions);
                String condition = slice(c[0], c[1]);
                String dropped = with + "SELECT * " + before + and(conditions) + negated(condition);
                List<Probe> probes = probes(c[0], c[1], with, source, conditions, joins);
                conditions.add(condition);
                steps.add(new Step(Kind.WHERE, condition, with + "SELECT COUNT(*) " + source + filter(conditions),
                        dropped, null, probes));
            }
        }
        source += filter(conditions);

        String list = slice(start + 1, from);
        String grouped = "";
        if (group >= 0) {
            int groupEnd = first(end, having, order, limit);
            grouped = "\n" + slice(group, groupEnd);
            // Con posizioni o alias il raggruppamento ha bisogno delle colonne scritte dall'utente.
            boolean needsList = usesList(group + 2, first(end, order, limit), start + 1, from);
            String columns = needsList ? list : "1 AS deer_one";
            steps.add(new Step(Kind.GROUP, slice(group, groupEnd),
                    counted(with, "SELECT " + columns + "\n" + source + grouped), null, null, List.of()));
            if (having >= 0) {
                String clause = slice(having, first(end, order, limit));
                grouped += "\n" + clause;
                steps.add(new Step(Kind.HAVING, clause,
                        counted(with, "SELECT " + columns + "\n" + source + grouped), null, null, List.of()));
            }
        } else if (having >= 0) {
            throw new Unsupported(Reason.CLAUSE, "HAVING");
        } else if (aggregates(start + 1, from)) {
            steps.add(new Step(Kind.AGGREGATE, list, counted(with, "SELECT " + list + "\n" + source), null, null,
                    List.of()));
        }
        if (distinct) {
            steps.add(new Step(Kind.DISTINCT, "DISTINCT",
                    counted(with, "SELECT " + list + "\n" + source + grouped), null, null, List.of()));
        }
        if (limit >= 0 || top) {
            steps.add(new Step(Kind.LIMIT, limit >= 0 ? slice(limit, end) : "TOP",
                    counted(with, slice(start, end)), null, null, List.of()));
        }
        return List.copyOf(steps);
    }

    private static String counted(String with, String select) {
        return with + "SELECT COUNT(*) FROM (\n" + select + "\n) deer_step";
    }

    private static String filter(List<String> conditions) {
        return conditions.isEmpty() ? "" : "\nWHERE (" + String.join("\n) AND (", conditions) + "\n)";
    }

    private static String and(List<String> conditions) {
        return conditions.isEmpty() ? "\nWHERE " : " AND ";
    }

    /** Vero anche per le righe in cui la condizione è sconosciuta per un NULL, su ogni motore. */
    private static String negated(String condition) {
        return "CASE WHEN (" + condition + "\n) THEN 0 ELSE 1 END = 1";
    }

    private List<Join> joins(int from, int to) {
        List<Integer> cuts = new ArrayList<>();
        int depth = 0;
        for (int i = from; i < to; i++) {
            if (is(i, "(")) {
                depth++;
            } else if (is(i, ")")) {
                depth--;
            } else if (depth == 0 && is(i, ",")) {
                throw new Unsupported(Reason.COMMA_JOIN, "");
            } else if (depth == 0 && word(tokens.get(i)) && JOIN_WORDS.contains(upper(i)) && !is(i + 1, "(")
                    && !is(i - 1, ".") && (i == from || !JOIN_WORDS.contains(upper(i - 1)) && !is(i - 1, "OUTER"))) {
                cuts.add(i);
            }
        }
        cuts.add(to);
        require(cuts.getFirst() > from);
        List<Join> out = new ArrayList<>();
        out.add(new Join(Kind.FROM, from, cuts.getFirst(), alias(from, cuts.getFirst()), from, cuts.getFirst(), -1));
        for (int n = 0; n + 1 < cuts.size(); n++) {
            int start = cuts.get(n);
            int end = cuts.get(n + 1);
            int source = start;
            Kind kind = Kind.JOIN;
            while (source < end && !is(source, "JOIN")) {
                if (is(source, "LEFT") || is(source, "RIGHT") || is(source, "FULL")) {
                    kind = Kind.OUTER_JOIN;
                }
                source++;
            }
            source++;
            require(source < end);
            int on = -1;
            int level = 0;
            for (int i = source; i < end && on < 0; i++) {
                if (is(i, "(")) {
                    level++;
                } else if (is(i, ")")) {
                    level--;
                } else if (level == 0 && (is(i, "ON") || is(i, "USING"))) {
                    on = i;
                }
            }
            int sourceEnd = on < 0 ? end : on;
            out.add(new Join(kind, start, end, alias(source, sourceEnd), source, sourceEnd, on));
        }
        return out;
    }

    private String alias(int from, int to) {
        require(from < to);
        require(!is(from, "(") || from + 1 < to && (is(from + 1, "SELECT") || is(from + 1, "WITH")));
        return tokens.get(to - 1).text();
    }

    private Step join(Join j, String with, String before, String after) {
        String table = slice(j.source, j.sourceEnd);
        List<Probe> probes = new ArrayList<>();
        String dropped = null;
        String repeated = null;
        if (j.on >= 0 && is(j.on, "ON")) {
            String on = slice(j.on + 1, j.end);
            dropped = with + "SELECT * " + before + "\nWHERE NOT EXISTS (SELECT 1 FROM " + table + " WHERE " + on
                    + "\n)";
            Set<String> keys = new LinkedHashSet<>();
            for (int[] e : equalities(j.on + 1, j.end)) {
                String left = slice(e[0], e[1]);
                String right = slice(e[1] + 1, e[2]);
                boolean leftIsNew = qualifier(e[0], e[1]).equalsIgnoreCase(j.alias);
                boolean rightIsNew = qualifier(e[1] + 1, e[2]).equalsIgnoreCase(j.alias);
                if (leftIsNew == rightIsNew) {
                    continue;
                }
                keys.add(leftIsNew ? left : right);
                String old = leftIsNew ? right : left;
                probes.add(new Probe(Cause.NULL_VALUES,
                        with + "SELECT COUNT(*) " + before + "\nWHERE " + old + " IS NULL", false));
                String head = with + "SELECT COUNT(*) " + before + "\nJOIN " + table + " ON ";
                String different = " AND " + left + " <> " + right;
                probes.add(new Probe(Cause.SPACES,
                        head + "TRIM(" + left + ") = TRIM(" + right + ")" + different, false));
                probes.add(new Probe(Cause.LETTER_CASE,
                        head + "LOWER(" + left + ") = LOWER(" + right + ")" + different, false));
            }
            if (!keys.isEmpty()) {
                String columns = String.join(", ", keys);
                String grouped = " FROM " + table + " GROUP BY " + columns + " HAVING COUNT(*) > 1";
                probes.add(new Probe(Cause.DUPLICATE_KEY,
                        counted(with, "SELECT COUNT(*) AS deer_many" + grouped), false));
                repeated = with + "SELECT " + columns + ", COUNT(*) AS deer_many" + grouped + " ORDER BY COUNT(*) DESC";
            }
        }
        return new Step(j.kind, slice(j.start, j.end), with + "SELECT COUNT(*) " + after, dropped, repeated,
                List.copyOf(probes));
    }

    /** Le uguaglianze fra due colonne di una condizione: inizio, posizione dell'uguale, fine. */
    private List<int[]> equalities(int from, int to) {
        List<int[]> out = new ArrayList<>();
        for (int[] c : conditions(from, to)) {
            int left = column(c[0], c[1]);
            if (left > c[0] && left < c[1] && is(left, "=") && column(left + 1, c[1]) == c[1]) {
                out.add(new int[] {c[0], left, c[1]});
            }
        }
        return out;
    }

    /** Dove finisce il nome di colonna che comincia qui; {@code from} se non ce n'è uno. */
    private int column(int from, int to) {
        int i = from;
        while (i < to && (word(tokens.get(i)) || tokens.get(i).type() == TokenType.QUOTED_IDENTIFIER)
                && !is(i, "NULL")) {
            i++;
            if (i < to && is(i, ".")) {
                i++;
            } else {
                return i;
            }
        }
        return from;
    }

    private String qualifier(int from, int to) {
        return to - from >= 3 ? tokens.get(to - 3).text() : "";
    }

    /** Le condizioni unite da AND al primo livello; con un OR allo stesso livello restano una sola. */
    private List<int[]> conditions(int from, int to) {
        List<int[]> out = new ArrayList<>();
        int depth = 0;
        int cases = 0;
        int between = 0;
        int start = from;
        for (int i = from; i < to; i++) {
            if (is(i, "(")) {
                depth++;
            } else if (is(i, ")")) {
                depth--;
            } else if (is(i, "CASE")) {
                cases++;
            } else if (is(i, "END")) {
                cases--;
            } else if (depth == 0 && cases == 0) {
                if (is(i, "OR")) {
                    return List.of(new int[] {from, to});
                }
                if (is(i, "BETWEEN")) {
                    between++;
                } else if (is(i, "AND")) {
                    if (between > 0) {
                        between--;
                    } else {
                        out.add(new int[] {start, i});
                        start = i + 1;
                    }
                }
            }
        }
        out.add(new int[] {start, to});
        require(out.stream().allMatch(c -> c[0] < c[1]));
        return out;
    }

    private List<Probe> probes(int from, int to, String with, String source, List<String> earlier, List<Join> joins) {
        List<Probe> probes = new ArrayList<>();
        String before = with + "SELECT COUNT(*) " + source + filter(earlier) + and(earlier);
        String condition = slice(from, to);
        int op = column(from, to);
        if (op > from && op < to) {
            String column = slice(from, op);
            if ((is(op, "=") || is(op, "<>") || is(op, "!=")) && op + 2 == to && is(op + 1, "NULL")) {
                probes.add(new Probe(Cause.EQUALS_NULL, null, false));
            }
            if (!(is(op, "IS"))) {
                probes.add(new Probe(Cause.NULL_VALUES, before + column + " IS NULL", false));
            }
            if ((is(op, "=") || is(op, "LIKE")) && op + 2 == to && tokens.get(op + 1).type() == TokenType.STRING) {
                String value = slice(op + 1, to);
                String operator = " " + tokens.get(op).text() + " ";
                probes.add(new Probe(Cause.SPACES, before + "TRIM(" + column + ")" + operator + "TRIM(" + value
                        + ") AND " + negated(condition), false));
                probes.add(new Probe(Cause.LETTER_CASE, before + "LOWER(" + column + ")" + operator + "LOWER("
                        + value + ") AND " + negated(condition), false));
            }
        }
        // Una condizione sul lato facoltativo di un OUTER JOIN scarta le righe senza corrispondenza.
        for (int i = from; i + 2 < to; i++) {
            if (!is(i + 1, ".")) {
                continue;
            }
            for (Join j : joins) {
                if (j.kind == Kind.OUTER_JOIN && j.alias.equalsIgnoreCase(tokens.get(i).text()) && j.on >= 0
                        && is(j.on, "ON") && !is(j.start, "RIGHT")) {
                    for (int[] e : equalities(j.on + 1, j.end)) {
                        int a = qualifier(e[0], e[1]).equalsIgnoreCase(j.alias) ? e[0] : e[1] + 1;
                        int b = a == e[0] ? e[1] : e[2];
                        probes.add(new Probe(Cause.OUTER_CANCELLED,
                                before + slice(a, b) + " IS NULL AND " + negated(condition), false));
                        break;
                    }
                    i = to;
                    break;
                }
            }
        }
        for (int i = from; i + 1 < to; i++) {
            if (is(i, "(") && is(i + 1, "SELECT")) {
                int closing = close(i, to);
                String sub = slice(i + 1, closing);
                probes.add(new Probe(Cause.EMPTY_SUBQUERY, counted(with, sub), true));
                int named = column(i + 2, closing);
                if (i >= from + 2 && is(i - 1, "IN") && is(i - 2, "NOT") && named > i + 2 && is(named, "FROM")) {
                    probes.add(new Probe(Cause.NULL_IN_SUBQUERY, counted(with, sub) + " WHERE "
                            + tokens.get(named - 1).text() + " IS NULL", false));
                }
                i = closing;
            }
        }
        return List.copyOf(probes);
    }

    private boolean usesList(int from, int to, int listFrom, int listTo) {
        Set<String> aliases = new LinkedHashSet<>();
        int depth = 0;
        for (int i = listFrom; i < listTo; i++) {
            depth += is(i, "(") ? 1 : is(i, ")") ? -1 : 0;
            boolean last = i + 1 == listTo || is(i + 1, ",");
            if (depth == 0 && last && i > listFrom && !is(i - 1, ".") && !is(i - 1, ",")) {
                aliases.add(upper(i));
            }
        }
        for (int i = from; i < to; i++) {
            if (tokens.get(i).type() == TokenType.NUMBER && (is(i - 1, ",") || is(i - 1, "BY"))
                    || aliases.contains(upper(i))) {
                return true;
            }
        }
        return false;
    }

    private boolean aggregates(int from, int to) {
        for (int i = from; i + 1 < to; i++) {
            if (AGGREGATES.contains(upper(i)) && is(i + 1, "(")) {
                int closing = close(i + 1, to);
                if (closing + 1 >= to || !is(closing + 1, "OVER")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static int first(int otherwise, int... positions) {
        int min = otherwise;
        for (int p : positions) {
            if (p >= 0 && p < min) {
                min = p;
            }
        }
        return min;
    }

    private int close(int open, int end) {
        int depth = 0;
        for (int i = open; i < end; i++) {
            if (is(i, "(")) {
                depth++;
            } else if (is(i, ")") && --depth == 0) {
                return i;
            }
        }
        throw new Unsupported(Reason.SYNTAX, "(");
    }

    private static void require(boolean ok) {
        if (!ok) {
            throw new Unsupported(Reason.SYNTAX, "");
        }
    }

    private String slice(int from, int to) {
        require(from < to && to <= tokens.size());
        return text.substring(tokens.get(from).start(), tokens.get(to - 1).end());
    }

    private boolean is(int i, String word) {
        return i >= 0 && i < tokens.size() && tokens.get(i).text().equalsIgnoreCase(word);
    }

    private String upper(int i) {
        return tokens.get(i).text().toUpperCase(Locale.ROOT);
    }

    private static boolean word(Token t) {
        return t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER;
    }
}
