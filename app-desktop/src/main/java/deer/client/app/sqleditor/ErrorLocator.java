package deer.client.app.sqleditor;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cerca nel messaggio d'errore di un driver il punto dell'istruzione che il
 * database indica: la posizione ({@code Position: 15} di PostgreSQL), la riga
 * e la colonna ({@code line 1:15}, {@code at line 2, column 7}), il segno
 * {@code [*]} di H2, la freccia {@code ^} sotto una riga {@code LINE n:}, o la
 * parola indicata con {@code near "..."} di SQLite e SQL Server.
 */
public final class ErrorLocator {
    private static final Pattern POSITION = Pattern.compile("(?i)\\b(?:position|posizione|posición)\\s*:\\s*(\\d+)");
    private static final Pattern LINE_COLON = Pattern.compile("(?i)\\bline\\s+(\\d+)\\s*:\\s*(\\d+)");
    private static final Pattern LINE_COLUMN = Pattern.compile(
            "(?i)\\b(?:at\\s+)?line\\s+(\\d+)\\s*,?\\s*(?:column|col\\.?|position)\\s+(\\d+)");
    private static final Pattern CARET = Pattern.compile("(?m)^LINE\\s+(\\d+):\\s?(.*)\\R(\\s*)\\^");
    private static final Pattern NEAR = Pattern.compile("(?i)\\bnear\\s+[\"'`]([^\"'`]{1,200})[\"'`]");
    private static final Pattern H2_STATEMENT = Pattern.compile("(?s)SQL statement \"([^\"]*?)\\[\\*\\]");

    /**
     * Il tratto dell'istruzione da evidenziare.
     *
     * @param offset posizione nel testo dell'istruzione, da 0
     * @param length lunghezza, almeno 1
     */
    public record Location(int offset, int length) {}

    private ErrorLocator() {}

    /**
     * Il punto dell'errore nell'istruzione, se il messaggio lo dice.
     *
     * @param message il messaggio del driver
     * @param statement il testo dell'istruzione eseguita
     * @return il tratto, vuoto se il messaggio non indica un punto o se cade fuori dall'istruzione
     */
    public static Optional<Location> locate(String message, String statement) {
        if (message == null || statement == null || statement.isEmpty()) {
            return Optional.empty();
        }
        Integer offset = null;
        Matcher m = H2_STATEMENT.matcher(message);
        if (m.find()) {
            String before = m.group(1);
            int at = statement.indexOf(before);
            offset = at >= 0 ? at + before.length() : before.length();
        }
        if (offset == null) {
            m = CARET.matcher(message);
            if (m.find()) {
                // La riga dopo «LINE n: » con la freccia sotto il carattere sbagliato.
                int prefix = m.start(2) - m.start();
                offset = fromLineColumn(statement, Integer.parseInt(m.group(1)), m.group(3).length() - prefix + 1);
            }
        }
        if (offset == null) {
            m = POSITION.matcher(message);
            if (m.find()) {
                offset = Integer.parseInt(m.group(1)) - 1;
            }
        }
        if (offset == null) {
            m = LINE_COLUMN.matcher(message);
            if (m.find()) {
                offset = fromLineColumn(statement, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
            }
        }
        if (offset == null) {
            m = LINE_COLON.matcher(message);
            if (m.find()) {
                offset = fromLineColumn(statement, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) + 1);
            }
        }
        if (offset == null) {
            m = NEAR.matcher(message);
            if (m.find()) {
                int at = indexOfWord(statement, m.group(1));
                if (at >= 0) {
                    return Optional.of(new Location(at, m.group(1).length()));
                }
            }
        }
        if (offset == null || offset < 0 || offset >= statement.length()) {
            return Optional.empty();
        }
        return Optional.of(new Location(offset, wordLength(statement, offset)));
    }

    /** La posizione della riga (da 1) e della colonna (da 1), o null se la riga non c'è. */
    private static Integer fromLineColumn(String text, int line, int column) {
        int start = 0;
        for (int i = 1; i < line; i++) {
            int nl = text.indexOf('\n', start);
            if (nl < 0) {
                return null;
            }
            start = nl + 1;
        }
        return start + Math.max(0, column - 1);
    }

    /** La prima occorrenza di {@code word} che non sta dentro un'altra parola; senza distinguere le maiuscole. */
    private static int indexOfWord(String text, String word) {
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        String w = word.toLowerCase(java.util.Locale.ROOT);
        int from = 0;
        int fallback = -1;
        while (true) {
            int at = lower.indexOf(w, from);
            if (at < 0) {
                return fallback;
            }
            if (fallback < 0) {
                fallback = at;
            }
            boolean startOk = at == 0 || !isWord(text.charAt(at - 1));
            boolean endOk = at + w.length() >= text.length() || !isWord(text.charAt(at + w.length()));
            if (startOk && endOk) {
                return at;
            }
            from = at + 1;
        }
    }

    private static int wordLength(String text, int offset) {
        int end = offset;
        while (end < text.length() && isWord(text.charAt(end))) {
            end++;
        }
        return Math.max(1, end - offset);
    }

    private static boolean isWord(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }
}
