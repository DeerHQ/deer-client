package deer.client.db;

/**
 * Una colonna di un risultato.
 *
 * @param label nome mostrato
 * @param typeName tipo come lo chiama il database
 * @param jdbcType tipo {@link java.sql.Types}
 * @param sourceTable la tabella da cui viene la colonna, con lo schema se il
 *     driver lo dice ({@code schema.tabella}); vuota se il driver non lo sa o
 *     se la colonna è calcolata
 * @param precision le cifre di un numero esatto come le dice il driver; 0 se
 *     non le dice (un {@code numeric} senza misure) o se la colonna è di altro tipo
 * @param scale i decimali di un numero esatto; conta solo con {@code precision}
 */
public record ColumnInfo(String label, String typeName, int jdbcType, String sourceTable, int precision, int scale) {
    /** Mai {@code null}: la tabella d'origine sconosciuta è la stringa vuota. */
    public ColumnInfo {
        sourceTable = sourceTable == null ? "" : sourceTable;
    }

    /** Una colonna di cui non si sanno precisione e scala. */
    public ColumnInfo(String label, String typeName, int jdbcType, String sourceTable) {
        this(label, typeName, jdbcType, sourceTable, 0, 0);
    }

    /** Una colonna di cui non si sa la tabella d'origine. */
    public ColumnInfo(String label, String typeName, int jdbcType) {
        this(label, typeName, jdbcType, "");
    }
}
