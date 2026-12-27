package deer.client.db;

/** Come un {@code INSERT} dà un numero scelto a una colonna a cui di solito lo dà il server. */
public enum IdentityInsert {
    /** Con {@code OVERRIDING SYSTEM VALUE} prima di {@code VALUES}, dello standard SQL. */
    OVERRIDING,
    /** Tra {@code SET IDENTITY_INSERT … ON} e {@code OFF}, come SQL Server. */
    SWITCHED,
    /** In nessun modo: la colonna va prima cambiata. */
    REFUSED;

    /** Ciò che va prima di {@code VALUES}, con lo spazio davanti; vuoto se niente. */
    public String clause() {
        return this == OVERRIDING ? " OVERRIDING SYSTEM VALUE" : "";
    }

    /**
     * L'istruzione da eseguire prima degli {@code INSERT}, con l'a capo; vuota se niente.
     *
     * @param table la tabella, già quotata
     */
    public String before(String table) {
        return switched(table, "ON");
    }

    /** Come {@link #before}, dopo gli {@code INSERT}: SQL Server tiene aperta una tabella sola per sessione. */
    public String after(String table) {
        return switched(table, "OFF");
    }

    private String switched(String table, String state) {
        return this == SWITCHED ? "SET IDENTITY_INSERT " + table + " " + state + ";\n" : "";
    }
}
