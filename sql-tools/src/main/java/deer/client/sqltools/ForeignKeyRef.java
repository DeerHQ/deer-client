package deer.client.sqltools;

import java.util.List;

/**
 * Una chiave esterna vista dall'autocompletamento: le colonne di una tabella
 * che puntano alle colonne di un'altra. Serve a proporre le condizioni dei
 * {@code JOIN}.
 *
 * @param columns colonne della tabella che punta, nell'ordine della chiave
 * @param refSchema schema della tabella puntata, o {@code null} se è lo stesso
 *     o se il database non ha schemi
 * @param refTable nome della tabella puntata
 * @param refColumns colonne puntate, nello stesso ordine di {@code columns}
 */
public record ForeignKeyRef(List<String> columns, String refSchema, String refTable, List<String> refColumns) {
    /**
     * Copia le liste e controlla che abbiano la stessa lunghezza.
     *
     * @param columns colonne della tabella che punta
     * @param refSchema schema della tabella puntata, o {@code null}
     * @param refTable nome della tabella puntata
     * @param refColumns colonne puntate
     * @throws IllegalArgumentException se le due liste di colonne hanno lunghezze diverse
     */
    public ForeignKeyRef {
        columns = List.copyOf(columns);
        refColumns = List.copyOf(refColumns);
        if (columns.size() != refColumns.size()) {
            throw new IllegalArgumentException("Le colonne della chiave esterna non corrispondono: " + columns
                    + " → " + refColumns);
        }
    }
}
