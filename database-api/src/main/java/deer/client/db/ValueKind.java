package deer.client.db;

/**
 * Il genere di un valore per gli editor speciali della griglia, deciso dal
 * plugin con {@link DatabasePlugin#valueKind(int, String)}. I tipi enumerati
 * non stanno qui: si riconoscono dai valori ammessi, che dà
 * {@link DatabasePlugin#enumValues(java.sql.Connection, MetaNode)}.
 */
public enum ValueKind {
    /** Un valore qualunque: si scrive come testo. */
    PLAIN,
    /** Un array: si modifica come lista di elementi. */
    ARRAY,
    /** Un identificatore universale, che si può generare. */
    UUID,
    /** Un intervallo di tempo. */
    INTERVAL,
    /** Un documento JSON, da validare prima di salvarlo. */
    JSON;

    /**
     * Il genere deciso dal tipo JDBC e dai nomi di tipo più diffusi: il
     * predefinito di {@link DatabasePlugin#valueKind(int, String)}, e quello
     * della griglia quando non conosce il plugin.
     */
    public static ValueKind standard(int jdbcType, String typeName) {
        if (jdbcType == java.sql.Types.ARRAY) {
            return ARRAY;
        }
        String t = typeName == null ? "" : typeName.strip().toLowerCase(java.util.Locale.ROOT);
        if (t.equals("uuid")) {
            return UUID;
        }
        if (t.startsWith("interval")) {
            return INTERVAL;
        }
        if (t.equals("json") || t.equals("jsonb")) {
            return JSON;
        }
        return PLAIN;
    }
}
