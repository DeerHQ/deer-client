package deer.client.app.widgets;

import java.util.List;
import java.util.Locale;

/**
 * Misure del box di una tabella nel diagramma ER, condivise dalla vista e
 * dall'esportazione SVG: altezza dell'intestazione e delle righe, colonne
 * mostrate al massimo, larghezza stimata quando non si può misurare il
 * testo.
 */
final class ErMetrics {
    static final double HEADER_HEIGHT = 26;
    static final double ROW_HEIGHT = 18;
    static final double BOTTOM_PADDING = 6;
    static final double PADDING = 8;
    static final double ICON_WIDTH = 26;
    static final double TYPE_GAP = 16;
    static final double MIN_WIDTH = 140;
    static final double MAX_WIDTH = 380;
    /** Colonne mostrate al massimo: le altre si riassumono in una riga «… +N». */
    static final int MAX_ROWS = 40;

    private static final double CHAR_WIDTH = 7.0;
    private static final double HEADER_CHAR_WIDTH = 7.6;

    private ErMetrics() {}

    /** Quante righe di colonne ha il box, compresa quella «… +N». */
    static int rows(ErTable t) {
        int n = t.columns().size();
        return n > MAX_ROWS ? MAX_ROWS + 1 : n;
    }

    static double height(ErTable t) {
        return HEADER_HEIGHT + rows(t) * ROW_HEIGHT + BOTTOM_PADDING;
    }

    /** Larghezza stimata, con un carattere medio di 7 pixel a 12 punti. */
    static double estimateWidth(ErTable t) {
        double w = t.name().length() * HEADER_CHAR_WIDTH + 2 * PADDING;
        List<ErColumn> cols = t.columns();
        for (int i = 0; i < Math.min(cols.size(), MAX_ROWS); i++) {
            ErColumn c = cols.get(i);
            double row = PADDING + ICON_WIDTH + c.name().length() * CHAR_WIDTH + TYPE_GAP
                    + c.type().length() * CHAR_WIDTH + PADDING;
            w = Math.max(w, row);
        }
        return clampWidth(w);
    }

    static double clampWidth(double w) {
        return Math.clamp(Math.ceil(w), MIN_WIDTH, MAX_WIDTH);
    }

    /** Distanza dal bordo alto del box al centro della riga della colonna, o NaN se non è mostrata. */
    static double rowCenter(ErTable t, String column) {
        int i = indexOf(t, column);
        if (i < 0 || i >= MAX_ROWS) {
            return Double.NaN;
        }
        return HEADER_HEIGHT + i * ROW_HEIGHT + ROW_HEIGHT / 2;
    }

    static int indexOf(ErTable t, String column) {
        if (column == null) {
            return -1;
        }
        List<ErColumn> cols = t.columns();
        for (int i = 0; i < cols.size(); i++) {
            if (cols.get(i).name().equals(column)) {
                return i;
            }
        }
        String lower = column.toLowerCase(Locale.ROOT);
        for (int i = 0; i < cols.size(); i++) {
            if (cols.get(i).name().toLowerCase(Locale.ROOT).equals(lower)) {
                return i;
            }
        }
        return -1;
    }

    /** Vero se la chiave esterna del collegamento ammette NULL (basta una colonna nullable). */
    static boolean optionalLink(ErTable from, ErLink link) {
        for (String c : link.fromColumns()) {
            int i = indexOf(from, c);
            if (i >= 0 && from.columns().get(i).nullable()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Vero se la relazione è identificante: tutte le colonne della chiave
     * esterna fanno parte della chiave primaria della tabella che punta.
     */
    static boolean identifyingLink(ErTable from, ErLink link) {
        if (link.fromColumns().isEmpty()) {
            return false;
        }
        for (String c : link.fromColumns()) {
            int i = indexOf(from, c);
            if (i < 0 || !from.columns().get(i).primaryKey()) {
                return false;
            }
        }
        return true;
    }
}
