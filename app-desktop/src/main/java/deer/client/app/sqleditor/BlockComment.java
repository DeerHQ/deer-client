package deer.client.app.sqleditor;

/**
 * Mette o toglie un commento a blocco {@code /* ... *}{@code /} attorno alla
 * selezione, o alla riga del cursore se non c'è selezione.
 */
public final class BlockComment {
    private static final String OPEN = "/*";
    private static final String CLOSE = "*/";

    /**
     * Una modifica da applicare al testo.
     *
     * @param start inizio del tratto da sostituire
     * @param end fine del tratto da sostituire
     * @param replacement il testo nuovo
     * @param selectionStart inizio della selezione dopo la modifica
     * @param selectionEnd fine della selezione dopo la modifica
     */
    public record Edit(int start, int end, String replacement, int selectionStart, int selectionEnd) {}

    private BlockComment() {}

    /**
     * La modifica che commenta o scommenta.
     *
     * @param text il testo
     * @param selectionStart inizio della selezione
     * @param selectionEnd fine della selezione, uguale all'inizio se non c'è selezione
     * @return la modifica
     */
    public static Edit toggle(String text, int selectionStart, int selectionEnd) {
        int start = Math.min(selectionStart, selectionEnd);
        int end = Math.max(selectionStart, selectionEnd);
        if (start == end) {
            // La riga del cursore, senza gli spazi ai bordi.
            int lineStart = text.lastIndexOf('\n', Math.max(0, start - 1)) + 1;
            if (start == 0) {
                lineStart = 0;
            }
            int lineEnd = text.indexOf('\n', start);
            if (lineEnd < 0) {
                lineEnd = text.length();
            }
            start = lineStart;
            end = lineEnd;
            while (start < end && Character.isWhitespace(text.charAt(start))) {
                start++;
            }
            while (end > start && Character.isWhitespace(text.charAt(end - 1))) {
                end--;
            }
        }
        String inner = text.substring(start, end);
        String stripped = inner.strip();
        if (stripped.length() >= OPEN.length() + CLOSE.length() && stripped.startsWith(OPEN)
                && stripped.endsWith(CLOSE)) {
            int from = start + inner.indexOf(OPEN);
            int to = start + inner.lastIndexOf(CLOSE) + CLOSE.length();
            boolean lineEndFollows = to == text.length() || text.charAt(to) == '\n';
            String body = unwrap(text.substring(from + OPEN.length(), to - CLOSE.length()), lineEndFollows);
            // Gli spazi e l'a capo selezionati dopo la chiusura restano selezionati.
            return new Edit(from, to, body, from, from + body.length() + Math.max(0, end - to));
        }
        if (start >= OPEN.length() && end + CLOSE.length() <= text.length()
                && text.startsWith(OPEN, start - OPEN.length()) && text.startsWith(CLOSE, end)) {
            // Selezionato solo l'interno di un commento: si tolgono i delimitatori attorno.
            return new Edit(start - OPEN.length(), end + CLOSE.length(), inner, start - OPEN.length(),
                    start - OPEN.length() + inner.length());
        }
        String wrapped = OPEN + " " + inner + " " + CLOSE;
        if (inner.indexOf('\n') >= 0) {
            // L'a capo finale della selezione resta dopo la chiusura: il testo che segue
            // non si attacca al delimitatore, e scommentare rende il testo di prima.
            // Se la selezione finisce a metà riga la chiusura resta lì, senza un a capo in più.
            boolean newline = inner.endsWith("\n");
            boolean lineEndFollows = newline || end == text.length() || text.charAt(end) == '\n';
            wrapped = OPEN + "\n" + (newline ? inner.substring(0, inner.length() - 1) : inner)
                    + (lineEndFollows ? "\n" : " ") + CLOSE + (newline ? "\n" : "");
        }
        return new Edit(start, end, wrapped, start, start + wrapped.length());
    }

    /**
     * Toglie lo spazio o il ritorno a capo che {@link #toggle} mette dopo l'apertura e prima della
     * chiusura. Se dopo la chiusura c'è del testo sulla stessa riga, l'a capo prima resta: toglierlo
     * porterebbe quel testo in coda alla riga, anche dentro un commento {@code --}.
     */
    private static String unwrap(String body, boolean lineEndFollows) {
        String b = body;
        if (b.startsWith(" ") || b.startsWith("\n")) {
            b = b.substring(1);
        }
        if (b.endsWith(" ") || b.endsWith("\n") && lineEndFollows) {
            b = b.substring(0, b.length() - 1);
        }
        return b;
    }
}
