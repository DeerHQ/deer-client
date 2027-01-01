package deer.client.db.plan;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;

/**
 * Un'operazione del piano. Un numero che il motore non dà è {@code null}, mai zero.
 *
 * @param operation l'operazione
 * @param object la tabella o l'indice, vuoto se non c'è
 * @param metrics le misure
 * @param properties le altre proprietà, nell'ordine in cui si mostrano
 * @param warnings gli avvisi del motore
 * @param children le operazioni figlie
 */
public record PlanNode(String operation, String object, Metrics metrics, Map<String, String> properties,
        List<String> warnings, List<PlanNode> children) {

    /**
     * Le misure di un'operazione.
     *
     * @param cost costo stimato
     * @param estimatedRows righe stimate per esecuzione
     * @param actualRows righe vere, di tutte le esecuzioni
     * @param executions esecuzioni dell'operazione
     * @param elapsedMillis tempo trascorso
     * @param cpuMillis tempo di CPU
     * @param logicalReads letture logiche
     * @param physicalReads letture fisiche
     * @param memoryBytes memoria
     */
    public record Metrics(Double cost, Double estimatedRows, Double actualRows, Double executions,
            Double elapsedMillis, Double cpuMillis, Double logicalReads, Double physicalReads, Double memoryBytes) {

        /** Nessuna misura. */
        public static final Metrics NONE = new Metrics(null, null, null, null, null, null, null, null, null);

        /**
         * Di quante volte le righe vere per esecuzione si allontanano dalla stima, in più o in meno.
         *
         * @return il fattore, da 1; vuoto se manca un dato o l'operazione non è mai partita
         */
        public OptionalDouble deviation() {
            if (estimatedRows == null || actualRows == null || executions != null && executions == 0) {
                return OptionalDouble.empty();
            }
            double actual = Math.max(1, executions == null ? actualRows : actualRows / executions);
            double estimate = Math.max(1, estimatedRows);
            return OptionalDouble.of(Math.max(actual / estimate, estimate / actual));
        }
    }

    public PlanNode {
        properties = Collections.unmodifiableMap(new LinkedHashMap<>(properties));
        warnings = List.copyOf(warnings);
        children = List.copyOf(children);
    }
}
