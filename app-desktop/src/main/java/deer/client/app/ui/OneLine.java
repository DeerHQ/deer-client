package deer.client.app.ui;

/**
 * Un testo lungo, di solito un'istruzione SQL, ridotto a una riga da mostrare
 * in una cella, un titolo o un registro.
 *
 * <p>JavaFX misura tutto il testo di una cella anche se se ne vedono poche
 * lettere: un'istruzione da un milione di caratteri, come quelle dei dump,
 * ferma la finestra per centinaia di millisecondi a ogni cella. Qui si
 * legge solo l'inizio, quanto basta per la riga.
 */
public final class OneLine {
    /** Quanto basta per una cella, anche allargata a tutto lo schermo. */
    public static final int CELL = 500;

    private OneLine() {}

    /**
     * Il testo senza spazi ai bordi e con ogni gruppo di spazi e a capo
     * ridotto a uno spazio; se è più lungo di {@code max} caratteri finisce
     * con «…», compreso nel conto.
     *
     * @param text il testo; {@code null} vale vuoto
     * @param max i caratteri al massimo, almeno 2
     */
    public static String of(String text, int max) {
        return of(text, max, true);
    }

    /** L'anteprima di un'istruzione su una riga, con spazi e tabulazioni che possono far parte di un valore. */
    public static String sql(String text, int max) {
        return of(text, max, false);
    }

    private static String of(String text, int max, boolean collapseSpaces) {
        if (text == null) {
            return "";
        }
        int i = 0;
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) {
            i++;
        }
        StringBuilder out = new StringBuilder(Math.min(max, text.length() - i) + 2);
        boolean gap = false;
        for (; i < text.length() && out.length() <= max; i++) {
            char c = text.charAt(i);
            if (c >= '\n' && c <= '\r' || collapseSpaces && (c == ' ' || c == '\t')) {
                gap = true;
                continue;
            }
            if (gap) {
                out.append(' ');
                gap = false;
            }
            out.append(c);
        }
        if (out.length() <= max) {
            return out.toString().stripTrailing();
        }
        // Un carattere fatto di due non si taglia a metà.
        out.setLength(Character.isHighSurrogate(out.charAt(max - 2)) ? max - 2 : max - 1);
        return out.append('…').toString();
    }
}
