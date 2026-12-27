package deer.client.app.widgets;

import java.util.List;
import java.util.Objects;

/**
 * Un collegamento del diagramma ER: una chiave esterna da
 * {@code fromTableId} (il lato «molti») a {@code toTableId} (il lato «uno»).
 *
 * @param fromTableId tabella con la chiave esterna
 * @param fromColumns colonne della chiave esterna
 * @param toTableId tabella riferita
 * @param toColumns colonne riferite, nello stesso ordine
 * @param name nome del vincolo, anche null
 * @param virtual vero per una chiave esterna virtuale, dichiarata solo nel client: si disegna tratteggiata
 * @param childOne vero se il lato della tabella che punta è «uno» (relazione 1:1 del modello logico)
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

    /** Controlla le tabelle; le colonne mancanti diventano liste vuote. */
    public ErLink {
        Objects.requireNonNull(fromTableId, "fromTableId");
        Objects.requireNonNull(toTableId, "toTableId");
        fromColumns = fromColumns == null ? List.of() : List.copyOf(fromColumns);
        toColumns = toColumns == null ? List.of() : List.copyOf(toColumns);
    }
}
