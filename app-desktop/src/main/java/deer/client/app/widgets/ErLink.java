package deer.client.app.widgets;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * Un collegamento del diagramma ER: una chiave esterna da
 * {@code fromTableId} (la tabella figlia) a {@code toTableId} (la tabella puntata).
 *
 * @param fromTableId tabella con la chiave esterna
 * @param fromColumns colonne della chiave esterna
 * @param toTableId tabella riferita
 * @param toColumns colonne riferite, nello stesso ordine
 * @param name nome del vincolo, anche null
 * @param virtual vero per una chiave esterna virtuale, dichiarata solo nel client: si disegna tratteggiata
 * @param childOne vero se la relazione ammette al massimo un figlio per padre
 * @param parentMany vero se anche il lato della tabella puntata è «molti» (relazione N:M del modello logico)
 */
public record ErLink(String fromTableId, List<String> fromColumns, String toTableId, List<String> toColumns,
        String name, boolean virtual, boolean childOne, boolean parentMany) {

    /** Un collegamento di una chiave esterna, vera o virtuale. */
    public ErLink(String fromTableId, List<String> fromColumns, String toTableId, List<String> toColumns,
            String name, boolean virtual) {
        this(fromTableId, fromColumns, toTableId, toColumns, name, virtual, false, false);
    }

    /** Un collegamento di una chiave esterna vera. */
    public ErLink(String fromTableId, List<String> fromColumns, String toTableId, List<String> toColumns,
            String name) {
        this(fromTableId, fromColumns, toTableId, toColumns, name, false);
    }

    /**
     * Collega due tabelle dello schema. Se la chiave esterna comprende tutta la chiave primaria
     * della tabella figlia, un secondo figlio con gli stessi valori violerebbe la chiave primaria.
     */
    public static ErLink foreignKey(String fromTableId, List<String> fromColumns, String toTableId,
            List<String> toColumns, String name, boolean virtual, Collection<String> primaryKey) {
        boolean childOne = !primaryKey.isEmpty() && fromColumns.containsAll(primaryKey);
        return new ErLink(fromTableId, fromColumns, toTableId, toColumns, name, virtual, childOne, false);
    }

    /** Controlla le tabelle; le colonne mancanti diventano liste vuote. */
    public ErLink {
        Objects.requireNonNull(fromTableId, "fromTableId");
        Objects.requireNonNull(toTableId, "toTableId");
        fromColumns = fromColumns == null ? List.of() : List.copyOf(fromColumns);
        toColumns = toColumns == null ? List.of() : List.copyOf(toColumns);
    }
}
