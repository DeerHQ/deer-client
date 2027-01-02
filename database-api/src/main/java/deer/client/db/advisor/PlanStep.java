package deer.client.db.advisor;

import java.util.List;

/**
 * Un passo del piano di esecuzione, nella forma che il consigliere sa
 * leggere per ogni motore. I numeri che il piano non dà valgono {@code -1}.
 *
 * @param kind che cosa fa il passo
 * @param operation il nome dell'operazione come lo scrive il motore
 * @param schema lo schema della tabella letta, vuoto se il passo non legge una tabella
 * @param table la tabella letta, vuota se il passo non legge una tabella
 * @param alias l'alias della tabella nella query; il nome della tabella se non ne ha
 * @param index l'indice usato, vuoto se non ne usa
 * @param filterText il filtro applicato alle righe lette, come lo scrive il motore
 * @param filter le condizioni del filtro
 * @param joinText la condizione di join, come la scrive il motore
 * @param join le condizioni del join
 * @param sortKeys le chiavi, se il passo ordina
 * @param cost il costo totale stimato
 * @param estimatedRows le righe che il motore si aspetta, per ogni ripetizione
 * @param actualRows le righe uscite davvero, per ogni ripetizione; {@code -1} se la query non è stata eseguita
 * @param loops quante volte il passo è stato ripetuto; 1 se la query non è stata eseguita
 * @param removedRows le righe lette e scartate dal filtro, per ogni ripetizione
 * @param actualMillis il tempo totale del passo in millisecondi, ripetizioni comprese
 * @param diskSort vero se l'ordinamento non è stato in memoria ed è andato su disco
 * @param sortKilobytes lo spazio usato dall'ordinamento
 * @param children i passi da cui questo prende le righe; in un join il primo è il lato esterno
 * @param warnings gli avvisi del motore su questo passo
 * @param missingIndexes gli indici che il piano dice mancanti; solo sulla radice
 */
public record PlanStep(Kind kind, String operation, String schema, String table, String alias, String index,
        String filterText, List<PlanPredicate> filter, String joinText, List<PlanPredicate> join,
        List<PlanSortKey> sortKeys, double cost, double estimatedRows, double actualRows, double loops,
        double removedRows, double actualMillis, boolean diskSort, long sortKilobytes, List<PlanStep> children, List<PlanWarning> warnings,
        List<MissingIndex> missingIndexes) {

    /** Che cosa fa un passo. */
    public enum Kind {
        /** Legge tutta la tabella. */
        FULL_SCAN,
        /** Legge la tabella attraverso un indice. */
        INDEX_SCAN,
        /** Ordina le righe. */
        SORT,
        /** Join annidato: per ogni riga del lato esterno ripete il lato interno. */
        NESTED_LOOP,
        /** Un altro tipo di join. */
        OTHER_JOIN,
        /** Tutto il resto. */
        OTHER
    }

    /** Copia le liste e normalizza i testi mancanti. */
    public PlanStep {
        operation = operation == null ? "" : operation;
        schema = schema == null ? "" : schema;
        table = table == null ? "" : table;
        alias = alias == null || alias.isEmpty() ? table : alias;
        index = index == null ? "" : index;
        filterText = filterText == null ? "" : filterText;
        filter = filter == null ? List.of() : List.copyOf(filter);
        joinText = joinText == null ? "" : joinText;
        join = join == null ? List.of() : List.copyOf(join);
        sortKeys = sortKeys == null ? List.of() : List.copyOf(sortKeys);
        children = children == null ? List.of() : List.copyOf(children);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
        missingIndexes = missingIndexes == null ? List.of() : List.copyOf(missingIndexes);
    }

    /** Un passo senza avvisi, per i motori che non li danno. */
    public PlanStep(Kind kind, String operation, String schema, String table, String alias, String index,
            String filterText, List<PlanPredicate> filter, String joinText, List<PlanPredicate> join,
            List<PlanSortKey> sortKeys, double cost, double estimatedRows, double actualRows, double loops,
            double removedRows, double actualMillis, boolean diskSort, long sortKilobytes, List<PlanStep> children) {
        this(kind, operation, schema, table, alias, index, filterText, filter, joinText, join, sortKeys, cost,
                estimatedRows, actualRows, loops, removedRows, actualMillis, diskSort, sortKilobytes, children,
                List.of(), List.of());
    }

    /** La forma del piano, senza costi né stime: due query con la stessa forma si eseguono allo stesso modo. */
    public String shape() {
        return kind + "|" + operation + "|" + schema + "." + table + "|" + index + "|" + filterText + "|" + joinText
                + "|" + sortKeys + children.stream().map(PlanStep::shape).toList();
    }

    /** Vero se la query è stata eseguita e il passo ha i numeri veri. */
    public boolean measured() {
        return actualRows >= 0;
    }

    /** Le righe uscite in tutto: quelle vere se ci sono, altrimenti la stima, per le ripetizioni. */
    public double totalRows() {
        return (measured() ? actualRows : Math.max(estimatedRows, 0)) * Math.max(loops, 1);
    }

    /** Un passo con i soli dati essenziali, per le prove e per i plugin più semplici. */
    public static PlanStep of(Kind kind, String operation, double cost, double estimatedRows,
            List<PlanStep> children) {
        return new PlanStep(kind, operation, "", "", "", "", "", List.of(), "", List.of(), List.of(), cost,
                estimatedRows, -1, 1, -1, -1, false, -1, children);
    }
}
