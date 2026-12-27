package deer.client.app.grid;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Le colonne vuote delle righe caricate: quelle in cui ogni valore è
 * {@code NULL} o testo vuoto. «Nascondi colonne vuote» le toglie dalla
 * griglia e dice quante sono; un risultato senza righe non ne ha.
 */
public final class EmptyColumns {
    private EmptyColumns() {}

    /** Vero se il valore non mostra niente: {@code NULL} o testo fatto solo di spazi. */
    public static boolean isEmpty(Object value) {
        return value == null || value instanceof CharSequence s && s.toString().isBlank();
    }

    /**
     * Le posizioni delle colonne vuote, in ordine.
     *
     * @param rows le righe, con i valori come si vedono
     * @param columnCount quante colonne ha il risultato
     */
    public static Set<Integer> find(List<? extends List<?>> rows, int columnCount) {
        Set<Integer> out = new LinkedHashSet<>();
        if (rows.isEmpty()) {
            return out;
        }
        for (int c = 0; c < columnCount; c++) {
            boolean empty = true;
            for (List<?> row : rows) {
                if (c < row.size() && !isEmpty(row.get(c))) {
                    empty = false;
                    break;
                }
            }
            if (empty) {
                out.add(c);
            }
        }
        return out;
    }

    /**
     * Le colonne vuote dopo che in fondo a {@code rows} sono arrivate altre
     * righe: una colonna che non era vuota non lo ridiventa, quindi si guardano
     * solo le righe nuove e solo le colonne che erano vuote.
     *
     * @param known le colonne vuote delle prime {@code scanned} righe
     * @param scanned quante righe sono già state guardate; zero o meno, o più
     *     delle righe che ci sono, vuol dire guardarle tutte
     * @param rows tutte le righe, con i valori come si vedono
     * @param columnCount quante colonne ha il risultato
     */
    public static Set<Integer> extend(Set<Integer> known, int scanned, List<? extends List<?>> rows,
            int columnCount) {
        if (scanned <= 0 || scanned > rows.size()) {
            return find(rows, columnCount);
        }
        if (known.isEmpty() || scanned == rows.size()) {
            return known;
        }
        Set<Integer> out = new LinkedHashSet<>(known);
        out.retainAll(find(rows.subList(scanned, rows.size()), columnCount));
        return out;
    }
}
