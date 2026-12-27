package deer.client.app.editor;

/**
 * Dove va il cursore quando il testo si formatta. La formattazione
 * cambia spazi, a capo e maiuscole, non gli altri caratteri: il cursore resta
 * accanto allo stesso carattere non bianco.
 */
final class FormattedCaret {
    private FormattedCaret() {}

    /**
     * @param before il testo prima
     * @param caret il cursore nel testo di prima
     * @param after il testo formattato
     * @return il cursore nel testo formattato. Funzione pura
     */
    static int map(String before, int caret, String after) {
        int at = Math.min(caret, before.length());
        int solid = 0;
        int blanks = 0;
        for (int i = 0; i < at; i++) {
            if (Character.isWhitespace(before.charAt(i))) {
                blanks++;
            } else {
                solid++;
                blanks = 0;
            }
        }
        int pos = 0;
        for (int left = solid; pos < after.length() && left > 0; pos++) {
            if (!Character.isWhitespace(after.charAt(pos))) {
                left--;
            }
        }
        // Davanti a una parola il cursore la segue anche se è andata a capo; fra gli spazi non passa oltre.
        boolean beforeWord = at < before.length() && !Character.isWhitespace(before.charAt(at));
        if (beforeWord && blanks == 0 && solid > 0 && pos < after.length()
                && Character.isWhitespace(after.charAt(pos)) && isWord(before.charAt(at - 1))
                && !isWord(before.charAt(at))) {
            // Alla fine di una parola che ora ha uno spazio dopo di sé: resta attaccato alla parola.
            return pos;
        }
        while (pos < after.length() && Character.isWhitespace(after.charAt(pos)) && (beforeWord || blanks > 0)) {
            pos++;
            blanks--;
        }
        return pos;
    }

    private static boolean isWord(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }
}
