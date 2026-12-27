package deer.client.app.widgets;

import java.util.ArrayList;
import java.util.List;

/**
 * Il testo che sta nell'area quando le righe lunghe vanno a capo solo per la
 * visualizzazione. Ricorda dove sono gli a capo aggiunti e li segue
 * mentre si scrive: {@link #plain()} è il testo senza di loro.
 */
final class FoldedText {
    private String text;
    /** Dove sono in {@link #text} gli a capo aggiunti, in ordine. */
    private List<Integer> folds;

    private FoldedText(String text, List<Integer> folds) {
        this.text = text;
        this.folds = folds;
    }

    /** Il testo con le righe oltre {@code lineChars} caratteri spezzate, e senza i caratteri che l'area toglie. */
    static FoldedText of(String original, int lineChars) {
        String s = kept(original);
        StringBuilder out = new StringBuilder(s.length());
        List<Integer> folds = new ArrayList<>();
        int line = 0;
        while (line < s.length()) {
            int newline = s.indexOf('\n', line);
            int stop = newline < 0 ? s.length() : newline;
            int from = line;
            while (stop - from > lineChars) {
                int to = TextPages.cut(s, from, from + lineChars);
                out.append(s, from, to);
                folds.add(out.length());
                out.append('\n');
                from = to;
            }
            line = newline < 0 ? s.length() : newline + 1;
            out.append(s, from, line);
        }
        return new FoldedText(out.toString(), folds);
    }

    /** Il testo come lo tiene l'area, che toglie i caratteri di controllo: così le posizioni coincidono. */
    private static String kept(String s) {
        if (s.chars().noneMatch(FoldedText::dropped)) {
            return s;
        }
        StringBuilder out = new StringBuilder(s.length());
        s.chars().filter(c -> !dropped(c)).forEach(c -> out.append((char) c));
        return out.toString();
    }

    private static boolean dropped(int c) {
        return c < 0x20 && c != '\n' && c != '\t' || c == 0x7F;
    }

    /** Il testo da mettere nell'area. */
    String text() {
        return text;
    }

    /** Vero se ci sono a capo che nel valore non esistono. */
    boolean folded() {
        return !folds.isEmpty();
    }

    /** L'area ha adesso {@code now}: gli a capo aggiunti si spostano con il testo, o spariscono con lui. */
    void edited(String now) {
        int shorter = Math.min(text.length(), now.length());
        int start = 0;
        while (start < shorter && text.charAt(start) == now.charAt(start)) {
            start++;
        }
        int same = 0;
        while (same < shorter - start
                && text.charAt(text.length() - 1 - same) == now.charAt(now.length() - 1 - same)) {
            same++;
        }
        int end = text.length() - same;
        int moved = now.length() - text.length();
        List<Integer> kept = new ArrayList<>();
        for (int fold : folds) {
            if (fold < start) {
                kept.add(fold);
            } else if (fold >= end) {
                kept.add(fold + moved);
            }
        }
        folds = kept;
        text = now;
    }

    /** Il testo dell'area senza gli a capo aggiunti. */
    String plain() {
        return plain(0, text.length());
    }

    /** La parte fra {@code from} e {@code to} del testo dell'area, senza gli a capo aggiunti. */
    String plain(int from, int to) {
        StringBuilder out = new StringBuilder(to - from);
        int at = from;
        for (int fold : folds) {
            if (fold >= at && fold < to) {
                out.append(text, at, fold);
                at = fold + 1;
            }
        }
        return out.append(text, at, to).toString();
    }
}
