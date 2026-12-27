package deer.client.analysis.growth;

/**
 * Righe e spazio di una tabella in un momento.
 *
 * @param schema lo schema, vuoto se il database non ne ha
 * @param table il nome
 * @param rows righe stimate dai metadati, -1 se non si sanno
 * @param bytes byte occupati, -1 se non si sanno
 */
public record TableStat(String schema, String table, long rows, long bytes) {
    /** Normalizza lo schema mancante. */
    public TableStat {
        schema = schema == null ? "" : schema;
    }

    /** Il nome con lo schema, se c'è. */
    public String label() {
        return schema.isEmpty() ? table : schema + "." + table;
    }
}
