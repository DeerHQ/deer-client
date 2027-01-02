package deer.client.sqltools.rewrite;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import deer.client.sql.Token;
import deer.client.sql.TokenType;

/**
 * Una sottoquery aggregata e correlata nell'elenco delle colonne diventa un
 * LEFT JOIN su un'aggregazione calcolata prima, una volta per chiave.
 */
final class ScalarSubqueryRewrite {
    private static final Set<String> AGGREGATES = Set.of("COUNT", "SUM", "MIN", "MAX", "AVG");
    private static final Set<String> FORBIDDEN = Set.of("GROUP", "HAVING", "UNION", "INTERSECT", "EXCEPT", "MINUS");
    private static final Set<String> FROM_END = Set.of("WHERE", "ORDER", "LIMIT", "OFFSET", "FETCH", "FOR", "WINDOW",
            "CONNECT", "START", "OPTION");
    private static final String ALIAS = "agg1";

    private ScalarSubqueryRewrite() {}

    static Optional<Rewrite> propose(String sql, List<Token> t) {
        if (t.isEmpty() || !word(t.getFirst(), "SELECT")) {
            return Optional.empty();
        }
        int from = -1;
        int end = -1;
        int open = -1;
        int depth = 0;
        for (int i = 1; i < t.size(); i++) {
            Token k = t.get(i);
            if (is(k, "(")) {
                if (depth == 0 && from < 0 && open < 0 && i + 1 < t.size() && word(t.get(i + 1), "SELECT")
                        && (is(t.get(i - 1), ",") || word(t.get(i - 1), "SELECT"))) {
                    open = i;
                }
                depth++;
            } else if (is(k, ")")) {
                depth--;
            } else if (depth == 0) {
                if (FORBIDDEN.stream().anyMatch(w -> word(k, w))) {
                    return Optional.empty();
                }
                if (word(k, "FROM") && from < 0) {
                    from = i;
                } else if (from >= 0 && end < 0 && (FROM_END.stream().anyMatch(w -> word(k, w)) || is(k, ";"))) {
                    end = i;
                } else if (from >= 0 && end < 0 && is(k, ",")) {
                    // Con le virgole nel FROM il JOIN si legherebbe solo all'ultima tabella.
                    return Optional.empty();
                } else if (from < 0 && is(k, "*") && (word(t.get(i - 1), "SELECT") || is(t.get(i - 1), ",")
                        || is(t.get(i - 1), "."))) {
                    // Un asterisco mostrerebbe anche le colonne del JOIN.
                    return Optional.empty();
                }
            }
        }
        if (open < 0 || from < 0) {
            return Optional.empty();
        }
        end = end < 0 ? t.size() : end;
        // ( SELECT f ( argomento ) FROM tabella [AS] [alias] WHERE a.k = b.k )
        int i = open + 2;
        if (i + 1 >= t.size() || !AGGREGATES.contains(t.get(i).text().toUpperCase(java.util.Locale.ROOT))
                || !is(t.get(i + 1), "(")) {
            return Optional.empty();
        }
        String function = t.get(i).text().toUpperCase(java.util.Locale.ROOT);
        int argumentStart = i + 2;
        int j = argumentStart;
        for (int d = 1; j < t.size(); j++) {
            if (is(t.get(j), "(")) {
                d++;
            } else if (is(t.get(j), ")") && --d == 0) {
                break;
            }
            if (word(t.get(j), "SELECT") || word(t.get(j), "DISTINCT")) {
                return Optional.empty();
            }
        }
        int argumentEnd = j;
        if (argumentEnd >= t.size() - 1 || !word(t.get(argumentEnd + 1), "FROM")) {
            return Optional.empty();
        }
        int tableStart = argumentEnd + 2;
        int where = tableStart;
        while (where < t.size() && !word(t.get(where), "WHERE") && !is(t.get(where), ")")) {
            where++;
        }
        // Dopo WHERE esattamente: a . k = b . k )
        if (where + 8 >= t.size() || !word(t.get(where), "WHERE") || !is(t.get(where + 2), ".")
                || !is(t.get(where + 4), "=") || !is(t.get(where + 6), ".") || !is(t.get(where + 8), ")")) {
            return Optional.empty();
        }
        int p = tableStart;
        if (p >= where || !identifier(t.get(p))) {
            return Optional.empty();
        }
        String name = t.get(p).text();
        while (p + 2 < where && is(t.get(p + 1), ".") && identifier(t.get(p + 2))) {
            p += 2;
            name = t.get(p).text();
        }
        String inner = name;
        int rest = where - p - 1;
        if (rest == 1 && identifier(t.get(p + 1))) {
            inner = t.get(p + 1).text();
        } else if (rest == 2 && word(t.get(p + 1), "AS") && identifier(t.get(p + 2))) {
            inner = t.get(p + 2).text();
        } else if (rest != 0) {
            return Optional.empty();
        }
        String first = t.get(where + 1).text();
        String second = t.get(where + 5).text();
        int in;
        int out;
        if (first.equalsIgnoreCase(inner) && !second.equalsIgnoreCase(inner)) {
            in = where + 1;
            out = where + 5;
        } else if (second.equalsIgnoreCase(inner) && !first.equalsIgnoreCase(inner)) {
            in = where + 5;
            out = where + 1;
        } else {
            return Optional.empty();
        }
        for (int a = argumentStart; a + 1 < argumentEnd; a++) {
            if (is(t.get(a + 1), ".") && !t.get(a).text().equalsIgnoreCase(inner)) {
                return Optional.empty();
            }
        }
        int close = where + 8;
        String key = text(sql, t, in, in + 3);
        String value = ALIAS + ".v";
        String replacement = (function.equals("COUNT") ? "COALESCE(" + value + ", 0)" : value)
                + sql.substring(t.get(close).end(), t.get(end - 1).end())
                + " LEFT JOIN (SELECT " + key + " AS k, " + text(sql, t, i, argumentEnd + 1) + " AS v FROM "
                + text(sql, t, tableStart, where) + " GROUP BY " + key + ") " + ALIAS
                + " ON " + ALIAS + ".k = " + text(sql, t, out, out + 3);
        return Optional.of(new Rewrite(Rewrite.Kind.SCALAR_TO_JOIN, t.get(open).start(), t.get(end - 1).end(),
                replacement));
    }

    private static String text(String sql, List<Token> t, int from, int to) {
        return sql.substring(t.get(from).start(), t.get(to - 1).end());
    }

    private static boolean identifier(Token t) {
        return t.type() == TokenType.IDENTIFIER || t.type() == TokenType.QUOTED_IDENTIFIER;
    }

    private static boolean word(Token t, String keyword) {
        return (t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER)
                && t.text().equalsIgnoreCase(keyword);
    }

    private static boolean is(Token t, String text) {
        return t.type() != TokenType.STRING && t.type() != TokenType.QUOTED_IDENTIFIER && t.text().equals(text);
    }
}
