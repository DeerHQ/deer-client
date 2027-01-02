package deer.client.app.print;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * Le scelte di stampa.
 *
 * @param landscape foglio A4 orizzontale
 * @param marginMm margini, in millimetri
 * @param scale ingrandimento, in percentuale
 * @param pages intervallo di pagine («1-3,5»); vuoto per tutte
 * @param fit griglia: caratteri ridotti perché le colonne stiano in larghezza; diagramma: una pagina sola
 * @param columns le colonne della griglia da stampare; vuoto per tutte
 * @param rowFrom prima riga della griglia, da 1
 * @param rowTo ultima riga, o 0 per l'ultima che c'è
 */
public record PrintOptions(boolean landscape, int marginMm, int scale, String pages, boolean fit,
        List<Integer> columns, int rowFrom, int rowTo) {
    public static final PrintOptions DEFAULT = new PrintOptions(false, 15, 100, "", false, List.of(), 1, 0);

    float width() {
        return landscape ? 842 : 595;
    }

    float height() {
        return landscape ? 595 : 842;
    }

    float margin() {
        return marginMm * 72f / 25.4f;
    }

    /**
     * Le pagine scelte, da zero, in ordine; un testo vuoto vale tutte.
     *
     * @throws IllegalArgumentException se l'intervallo non si capisce o non tocca nessuna pagina
     */
    static List<Integer> range(String text, int total) {
        TreeSet<Integer> out = new TreeSet<>();
        if (text == null || text.isBlank()) {
            for (int i = 0; i < total; i++) {
                out.add(i);
            }
            return new ArrayList<>(out);
        }
        for (String part : text.split(",")) {
            String[] ends = part.strip().split("\\s*-\\s*", -1);
            if (ends.length > 2) {
                throw new IllegalArgumentException(text);
            }
            int from = Integer.parseInt(ends[0].strip());
            int to = ends.length == 1 ? from : ends[1].isEmpty() ? total : Integer.parseInt(ends[1].strip());
            if (from < 1 || to < from) {
                throw new IllegalArgumentException(text);
            }
            for (int i = from; i <= Math.min(to, total); i++) {
                out.add(i - 1);
            }
        }
        if (out.isEmpty()) {
            throw new IllegalArgumentException(text);
        }
        return new ArrayList<>(out);
    }
}
