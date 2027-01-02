package deer.client.db.admin;

import deer.client.core.Explanation;
import java.util.List;

/**
 * Le proprietà di tutti gli oggetti di una cartella, con una sola query.
 *
 * @param sql la prima colonna è il nome dell'oggetto, le altre seguono {@code columns}
 * @param params i parametri della query
 * @param columns le intestazioni delle colonne dopo il nome; la data di modifica, se c'è, è un testo
 *     {@code aaaa-mm-gg hh:mm}
 * @param modified la posizione in {@code columns} della data di modifica, -1 se il motore non la dà
 */
public record FolderProperties(String sql, List<String> params, List<Explanation> columns, int modified) {
    public FolderProperties {
        params = List.copyOf(params);
        columns = List.copyOf(columns);
    }
}
