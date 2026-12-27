package deer.client.app.features;

import deer.client.db.SqlNames;

/**
 * Una colonna come la vuole il progettista di tabelle.
 *
 * @param originalName il nome che la colonna ha nel database, o {@code null}
 *     per una colonna nuova: serve a riconoscere le rinomine
 * @param name nome della colonna
 * @param type tipo, per esempio {@code VARCHAR}; può contenere già la
 *     lunghezza tra parentesi
 * @param length lunghezza o precisione, 0 se non c'è
 * @param scale cifre decimali, 0 se non c'è
 * @param notNull vero se la colonna non accetta {@code NULL}
 * @param defaultValue espressione predefinita, vuota se non c'è
 * @param primaryKey vero se la colonna fa parte della chiave primaria
 * @param autoIncrement vero se il valore è generato dal database
 * @param comment commento, vuoto se non c'è
 * @param generation come il database genera il valore, letto per il confronto
 *     ({@link deer.client.db.ColumnDef#generation()}); vuoto se non si sa
 * @param generated vero se il valore è calcolato da un'espressione ({@link deer.client.db.ColumnDef#generated()})
 * @param keyPosition il posto nella chiave primaria, da 1; 0 per le colonne fuori dalla chiave e per quelle
 *     aggiunte dopo la lettura, che vanno in coda
 */
public record ColumnSpec(String originalName, String name, String type, int length, int scale, boolean notNull,
        String defaultValue, boolean primaryKey, boolean autoIncrement, String comment, String generation,
        boolean generated, int keyPosition) {

    /** Una colonna senza un posto già dato nella chiave primaria. */
    public ColumnSpec(String originalName, String name, String type, int length, int scale, boolean notNull,
            String defaultValue, boolean primaryKey, boolean autoIncrement, String comment, String generation,
            boolean generated) {
        this(originalName, name, type, length, scale, notNull, defaultValue, primaryKey, autoIncrement, comment,
                generation, generated, 0);
    }

    /** Una colonna non calcolata, di cui non si sa come il database genera il valore. */
    public ColumnSpec(String originalName, String name, String type, int length, int scale, boolean notNull,
            String defaultValue, boolean primaryKey, boolean autoIncrement, String comment) {
        this(originalName, name, type, length, scale, notNull, defaultValue, primaryKey, autoIncrement, comment, "",
                false);
    }

    /** Normalizza i testi (mai {@code null}) e i numeri (mai negativi). */
    public ColumnSpec {
        name = name == null ? "" : name.strip();
        type = type == null ? "" : type.strip();
        defaultValue = defaultValue == null ? "" : defaultValue.strip();
        comment = comment == null ? "" : comment;
        generation = generation == null ? "" : generation;
        length = Math.max(0, length);
        scale = Math.max(0, scale);
        keyPosition = primaryKey ? Math.max(0, keyPosition) : 0;
    }

    /** Una colonna nuova, che accetta {@code NULL}, senza lunghezza. */
    public static ColumnSpec of(String name, String type) {
        return new ColumnSpec(null, name, type, 0, 0, false, "", false, false, "");
    }

    /** Vero se la colonna non esiste ancora nel database. */
    public boolean isNew() {
        return originalName == null;
    }

    /** Il tipo con lunghezza e scala, per esempio {@code DECIMAL(10,2)}. */
    public String fullType() {
        if (length <= 0 || type.contains("(")) {
            return type;
        }
        return type + "(" + length + (scale > 0 ? "," + scale : "") + ")";
    }

    /** Vero se il tipo è lo stesso senza contare le maiuscole, tranne nei valori tra apici di un {@code ENUM}. */
    boolean sameType(ColumnSpec other) {
        return SqlNames.foldCase(fullType()).equals(SqlNames.foldCase(other.fullType()));
    }

    /** La stessa colonna con un altro nome originale. */
    public ColumnSpec withOriginalName(String original) {
        return new ColumnSpec(original, name, type, length, scale, notNull, defaultValue, primaryKey, autoIncrement,
                comment, generation, generated, keyPosition);
    }

    /** La stessa colonna con un altro nome. */
    public ColumnSpec withName(String newName) {
        return new ColumnSpec(originalName, newName, type, length, scale, notNull, defaultValue, primaryKey,
                autoIncrement, comment, generation, generated, keyPosition);
    }

    /** La stessa colonna, dentro o fuori dalla chiave primaria. */
    ColumnSpec withPrimaryKey(boolean key) {
        return new ColumnSpec(originalName, name, type, length, scale, notNull, defaultValue, key, autoIncrement,
                comment, generation, generated, keyPosition);
    }

    /** La stessa colonna con un altro commento. */
    public ColumnSpec withComment(String newComment) {
        return new ColumnSpec(originalName, name, type, length, scale, notNull, defaultValue, primaryKey,
                autoIncrement, newComment, generation, generated, keyPosition);
    }

    /** La stessa colonna, con il valore che arriva in un altro modo. */
    public ColumnSpec withValue(String newDefault, String newGeneration, boolean computed) {
        return new ColumnSpec(originalName, name, type, length, scale, notNull, newDefault, primaryKey,
                autoIncrement, comment, newGeneration, computed, keyPosition);
    }

    /** La stessa colonna a un altro posto della chiave primaria. */
    ColumnSpec withKeyPosition(int position) {
        return new ColumnSpec(originalName, name, type, length, scale, notNull, defaultValue, primaryKey,
                autoIncrement, comment, generation, generated, position);
    }
}
