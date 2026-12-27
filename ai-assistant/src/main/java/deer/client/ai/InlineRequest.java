package deer.client.ai;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Una richiesta scritta nell'editor SQL come commento: {@code -- @ai <richiesta>}.
 * Si cerca sulla riga del cursore o, se lì non c'è, sulle righe sopra fino
 * alla prima riga vuota. La query generata va sotto quella riga, come
 * proposta da accettare o rifiutare.
 *
 * @param request il testo della richiesta
 * @param lineStart la posizione dove comincia la riga del commento
 * @param insertAt la posizione dove va la proposta: subito dopo la fine della riga del commento
 */
public record InlineRequest(String request, int lineStart, int insertAt) {
    private static final Pattern LINE = Pattern.compile("^\\s*--\\s*@ai\\b[:\\s]*(.*)$");

    /**
     * Cerca la richiesta intorno al cursore.
     *
     * @param text il testo dell'editor
     * @param caret la posizione del cursore
     */
    public static Optional<InlineRequest> find(String text, int caret) {
        if (text == null || text.isEmpty()) {
            return Optional.empty();
        }
        int pos = Math.max(0, Math.min(caret, text.length()));
        int start = text.lastIndexOf('\n', pos - 1) + 1;
        while (true) {
            int end = text.indexOf('\n', start);
            String line = end < 0 ? text.substring(start) : text.substring(start, end);
            Matcher m = LINE.matcher(line);
            if (m.matches()) {
                String request = m.group(1).strip();
                if (request.isEmpty()) {
                    return Optional.empty();
                }
                return Optional.of(new InlineRequest(request, start, end < 0 ? text.length() : end + 1));
            }
            if (line.isBlank() || start == 0) {
                return Optional.empty();
            }
            start = text.lastIndexOf('\n', start - 2) + 1;
        }
    }

    /** Il testo da inserire: la proposta su righe sue, dopo la riga del commento. */
    public String insertion(String sql, boolean commentLineEndsText) {
        String body = sql == null ? "" : sql.strip();
        return (commentLineEndsText ? "\n" : "") + body + "\n";
    }
}
