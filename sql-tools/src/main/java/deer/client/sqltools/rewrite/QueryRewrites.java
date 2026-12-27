package deer.client.sqltools.rewrite;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Cerca in una query le forme che conviene riscrivere. Lavora sui token, e
 * propone solo quando è sicura di aver capito: un'espressione più complicata
 * di una colonna, una sottoquery con raggruppamenti o unioni, una colonna di
 * cui non si sa la tabella restano come sono.
 */
public final class QueryRewrites {
    /** Le parole che, in una sottoquery, rendono la riscrittura non più ovvia. */
    private static final Set<String> NOT_PLAIN = Set.of("GROUP", "HAVING", "UNION", "INTERSECT", "EXCEPT", "MINUS",
            "LIMIT", "OFFSET", "FETCH", "ORDER", "WINDOW", "FOR", "CONNECT", "START");
    /** Le parole dopo le quali comincia una condizione intera. */
    private static final Set<String> BEFORE_CONDITION = Set.of("WHERE", "AND", "OR", "ON", "HAVING", "WHEN");
    private static final Set<String> JOIN_WORDS = Set.of("JOIN", "INNER", "LEFT", "RIGHT", "FULL", "CROSS",
            "NATURAL", "LATERAL");

    private QueryRewrites() {}

    /**
     * Le riscritture proposte per una query, nell'ordine in cui compaiono.
     *
     * @param sql la query, una sola istruzione
     * @param flavor il dialetto, per dividere il testo in token
     */
    public static List<Rewrite> propose(String sql, SqlFlavor flavor) {
        List<Token> tokens = new SqlLexer(flavor).tokenize(sql).stream().filter(Token::significant).toList();
        List<Rewrite> out = new ArrayList<>();
        for (int i = 0; i + 2 < tokens.size(); i++) {
            if (word(tokens.get(i), "NOT") && word(tokens.get(i + 1), "IN") && is(tokens.get(i + 2), "(")) {
                notIn(sql, tokens, i).ifPresent(out::add);
            }
        }
        return out;
    }

    private static Optional<Rewrite> notIn(String sql, List<Token> tokens, int not) {
        // A sinistra: una colonna, con o senza la tabella davanti, che sia tutta l'espressione.
        int left = operandStart(tokens, not - 1);
        if (left < 0 || (left > 0 && !startsCondition(tokens.get(left - 1)))) {
            return Optional.empty();
        }
        int open = not + 2;
        int close = closing(tokens, open);
        if (close < 0 || !word(tokens.get(open + 1), "SELECT")) {
            return Optional.empty();
        }
        int column = open + 2;
        if (column < close && word(tokens.get(column), "DISTINCT")) {
            column++;
        }
        int columnEnd = operandEnd(tokens, column, close);
        if (columnEnd < 0 || columnEnd >= close || !word(tokens.get(columnEnd), "FROM")) {
            return Optional.empty();
        }
        int from = columnEnd;
        int where = -1;
        int depth = 0;
        for (int i = from + 1; i < close; i++) {
            Token t = tokens.get(i);
            if (is(t, "(")) {
                depth++;
            } else if (is(t, ")")) {
                depth--;
            } else if (depth == 0 && t.type() == TokenType.KEYWORD) {
                String w = t.text().toUpperCase(Locale.ROOT);
                if (NOT_PLAIN.contains(w)) {
                    return Optional.empty();
                }
                if (w.equals("WHERE") && where < 0) {
                    where = i;
                }
            }
        }
        int fromEnd = where < 0 ? close : where;
        if (fromEnd == from + 1) {
            return Optional.empty();
        }
        Optional<String> innerTable = singleTable(tokens, from + 1, fromEnd);
        String innerColumn = text(sql, tokens, column, columnEnd);
        if (columnEnd - column == 1) {
            if (innerTable.isEmpty()) {
                return Optional.empty();
            }
            innerColumn = innerTable.get() + "." + innerColumn;
        }
        String outer = text(sql, tokens, left, not);
        if (not - left == 1) {
            // Senza tabella davanti, dentro la sottoquery il nome indicherebbe una colonna della sottoquery.
            Optional<String> outerTable = enclosingTable(tokens, left);
            if (outerTable.isEmpty() || innerTable.map(outerTable.get()::equalsIgnoreCase).orElse(false)) {
                return Optional.empty();
            }
            outer = outerTable.get() + "." + outer;
        } else if (innerTable.isPresent() && innerTable.get().equalsIgnoreCase(text(sql, tokens, left, not - 2))) {
            // La stessa tabella fuori e dentro, senza alias: il nome dentro indicherebbe quella interna.
            return Optional.empty();
        }
        String fromText = sql.substring(tokens.get(from + 1).start(), tokens.get(fromEnd - 1).end());
        StringBuilder sb = new StringBuilder("NOT EXISTS (SELECT 1 FROM ").append(fromText).append(" WHERE ");
        if (where >= 0) {
            if (where + 1 >= close) {
                return Optional.empty();
            }
            String condition = sql.substring(tokens.get(where + 1).start(), tokens.get(close - 1).end());
            sb.append('(').append(condition).append(") AND ");
        }
        sb.append(innerColumn).append(" = ").append(outer).append(')');
        return Optional.of(new Rewrite(Rewrite.Kind.NOT_IN_TO_NOT_EXISTS, tokens.get(left).start(),
                tokens.get(close).end(), sb.toString()));
    }

