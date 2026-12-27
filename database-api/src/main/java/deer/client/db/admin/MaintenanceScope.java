package deer.client.db.admin;

/** Su che cosa lavora un'operazione di manutenzione. */
public enum MaintenanceScope {
    /** Una tabella. */
    TABLE,
    /** Un indice. */
    INDEX,
    /** Tutte le tabelle di uno schema, una alla volta. */
    SCHEMA,
    /** Il database intero, con una sola istruzione. */
    DATABASE
}
