package deer.client.app.widgets;

import java.util.ArrayList;
import java.util.List;

/**
 * Un testo lungo diviso in parti da mostrare una per volta nell'area di testo,
 * che impagina tutto ciò che riceve sul thread della finestra. Le parti,
 * una dopo l'altra, sono il testo intero: non si perde e non si aggiunge niente.
 *
 * <p>Dove ci sono scritture che JavaFX compone a fatica (emoji, segni
 * combinanti, scritture da destra a sinistra o indiane) le parti sono più
 * piccole e le righe lunghe, solo per la visualizzazione, si spezzano
 * ({@link FoldedText}).
 */
final class TextPages {
    static final int PART_CHARS = 300_000;
    static final int PART_LINES = 5_000;
    static final int COMPLEX_PART_CHARS = 10_000;
    static final int COMPLEX_LINE_CHARS = 250;

    private final String text;
    /** Dove comincia ogni parte; l'ultimo elemento è la lunghezza del testo. */
    private final int[] starts;

    private TextPages(String text, int[] starts) {
        this.text = text;
        this.starts = starts;
    }

    static TextPages of(String text) {
        List<Integer> starts = new ArrayList<>();
        int start = 0;
        do {
            starts.add(start);
            start = end(text, start);
        } while (start < text.length());
        starts.add(text.length());
        return new TextPages(text, starts.stream().mapToInt(Integer::intValue).toArray());
    }

    /** La fine della parte che comincia in {@code start}: di preferenza dopo un a capo. */
    private static int end(String text, int start) {
        int limit = Math.min(text.length(), start + PART_CHARS);
        int afterLine = start;
        int lines = 0;
        boolean complex = false;
        for (int i = start; i < limit; i++) {
            char c = text.charAt(i);
            if (!complex && complex(c)) {
                if (i - start >= COMPLEX_PART_CHARS) {
                    // Fin qui è testo semplice: la scrittura composta comincia con la parte dopo.
                    limit = i;
                    break;
                }
                complex = true;
                limit = Math.min(limit, start + COMPLEX_PART_CHARS);
            }
            if (c == '\n') {
                afterLine = i + 1;
                if (++lines == PART_LINES) {
                    return afterLine;
                }
            }
        }
        if (limit == text.length()) {
            return limit;
        }
        return afterLine > start ? afterLine : cut(text, start, limit);
    }

    /** Dove spezzare una riga fra {@code start} e {@code limit}: dopo uno spazio, senza dividere un carattere. */
    static int cut(String text, int start, int limit) {
        int from = Math.max(start + 1, limit - 100);
        for (int i = limit; i >= from; i--) {
            if (text.charAt(i - 1) == ' ' && !joined(text, i)) {
                return i;
            }
        }
        for (int i = limit; i > start + 1; i--) {
            if (!joined(text, i)) {
                return i;
            }
        }
        return limit;
    }

    /** Vero se fra {@code i - 1} e {@code i} non si può spezzare. */
    private static boolean joined(String text, int i) {
        char before = text.charAt(i - 1);
        char after = text.charAt(i);
        if (Character.isHighSurrogate(before) || before == '\u200D' || before == '\r' && after == '\n') {
            return true;
        }
        int next = text.codePointAt(i);
        int type = Character.getType(next);
        return next == 0x200D || type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK || next >= 0x1F3FB && next <= 0x1F3FF;
    }

    /** Vero per i caratteri che chiedono la composizione lenta. Accenti precomposti e CJK no. */
    private static boolean complex(char c) {
        return c >= 0x0300 && (c <= 0x036F
                || c >= 0x0590 && c <= 0x109F
                || c >= 0x1100 && c <= 0x11FF
                || c >= 0x1780 && c <= 0x18AF
                || c >= 0x200C && c <= 0x200F
                || c >= 0x202A && c <= 0x202E
                || c >= 0x2066 && c <= 0x206F
                || Character.isSurrogate(c)
                || c >= 0xFB1D && c <= 0xFDFF
                || c >= 0xFE00 && c <= 0xFE2F
                || c >= 0xFE70 && c <= 0xFEFE);
    }

    int count() {
        return starts.length - 1;
    }

    /** La parte {@code i}, com'è nel testo. */
    String part(int i) {
        return text.substring(starts[i], starts[i + 1]);
    }

    /** La parte {@code i} come si mostra: se ha scritture composte, con le righe lunghe spezzate. */
    FoldedText shown(int i) {
        String part = part(i);
        boolean complex = part.chars().anyMatch(c -> complex((char) c));
        return FoldedText.of(part, complex ? COMPLEX_LINE_CHARS : Integer.MAX_VALUE);
    }

    /** Il testo intero con la parte {@code i} sostituita. */
    String with(int i, String part) {
        return text.substring(0, starts[i]) + part + text.substring(starts[i + 1]);
    }
}
