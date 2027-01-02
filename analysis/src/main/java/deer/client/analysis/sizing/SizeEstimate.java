package deer.client.analysis.sizing;

import deer.client.db.admin.SizeSource.Layout;
import java.util.List;
import java.util.Map;

/**
 * La formula della stima: righe per pagina con il riempimento scelto, pagine, byte. Per gli indici si
 * aggiunge l'1% per i livelli sopra le foglie.
 */
public final class SizeEstimate {
    /** Il margine dichiarato, in percento. */
    public static final int MARGIN = 30;
    /** La lunghezza presa per una colonna di cui non si sa niente. */
    public static final int UNKNOWN_LENGTH = 16;

    /**
     * @param rows le righe di oggi
     * @param growthPerMonth le righe in più ogni mese
     * @param months dopo quanti mesi
     * @param fillPercent quanto si riempie una pagina
     * @param compressionPercent la dimensione da compressi, in percento di quella piena: 100 senza compressione
     * @param lobBytes i byte medi di LOB per riga, fuori dalle pagine della tabella
     */
    public record Assumptions(long rows, long growthPerMonth, int months, int fillPercent, int compressionPercent,
            long lobBytes) {
        public long rowsLater() {
            return rows + growthPerMonth * months;
        }
    }

    private SizeEstimate() {}

    /** I byte medi di una riga, o di una voce d'indice, con le colonne date. */
    public static double width(List<String> columns, Map<String, Double> average) {
        return columns.stream().mapToDouble(c -> average.getOrDefault(c, (double) UNKNOWN_LENGTH)).sum();
    }

    public static long table(Layout layout, double rowBytes, long rows, Assumptions a) {
        long pages = pages(layout, rowBytes + layout.rowOverhead(), rows, a.fillPercent());
        return Math.round(pages * (double) layout.pageBytes() * a.compressionPercent() / 100) + rows * a.lobBytes();
    }

    public static long index(Layout layout, double keyBytes, long rows, Assumptions a) {
        long pages = pages(layout, keyBytes + layout.entryOverhead(), rows, a.fillPercent());
        return Math.round(pages * (double) layout.pageBytes() * 1.01);
    }

    private static long pages(Layout layout, double entry, long rows, int fillPercent) {
        if (rows <= 0) {
            return 0;
        }
        double usable = (layout.pageBytes() - layout.pageHeader()) * Math.clamp(fillPercent, 1, 100) / 100.0;
        long perPage = Math.max(1, (long) (usable / Math.max(1, entry)));
        return (rows + perPage - 1) / perPage;
    }
}
