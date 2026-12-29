package deer.client.engine;

import java.util.List;

/**
 * Un piccolo risultato come testo: nomi delle colonne e righe. Serve alle
 * finestre di monitoraggio (lock, statistiche), che mostrano i valori come sono.
 *
 * @param columns nomi delle colonne
 * @param rows righe, un valore per colonna; {@code null} per NULL
 * @param types il tipo JDBC di ogni colonna, da {@link java.sql.Types}; vuoto se non si sa
 */
public record TextRows(List<String> columns, List<List<String>> rows, List<Integer> types) {
    public TextRows {
        columns = List.copyOf(columns);
        rows = List.copyOf(rows);
        types = List.copyOf(types);
    }

    /** Righe di cui non si sa il tipo delle colonne. */
    public TextRows(List<String> columns, List<List<String>> rows) {
        this(columns, rows, List.of());
    }
}
