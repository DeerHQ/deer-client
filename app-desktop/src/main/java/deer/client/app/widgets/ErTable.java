package deer.client.app.widgets;

import java.util.List;
import java.util.Objects;

/**
 * Una tabella del diagramma ER.
 *
 * @param id identificatore unico nel modello (per esempio {@code schema.nome})
 * @param name nome mostrato nell'intestazione
 * @param schema schema, anche null o vuoto
 * @param columns colonne nell'ordine della tabella
 */
public record ErTable(String id, String name, String schema, List<ErColumn> columns) {
    /** Controlla id e nome; le colonne mancanti diventano una lista vuota. */
    public ErTable {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        columns = columns == null ? List.of() : List.copyOf(columns);
    }

    /** Il nome qualificato con lo schema, se c'è. */
    public String qualifiedName() {
        return schema == null || schema.isBlank() ? name : schema + "." + name;
    }
}
