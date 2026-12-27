package deer.client.app.features;

import java.util.List;

/**
 * Una chiave esterna come la vuole il progettista di tabelle.
 *
 * @param name nome del vincolo, vuoto se non c'è
 * @param columns colonne della tabella
 * @param refSchema schema della tabella puntata, o {@code null} se è quello della tabella che punta
 * @param refTable tabella puntata
 * @param refColumns colonne puntate, nello stesso ordine
 * @param onUpdate regola in aggiornamento, per esempio {@code NO ACTION}
 * @param onDelete regola in cancellazione
 */
public record ForeignKeySpec(String name, List<String> columns, String refSchema, String refTable,
        List<String> refColumns, String onUpdate, String onDelete) {

    /** Copia le liste e normalizza testi e regole. */
    public ForeignKeySpec {
        name = name == null ? "" : name.strip();
        columns = List.copyOf(columns);
        refSchema = refSchema == null || refSchema.isBlank() ? null : refSchema.strip();
        refTable = refTable == null ? "" : refTable.strip();
        refColumns = List.copyOf(refColumns);
        onUpdate = onUpdate == null || onUpdate.isBlank() ? "NO ACTION" : onUpdate.strip();
        onDelete = onDelete == null || onDelete.isBlank() ? "NO ACTION" : onDelete.strip();
    }

    /** La stessa chiave che punta a un altro schema. */
    public ForeignKeySpec withRefSchema(String schema) {
        return new ForeignKeySpec(name, columns, schema, refTable, refColumns, onUpdate, onDelete);
    }
}
