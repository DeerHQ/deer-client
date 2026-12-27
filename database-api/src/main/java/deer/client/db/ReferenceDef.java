package deer.client.db;

/**
 * Una chiave esterna di un'altra tabella che punta alla tabella guardata:
 * il contrario di {@link TableInfo#foreignKeys()}, letto con
 * {@link java.sql.DatabaseMetaData#getExportedKeys}.
 *
 * @param schema schema (o catalogo, per i motori senza schemi) della tabella che punta, anche {@code null}
 * @param table tabella che punta
 * @param key la chiave esterna, con {@link ForeignKeyDef#refTable()} uguale alla tabella guardata
 */
public record ReferenceDef(String schema, String table, ForeignKeyDef key) {}
