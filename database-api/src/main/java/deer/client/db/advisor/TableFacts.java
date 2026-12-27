package deer.client.db.advisor;

import deer.client.db.IndexDef;
import deer.client.db.MetaNode;
import java.util.List;

/**
 * Ciò che il consigliere deve sapere di una tabella letta dal piano.
 *
 * @param table il nodo della tabella
 * @param rows le righe secondo le statistiche, {@code -1} se non si sanno
 * @param columns i nomi delle colonne
 * @param indexes gli indici che la tabella ha già
 */
public record TableFacts(MetaNode table, long rows, List<String> columns, List<IndexDef> indexes) {
    /** Copia le liste. */
    public TableFacts {
        columns = columns == null ? List.of() : List.copyOf(columns);
        indexes = indexes == null ? List.of() : List.copyOf(indexes);
    }
}
