package deer.client.ai;

import java.util.ArrayList;
import java.util.List;

/**
 * Il confronto riga per riga fra due testi, per mostrare una proposta
 * dell'assistente come differenza: righe uguali, tolte e aggiunte, con la
 * sottosequenza comune più lunga.
 */
public final class LineDiff {
    /** Oltre questo numero di righe per parte si confrontano i testi interi, senza allineare. */
    static final int MAX_LINES = 2_000;

    private LineDiff() {}

    /** Che cosa è successo a una riga. */
    public enum Op {
        SAME(' '),
        REMOVED('-'),
        ADDED('+');

        private final char sign;

        Op(char sign) {
            this.sign = sign;
        }

        /** Il segno all'inizio della riga. */
        public char sign() {
            return sign;
        }
    }

    /**
     * Una riga del confronto.
     *
     * @param op uguale, tolta o aggiunta
     * @param text il testo
     */
    public record Line(Op op, String text) {
        @Override
        public String toString() {
            return op.sign() + " " + text;
        }
    }

    /** Il confronto di {@code before} con {@code after}. */
    public static List<Line> diff(String before, String after) {
        String[] a = split(before);
        String[] b = split(after);
        List<Line> out = new ArrayList<>();
        if (a.length > MAX_LINES || b.length > MAX_LINES) {
            for (String l : a) {
                out.add(new Line(Op.REMOVED, l));
            }
            for (String l : b) {
                out.add(new Line(Op.ADDED, l));
            }
            return out;
        }
        int[][] lcs = new int[a.length + 1][b.length + 1];
        for (int i = a.length - 1; i >= 0; i--) {
            for (int j = b.length - 1; j >= 0; j--) {
                lcs[i][j] = a[i].equals(b[j]) ? lcs[i + 1][j + 1] + 1 : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
            }
        }
        int i = 0;
        int j = 0;
        while (i < a.length && j < b.length) {
            if (a[i].equals(b[j])) {
                out.add(new Line(Op.SAME, a[i]));
                i++;
                j++;
            } else if (lcs[i + 1][j] >= lcs[i][j + 1]) {
                out.add(new Line(Op.REMOVED, a[i++]));
            } else {
                out.add(new Line(Op.ADDED, b[j++]));
            }
        }
        while (i < a.length) {
            out.add(new Line(Op.REMOVED, a[i++]));
        }
        while (j < b.length) {
            out.add(new Line(Op.ADDED, b[j++]));
        }
        return out;
    }

    /** Vero se i due testi hanno le stesse righe. */
    public static boolean same(String before, String after) {
        return diff(before, after).stream().allMatch(l -> l.op() == Op.SAME);
    }

    private static String[] split(String text) {
        if (text == null || text.isEmpty()) {
            return new String[0];
        }
        return text.stripTrailing().split("\\R", -1);
    }
}
