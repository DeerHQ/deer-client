package deer.client.analysis.anonymize;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Le righe lette dall'origine, per tabella, nell'ordine in cui si scrivono
 * (prima le tabelle puntate). Ogni riga ha un valore per colonna, nell'ordine
 * di {@link deer.client.db.TableInfo#columns()}.
 *
 * @param plan le tabelle e le chiavi
 * @param rows le righe, per tabella
 * @param references per le chiavi equivalenti ma diverse, i valori puntati da usare soltanto nella maschera.
 *     La riga si identifica per identità, perché tabelle diverse possono contenere gli stessi valori.
 */
public record Subset(SubsetPlan plan, Map<TableId, List<List<Object>>> rows,
        Map<List<Object>, Map<Integer, Object>> references) {
    /** Un sottoinsieme in cui i riferimenti coincidono con i valori puntati. */
    public Subset(SubsetPlan plan, Map<TableId, List<List<Object>>> rows) {
        this(plan, rows, Map.of());
    }

    /** La mappa non si cambia. */
    public Subset {
        rows = Collections.unmodifiableMap(rows);
        references = Collections.unmodifiableMap(references);
    }

    Object maskInput(List<Object> row, int column) {
        Map<Integer, Object> keys = references.get(row);
        return keys == null ? row.get(column) : keys.getOrDefault(column, row.get(column));
    }

    /** Le righe di una tabella. */
    public List<List<Object>> rows(TableId t) {
        return rows.getOrDefault(t, List.of());
    }

    /** Le righe in tutto. */
    public long total() {
        return rows.values().stream().mapToLong(List::size).sum();
    }
}
