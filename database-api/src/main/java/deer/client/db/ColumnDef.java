package deer.client.db;

/**
 * La definizione di una colonna di una tabella, come la descrive il catalogo
 * del database. Serve al pannello delle proprietà, al DDL generico e
 * all'editor dei dati.
 *
 * @param name nome della colonna
 * @param typeName tipo come lo chiama il database, per esempio {@code varchar}
 * @param jdbcType tipo {@link java.sql.Types}
 * @param size dimensione o precisione, 0 se il driver non la dice
 * @param scale cifre decimali, 0 se non applicabile
 * @param nullable vero se la colonna accetta {@code NULL}
 * @param defaultValue espressione predefinita, o {@code null} se non c'è
 * @param autoIncrement vero se il valore è generato dal database
 * @param comment commento della colonna, vuoto se non c'è
 * @param ordinal posizione nella tabella, da 1
 * @param generated vero se il valore è calcolato da un'espressione ({@code GENERATED ALWAYS AS}): non si scrive mai
 * @param generation come il database genera il valore, con le parole del suo
 *     plugin, se lo ha letto {@link DatabasePlugin#comparableTables}: vuoto
 *     altrimenti. Se c'è, sta al posto del valore predefinito
 */
public record ColumnDef(String name, String typeName, int jdbcType, int size, int scale, boolean nullable,
        String defaultValue, boolean autoIncrement, String comment, int ordinal, boolean generated,
        String generation) {

    /** Normalizza i testi: mai {@code null}, tranne il valore predefinito. */
    public ColumnDef {
        comment = comment == null ? "" : comment;
        typeName = typeName == null ? "" : typeName;
        generation = generation == null ? "" : generation;
    }

    /** Una colonna che non è calcolata, e di cui non si sa come il database genera il valore. */
    public ColumnDef(String name, String typeName, int jdbcType, int size, int scale, boolean nullable,
            String defaultValue, boolean autoIncrement, String comment, int ordinal) {
        this(name, typeName, jdbcType, size, scale, nullable, defaultValue, autoIncrement, comment, ordinal, false,
                "");
    }

    /** Una colonna di cui si sa se è calcolata da un'espressione. */
    public ColumnDef(String name, String typeName, int jdbcType, int size, int scale, boolean nullable,
            String defaultValue, boolean autoIncrement, String comment, int ordinal, boolean generated) {
        this(name, typeName, jdbcType, size, scale, nullable, defaultValue, autoIncrement, comment, ordinal,
                generated, "");
    }

    /** Una colonna non calcolata, con il modo in cui il database genera il valore. */
    public ColumnDef(String name, String typeName, int jdbcType, int size, int scale, boolean nullable,
            String defaultValue, boolean autoIncrement, String comment, int ordinal, String generation) {
        this(name, typeName, jdbcType, size, scale, nullable, defaultValue, autoIncrement, comment, ordinal, false,
                generation);
    }
}
