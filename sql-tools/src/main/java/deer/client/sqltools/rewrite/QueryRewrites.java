package deer.client.sqltools.rewrite;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.Comparator;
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
        for (int i = 1; i + 1 < tokens.size(); i++) {
            if (word(tokens.get(i), "IN") && is(tokens.get(i + 1), "(") && !word(tokens.get(i - 1), "NOT")) {
                in(sql, tokens, i, out);
            } else if (word(tokens.get(i), "EXISTS") && is(tokens.get(i + 1), "(")) {
                exists(sql, tokens, i).ifPresent(out::add);
            }
        }
        orToUnionAll(sql, tokens).ifPresent(out::add);
        ScalarSubqueryRewrite.propose(sql, tokens).ifPresent(out::add);
        out.sort(Comparator.comparingInt(Rewrite::start));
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

    /**
     * Vero se il predicato tra {@code first} e {@code last} è un pezzo intero, unito con {@code AND}, del
     * {@code WHERE} della query più esterna. Solo lì «falso» e «sconosciuto» si equivalgono.
     */
    private static boolean conjunct(List<Token> tokens, int first, int last) {
        if (first == 0 || !(word(tokens.get(first - 1), "WHERE") || word(tokens.get(first - 1), "AND"))) {
            return false;
        }
        int depth = 0;
        for (int i = 0; i < first; i++) {
            depth += is(tokens.get(i), "(") ? 1 : is(tokens.get(i), ")") ? -1 : 0;
        }
        if (depth != 0) {
            return false;
        }
        if (last + 1 >= tokens.size()) {
            return true;
        }
        Token after = tokens.get(last + 1);
        return is(after, ";") || word(after, "AND") || word(after, "OR")
                || NOT_PLAIN.stream().anyMatch(w -> word(after, w));
    }

    /** {@code x IN (SELECT y …)} diventa {@code EXISTS}, e dove la query è semplice anche un {@code JOIN}. */
    private static void in(String sql, List<Token> tokens, int in, List<Rewrite> out) {
        int left = operandStart(tokens, in - 1);
        int close = closing(tokens, in + 1);
        if (left < 0 || close < 0 || !conjunct(tokens, left, close)) {
            return;
        }
        Optional<Subquery> sub = subquery(tokens, in + 1, close);
        if (sub.isEmpty()) {
            return;
        }
        Subquery q = sub.get();
        Optional<String> innerTable = singleTable(tokens, q.from() + 1, q.fromEnd());
        String column = text(sql, tokens, q.column(), q.columnEnd());
        String inner = column;
        if (q.columnEnd() - q.column() == 1) {
            if (innerTable.isEmpty()) {
                return;
            }
            inner = innerTable.get() + "." + column;
        }
        String outer = text(sql, tokens, left, in);
        if (in - left == 1) {
            Optional<String> outerTable = enclosingTable(tokens, left);
            if (outerTable.isEmpty() || innerTable.map(outerTable.get()::equalsIgnoreCase).orElse(false)) {
                return;
            }
            outer = outerTable.get() + "." + outer;
        } else if (innerTable.isPresent() && innerTable.get().equalsIgnoreCase(text(sql, tokens, left, in - 2))) {
            return;
        }
        String fromText = text(sql, tokens, q.from() + 1, q.fromEnd());
        String condition = q.where() < 0 ? "" : text(sql, tokens, q.where() + 1, close);
        out.add(new Rewrite(Rewrite.Kind.IN_TO_EXISTS, tokens.get(left).start(), tokens.get(close).end(),
                "EXISTS (SELECT 1 FROM " + fromText + " WHERE "
                        + (condition.isEmpty() ? "" : "(" + condition + ") AND ") + inner + " = " + outer + ")"));
        // Il JOIN su valori distinti non moltiplica le righe; «*» prenderebbe però anche la colonna aggiunta.
        int from = topLevel(tokens, "FROM");
        int where = topLevel(tokens, "WHERE");
        if (!word(tokens.getFirst(), "SELECT") || from < 0 || where < from
                || tokens.subList(1, from).stream().anyMatch(t -> is(t, "*"))
                || singleTable(tokens, from + 1, where).isEmpty() || topLevel(tokens, "OR") >= 0
                || tokens.stream().anyMatch(t -> word(t, "BETWEEN")) || correlated(tokens, q, close, innerTable)) {
            return;
        }
        // Via la condizione col suo AND: quello prima, o quello dopo se era la prima.
        int cutFrom;
        int cutTo;
        if (word(tokens.get(left - 1), "AND")) {
            cutFrom = tokens.get(left - 2).end();
            cutTo = tokens.get(close).end();
        } else if (close + 1 < tokens.size() && word(tokens.get(close + 1), "AND")) {
            cutFrom = tokens.get(left).start();
            cutTo = tokens.get(close + 2).start();
        } else {
            cutFrom = tokens.get(where - 1).end();
            cutTo = tokens.get(close).end();
        }
        int end = tokens.getLast().end();
        String rest = sql.substring(tokens.get(where).start(), Math.max(tokens.get(where).start(), cutFrom))
                + sql.substring(cutTo, end);
        String join = " JOIN (SELECT DISTINCT " + column + " AS dc_key FROM " + fromText
                + (condition.isEmpty() ? "" : " WHERE " + condition) + ") dc_in ON dc_in.dc_key = " + outer;
        out.add(new Rewrite(Rewrite.Kind.IN_TO_JOIN, tokens.getFirst().start(), end,
                sql.substring(tokens.getFirst().start(), tokens.get(where - 1).end()) + join
                        + (rest.isBlank() ? "" : " " + rest.strip())));
    }

    /** Vero se la sottoquery nomina un'altra tabella: da sola, dentro un {@code JOIN}, non starebbe in piedi. */
    private static boolean correlated(List<Token> tokens, Subquery q, int close, Optional<String> inner) {
        for (int i = q.column() + 1; i < close; i++) {
            if (is(tokens.get(i), ".") && (i < q.from() || q.where() >= 0 && i > q.where())
                    && !inner.map(tokens.get(i - 1).text()::equalsIgnoreCase).orElse(false)) {
                return true;
            }
        }
        return false;
    }

    /** {@code EXISTS} legato da una sola uguaglianza diventa {@code IN}. */
    private static Optional<Rewrite> exists(String sql, List<Token> tokens, int exists) {
        int open = exists + 1;
        int close = closing(tokens, open);
        if (close < 0 || !conjunct(tokens, exists, close) || !word(tokens.get(open + 1), "SELECT")) {
            return Optional.empty();
        }
        int from = open + 3;
        // Solo «1», «*» o una colonna: con un aggregato EXISTS è sempre vero.
        while (from < close && (is(tokens.get(from - 1), ".") || is(tokens.get(from), "."))) {
            from++;
        }
        if (from >= close || !word(tokens.get(from), "FROM")) {
            return Optional.empty();
        }
        int where = -1;
        for (int i = from + 1; i < close; i++) {
            Token t = tokens.get(i);
            if (is(t, "(") || NOT_PLAIN.stream().anyMatch(w -> word(t, w)) || word(t, "OR")
                    || word(t, "BETWEEN")) {
                return Optional.empty();
            }
            if (where < 0 && word(t, "WHERE")) {
                where = i;
            }
        }
        if (where < 0) {
            return Optional.empty();
        }
        Optional<String> inner = singleTable(tokens, from + 1, where);
        if (inner.isEmpty()) {
            return Optional.empty();
        }
        String link = null;
        String outer = null;
        List<String> others = new ArrayList<>();
        int start = where + 1;
        for (int i = start; i <= close; i++) {
            if (i < close && !word(tokens.get(i), "AND")) {
                continue;
            }
            int leftEnd = operandEnd(tokens, start, i);
            if (link == null && leftEnd > 0 && leftEnd < i && is(tokens.get(leftEnd), "=")
                    && operandEnd(tokens, leftEnd + 1, i) == i
                    && qualifier(sql, tokens, start, leftEnd) != null
                    && qualifier(sql, tokens, leftEnd + 1, i) != null
                    && inner.get().equalsIgnoreCase(qualifier(sql, tokens, start, leftEnd))
                            != inner.get().equalsIgnoreCase(qualifier(sql, tokens, leftEnd + 1, i))) {
                boolean first = inner.get().equalsIgnoreCase(qualifier(sql, tokens, start, leftEnd));
                String a = text(sql, tokens, start, leftEnd);
                String b = text(sql, tokens, leftEnd + 1, i);
                link = first ? a : b;
                outer = first ? b : a;
            } else if (start < i && onlyInner(tokens, start, i, inner.get())) {
                others.add(text(sql, tokens, start, i));
            } else {
                return Optional.empty();
            }
            start = i + 1;
        }
        if (link == null) {
            return Optional.empty();
        }
        return Optional.of(new Rewrite(Rewrite.Kind.EXISTS_TO_IN, tokens.get(exists).start(), tokens.get(close).end(),
                outer + " IN (SELECT " + link + " FROM " + text(sql, tokens, from + 1, where)
                        + (others.isEmpty() ? "" : " WHERE " + String.join(" AND ", others)) + ")"));
    }

    /** La tabella davanti a una colonna, o {@code null} se è scritta senza. */
    private static String qualifier(String sql, List<Token> tokens, int from, int to) {
        return to - from < 3 ? null : text(sql, tokens, from, to - 2);
    }

    /** Vero se ogni colonna del pezzo ha davanti il nome della tabella interna. */
    private static boolean onlyInner(List<Token> tokens, int from, int to, String inner) {
        for (int i = from; i < to; i++) {
            if (!identifier(tokens.get(i))) {
                continue;
            }
            if (!(i + 2 < to && tokens.get(i).text().equalsIgnoreCase(inner) && is(tokens.get(i + 1), "."))) {
                return false;
            }
            i += 2;
        }
        return true;
    }

    /**
     * {@code … WHERE a OR b} diventa l'unione dei due rami; ogni ramo scarta le righe già prese dai precedenti,
     * anche quando la condizione è sconosciuta, così i doppioni restano quanti erano.
     */
    private static Optional<Rewrite> orToUnionAll(String sql, List<Token> tokens) {
        if (tokens.isEmpty() || !word(tokens.getFirst(), "SELECT")) {
            return Optional.empty();
        }
        int last = tokens.size();
        while (is(tokens.get(last - 1), ";")) {
            last--;
        }
        int from = topLevel(tokens, "FROM");
        int where = topLevel(tokens, "WHERE");
        if (from < 0 || where < from) {
            return Optional.empty();
        }
        // Parentesi nella lista o nelle condizioni possono nascondere aggregati, funzioni o sottoquery.
        for (int i = 1; i < last; i++) {
            Token t = tokens.get(i);
            if ((is(t, "(") && (i < from || i > where && identifier(tokens.get(i - 1))))
                    || word(t, "SELECT") || word(t, "DISTINCT") || word(t, "TOP") || is(t, ";")
                    || NOT_PLAIN.stream().anyMatch(w -> word(t, w))) {
                return Optional.empty();
            }
        }
        List<String> branches = new ArrayList<>();
        int depth = 0;
        int start = where + 1;
        for (int i = start; i <= last; i++) {
            if (i < last) {
                depth += is(tokens.get(i), "(") ? 1 : is(tokens.get(i), ")") ? -1 : 0;
                if (depth != 0 || !word(tokens.get(i), "OR")) {
                    continue;
                }
            }
            if (start >= i) {
                return Optional.empty();
            }
            branches.add(text(sql, tokens, start, i));
            start = i + 1;
        }
        if (branches.size() < 2) {
            return Optional.empty();
        }
        String head = sql.substring(tokens.getFirst().start(), tokens.get(where).end());
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < branches.size(); i++) {
            out.append(i == 0 ? "" : "\nUNION ALL\n").append(head).append(' ');
            out.append(i == 0 ? branches.get(i) : "(" + branches.get(i) + ")");
            for (int j = 0; j < i; j++) {
                out.append(" AND CASE WHEN ").append(branches.get(j)).append(" THEN 1 ELSE 0 END = 0");
            }
        }
        return Optional.of(new Rewrite(Rewrite.Kind.OR_TO_UNION_ALL, tokens.getFirst().start(),
                tokens.get(last - 1).end(), out.toString()));
    }

    /** La prima volta che la parola compare fuori da ogni parentesi, o -1. */
    private static int topLevel(List<Token> tokens, String keyword) {
        int depth = 0;
        for (int i = 0; i < tokens.size(); i++) {
            depth += is(tokens.get(i), "(") ? 1 : is(tokens.get(i), ")") ? -1 : 0;
            if (depth == 0 && word(tokens.get(i), keyword)) {
                return i;
            }
        }
        return -1;
    }

    /** I pezzi di una sottoquery semplice di una sola colonna. */
    private record Subquery(int column, int columnEnd, int from, int fromEnd, int where) {}

    private static Optional<Subquery> subquery(List<Token> tokens, int open, int close) {
        if (!word(tokens.get(open + 1), "SELECT")) {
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
        int where = -1;
        int depth = 0;
        for (int i = columnEnd + 1; i < close; i++) {
            Token t = tokens.get(i);
            depth += is(t, "(") ? 1 : is(t, ")") ? -1 : 0;
            if (depth == 0 && t.type() == TokenType.KEYWORD) {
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
        return fromEnd == columnEnd + 1 || where >= 0 && where + 1 >= close ? Optional.empty()
                : Optional.of(new Subquery(column, columnEnd, columnEnd, fromEnd, where));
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
