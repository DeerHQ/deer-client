package deer.client.db.nosql;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Documenti in griglia: una colonna per ogni campo di primo livello, nell'ordine
 * in cui compare la prima volta; i campi annidati restano JSON compatto nella
 * cella. Un documento senza quel campo ha la cella vuota ({@code null}),
 * diversa da un campo che vale {@code null} (il testo {@code null}).
 *
 * @param columns i nomi dei campi
 * @param rows per ogni documento, il testo di ogni colonna
 */
public record DocumentTable(List<String> columns, List<List<String>> rows) {

    /** Oltre questo numero di colonne i campi in più si ignorano. */
    public static final int MAX_COLUMNS = 300;

    public static DocumentTable of(List<StoredDocument> documents) {
        Set<String> names = new LinkedHashSet<>();
        for (StoredDocument d : documents) {
            for (String k : d.fields().keySet()) {
                if (names.size() >= MAX_COLUMNS) {
                    break;
                }
                names.add(k);
            }
        }
        List<String> columns = List.copyOf(names);
        List<List<String>> rows = new ArrayList<>(documents.size());
        for (StoredDocument d : documents) {
            List<String> row = new ArrayList<>(columns.size());
            for (String c : columns) {
                if (!d.fields().containsKey(c)) {
                    row.add(null);
                } else {
                    Object v = d.fields().get(c);
                    row.add(v == null ? "null" : NoSqlValues.display(v));
                }
            }
            rows.add(java.util.Collections.unmodifiableList(row));
        }
        return new DocumentTable(columns, List.copyOf(rows));
    }
}
