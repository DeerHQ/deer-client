package deer.client.sqltools;

import deer.client.sql.ScriptModel;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.SqlStatement;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Se la parola che si sta scrivendo sta dove va il nome di una tabella: dopo
 * {@code FROM}, {@code JOIN}, {@code INSERT INTO} e {@code UPDATE}, dopo una
 * virgola nel {@code FROM}, anche tra virgolette o dopo {@code schema.}. Lì il
 * completamento si apre dalla prima lettera. Non sono posizioni di una tabella
 * l'alias, le stringhe, i commenti e i {@code FROM} e gli {@code UPDATE} che
 * fanno altro ({@code extract(year from …)}, {@code for update}).
 *
 * <p>Basta il lexer: nel dubbio la risposta è no, e resta la soglia di sempre.
 */
public final class TablePosition {
    /** Oltre questi caratteri un'istruzione non si legge: si è sul thread dell'interfaccia. */
    public static final int STATEMENT_LIMIT = 64_000;

    /** Parole che possono stare tra {@code UPDATE} e il nome della tabella. */
    private static final Set<String> UPDATE_MODIFIERS = Set.of("OR", "IGNORE", "REPLACE", "ABORT", "FAIL",
            "ROLLBACK", "LOW_PRIORITY");
    /** Parole prima di un {@code INTO} che scrive in una tabella; {@code SELECT … INTO} no. */
    private static final Set<String> BEFORE_INTO = Set.of("INSERT", "MERGE", "REPLACE", "IGNORE", "ABORT", "FAIL",
            "ROLLBACK", "ALL", "LOW_PRIORITY", "HIGH_PRIORITY", "DELAYED", "OVERWRITE");
    /** Parole prima di un {@code UPDATE} che non è il verbo di un'istruzione. */
    private static final Set<String> NOT_AN_UPDATE = Set.of("FOR", "ON", "DO", "KEY", "BEFORE", "AFTER", "OF", "OR",
            "GRANT", "REVOKE", ",", ".");
    /** Clausole le cui virgole non separano tabelle. */
    private static final Set<String> OTHER_LISTS = Set.of("SELECT", "WHERE", "BY", "HAVING", "SET", "VALUES",
            "LIMIT", "OFFSET", "WINDOW", "RETURNING", "INTO", "UPDATE", "WITH", "UNION", "INTERSECT", "EXCEPT");

    private TablePosition() {}

    /**
     * La domanda su uno script, leggendo la sola istruzione al cursore.
     *
     * @param script le istruzioni del testo, o {@code null} se non sono pronte
     * @param caret la posizione del cursore
     * @return vero se prima del cursore c'è l'inizio di un nome di tabella
     */
    public static boolean matches(ScriptModel script, int caret) {
        return script != null && statementBefore(script, caret)
                .map(before -> matches(before, script.flavor()))
                .orElse(false);
    }

    /** Ciò che si legge: l'istruzione del cursore fino a lì; niente se è più lunga del limite. */
    static Optional<String> statementBefore(ScriptModel script, int caret) {
        Optional<SqlStatement> statement = caret > 0 ? script.covering(caret - 1) : Optional.empty();
        return statement.filter(s -> s.end() - s.start() <= STATEMENT_LIMIT)
                .map(s -> script.text().substring(s.start(), caret));
    }

    /**
     * @param before il testo dall'inizio di un'istruzione, o di più, fino al cursore
     * @param flavor il dialetto
     * @return vero se il testo finisce con l'inizio di un nome di tabella
     */
    public static boolean matches(String before, SqlFlavor flavor) {
        List<String> words = new ArrayList<>();
        SqlLexer.Cursor c = new SqlLexer(flavor).cursor(before, 0);
        TokenType type = null;
        int start = 0;
        while (c.next()) {
            type = c.type();
            start = c.start();
            if (type == TokenType.SEMICOLON || type == TokenType.SLASH_TERMINATOR) {
                words.clear();
            } else if (type != TokenType.WHITESPACE && type != TokenType.COMMENT) {
                words.add(before.substring(c.start(), c.end()).toUpperCase(Locale.ROOT));
            }
        }
        if (type == TokenType.QUOTED_IDENTIFIER) {
            // La virgoletta appena aperta: il nome è quello che la segue, senza spazi.
            if (!before.substring(start + 1).matches("[\\p{L}\\p{N}_$]+")) {
                return false;
            }
        } else if (type != TokenType.IDENTIFIER && type != TokenType.KEYWORD) {
            return false;
        }
        int i = words.size() - 2;
        while (i > 0 && words.get(i).equals(".")) {
            i -= 2;
        }
        if ("ONLY".equals(word(words, i)) || "LATERAL".equals(word(words, i))) {
            i--;
        }
        int verb = i;
        while (UPDATE_MODIFIERS.contains(word(words, verb))) {
            verb--;
        }
        if (word(words, verb).equals("UPDATE")) {
            i = verb;
        }
        String previous = word(words, i - 1);
        return !previous.equals(".") && switch (word(words, i)) {
            case "JOIN", "STRAIGHT_JOIN" -> true;
            case "FROM" -> fromTakesTable(words, i);
            case "," -> inFromList(words, i);
            case "INTO" -> i == 0 || BEFORE_INTO.contains(previous);
            case "UPDATE" -> !NOT_AN_UPDATE.contains(previous)
                    && !(previous.equals("THEN") && words.getFirst().equals("MERGE"));
            default -> false;
        };
    }

    /** La parola in {@code i}, o vuota prima dell'inizio dell'istruzione. */
    private static String word(List<String> words, int i) {
        return i < 0 || i >= words.size() ? "" : words.get(i);
    }

    /** Vero se la virgola in {@code comma} separa le tabelle di un {@code FROM}. */
    private static boolean inFromList(List<String> words, int comma) {
        int depth = 0;
        for (int i = comma - 1; i >= 0; i--) {
            String w = words.get(i);
            if (w.equals(")")) {
                depth++;
            } else if (w.equals("(")) {
                if (depth-- == 0) {
                    return false;
                }
            } else if (depth == 0 && w.equals("FROM")) {
                return fromTakesTable(words, i);
            } else if (depth == 0 && OTHER_LISTS.contains(w)) {
                return false;
            }
        }
        return false;
    }

    /**
     * Vero se dopo il {@code FROM} in {@code from} va una tabella: non in
     * {@code IS DISTINCT FROM}, negli argomenti di una funzione, in
     * {@code REVOKE}, {@code COPY} e {@code FETCH}.
     */
    private static boolean fromTakesTable(List<String> words, int from) {
        String first = words.getFirst();
        if (first.equals("REVOKE") || word(words, from - 1).equals("DISTINCT")
                && (word(words, from - 2).equals("IS") || word(words, from - 2).equals("NOT"))) {
            return false;
        }
        int depth = 0;
        for (int i = from - 1; i >= 0; i--) {
            String w = words.get(i);
            if (w.equals(")")) {
                depth++;
            } else if (w.equals("(")) {
                if (depth-- == 0) {
                    return false;
                }
            } else if (depth == 0 && (w.equals("SELECT") || w.equals("DELETE") || w.equals("UPDATE"))) {
                return true;
            }
        }
        return !first.equals("COPY") && !first.equals("FETCH") && !first.equals("MOVE");
    }
}
