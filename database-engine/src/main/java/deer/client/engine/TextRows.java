package deer.client.engine;

import java.util.List;

/**
 * Un piccolo risultato come testo: nomi delle colonne e righe. Serve alle
 * finestre di monitoraggio (lock, statistiche), che mostrano i valori come sono.
 *
 * @param columns nomi delle colonne
 * @param rows righe, un valore per colonna; {@code null} per NULL
 */
public record TextRows(List<String> columns, List<List<String>> rows) {
    public TextRows {
        columns = List.copyOf(columns);
        rows = List.copyOf(rows);
    }
}
