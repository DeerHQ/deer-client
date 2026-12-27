package deer.client.app.grid;

import java.util.List;
import java.util.Locale;

/**
 * Il filtro rapido della griglia sulle righe caricate, senza rileggere: cerca
 * il testo in tutte le colonne o in una sola e, a scelta, nasconde le righe
 * che non lo contengono oppure le lascia ed evidenzia le celle che lo
 * contengono.
 *
 * @param needle il testo cercato, senza distinguere maiuscole e minuscole
 * @param column la colonna del risultato in cui cercare, -1 per tutte
 * @param hide vero per nascondere le righe senza corrispondenze, falso per evidenziare
 */
public record QuickFilter(String needle, int column, boolean hide) {
    /** Il filtro spento. */
    public static final QuickFilter NONE = new QuickFilter("", -1, true);

    /** Normalizza il testo cercato. */
    public QuickFilter {
        needle = needle == null ? "" : needle.strip().toLowerCase(Locale.ROOT);
        column = Math.max(-1, column);
    }

    /** Vero se non c'è niente da cercare. */
    public boolean isEmpty() {
        return needle.isEmpty();
    }

    /** Vero se il valore di una cella contiene il testo cercato. */
    public boolean cellMatches(Object value) {
        if (isEmpty()) {
            return false;
        }
        if (value == null) {
            return false;
        }
        return GridValues.text(value).toLowerCase(Locale.ROOT).contains(needle);
    }

    /** Vero se la cella della colonna {@code index} va evidenziata. */
    public boolean highlights(int index, Object value) {
        return !hide && (column < 0 || column == index) && cellMatches(value);
    }

    /** Vero se la riga, con i valori mostrati, ha almeno una corrispondenza. */
    public boolean rowMatches(List<?> values) {
        if (isEmpty()) {
            return true;
        }
        if (column >= 0) {
            return column < values.size() && cellMatches(values.get(column));
        }
        for (Object v : values) {
            if (cellMatches(v)) {
                return true;
            }
        }
        return false;
    }

    /** Vero se la riga resta visibile: sempre quando si evidenzia. */
    public boolean keeps(List<?> values) {
        return !hide || rowMatches(values);
    }
}
