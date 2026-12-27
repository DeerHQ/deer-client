package deer.client.app.ai;

/**
 * Il testo delle anteprime «Che cosa parte», con le righe molto lunghe spezzate
 * solo a video. Con un testo non latino e una parola lunghissima l'impaginazione
 * di JavaFX cresce col quadrato della riga e ferma la finestra per secondi a ogni
 * tasto. Quello che parte non cambia.
 */
final class PreviewLines {
    static final int MAX_LINE = 500;

    private PreviewLines() {}

    /** Nessuna riga oltre {@link #MAX_LINE} caratteri: si va a capo a uno spazio, se c'è. */
    static String wrapped(String text) {
        StringBuilder out = new StringBuilder(text.length() + text.length() / MAX_LINE);
        int start = 0;
        while (start < text.length()) {
            int newline = text.indexOf('\n', start);
            int end = newline < 0 ? text.length() : newline;
            while (end - start > MAX_LINE) {
                int cut = text.lastIndexOf(' ', start + MAX_LINE - 1) + 1;
                if (cut <= start + MAX_LINE / 2) {
                    cut = start + MAX_LINE;
                    // Una coppia di surrogati resta intera.
                    if (Character.isHighSurrogate(text.charAt(cut - 1))) {
                        cut--;
                    }
                }
                out.append(text, start, cut).append('\n');
                start = cut;
            }
            out.append(text, start, end);
            if (newline >= 0) {
                out.append('\n');
            }
            start = end + 1;
        }
        return out.toString();
    }
}