    /** Dove comincia la colonna che finisce al token {@code last}: {@code col} o {@code tab.col}; -1 se non è una colonna. */
    private static int operandStart(List<Token> tokens, int last) {
        if (last < 0 || !identifier(tokens.get(last))) {
            return -1;
        }
        int start = last;
        while (start >= 2 && is(tokens.get(start - 1), ".") && identifier(tokens.get(start - 2))) {
            start -= 2;
        }
        return start > 0 && is(tokens.get(start - 1), ".") ? -1 : start;
    }

    /** Dove finisce (escluso) la colonna che comincia al token {@code first}; -1 se non è una colonna. */
    private static int operandEnd(List<Token> tokens, int first, int limit) {
        if (first >= limit || !identifier(tokens.get(first))) {
            return -1;
        }
        int end = first + 1;
        while (end + 1 < limit && is(tokens.get(end), ".") && identifier(tokens.get(end + 1))) {
            end += 2;
        }
        return end;
    }

    /**
     * Il nome con cui indicare l'unica tabella di un {@code FROM}: l'alias se
     * c'è, altrimenti il nome com'è scritto. Vuoto se le tabelle sono più di
     * una, o se non è una tabella semplice.
     */
    private static Optional<String> singleTable(List<Token> tokens, int start, int end) {
        int nameEnd = operandEnd(tokens, start, end);
        if (nameEnd < 0) {
            return Optional.empty();
        }
        StringBuilder name = new StringBuilder();
        for (int i = start; i < nameEnd; i++) {
            name.append(tokens.get(i).text());
        }
        int i = nameEnd;
        if (i < end && word(tokens.get(i), "AS")) {
            i++;
        }
        if (i == end) {
            return Optional.of(name.toString());
        }
        return i + 1 == end && identifier(tokens.get(i)) ? Optional.of(tokens.get(i).text()) : Optional.empty();
    }

    /** L'unica tabella del {@code FROM} della query che contiene il token {@code at}. */
    private static Optional<String> enclosingTable(List<Token> tokens, int at) {
        int depth = 0;
        int from = -1;
        for (int i = at - 1; i >= 0 && from < 0; i--) {
            Token t = tokens.get(i);
            if (is(t, ")")) {
                depth++;
            } else if (is(t, "(")) {
                if (depth == 0) {
                    return Optional.empty();
                }
                depth--;
            } else if (depth == 0 && word(t, "FROM")) {
                from = i;
            }
        }
        if (from < 0) {
            return Optional.empty();
        }
        int end = from + 1;
        depth = 0;
        for (; end < at; end++) {
            Token t = tokens.get(end);
            if (is(t, "(")) {
                depth++;
            } else if (is(t, ")")) {
                depth--;
            } else if (depth == 0 && (word(t, "WHERE") || is(t, ",") || (t.type() == TokenType.KEYWORD
                    && JOIN_WORDS.contains(t.text().toUpperCase(Locale.ROOT))))) {
                break;
            }
        }
        return end < at && word(tokens.get(end), "WHERE") ? singleTable(tokens, from + 1, end) : Optional.empty();
    }

    private static boolean startsCondition(Token before) {
        return is(before, "(") || (before.type() == TokenType.KEYWORD
                && BEFORE_CONDITION.contains(before.text().toUpperCase(Locale.ROOT)));
    }

    /** L'indice della parentesi che chiude quella al token {@code open}, o -1. */
    private static int closing(List<Token> tokens, int open) {
        int depth = 0;
        for (int i = open; i < tokens.size(); i++) {
            if (is(tokens.get(i), "(")) {
                depth++;
            } else if (is(tokens.get(i), ")") && --depth == 0) {
                return i;
            }
        }
        return -1;
    }

    private static String text(String sql, List<Token> tokens, int from, int to) {
        return sql.substring(tokens.get(from).start(), tokens.get(to - 1).end());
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
