package deer.client.db.admin;

/** Su che cosa si concede un permesso. */
public enum PermissionLevel {
    /** Privilegi di sistema, senza un oggetto. */
    SYSTEM,
    /** Il database della connessione. */
    DATABASE,
    /** Uno schema. */
    SCHEMA,
    /** Una tabella o una vista. */
    OBJECT,
    /** Una sola colonna di una tabella o vista. */
    COLUMN,
    /** Una funzione o una procedura. */
    ROUTINE,
    /** Una sequenza. */
    SEQUENCE,
    /** Un tipo. */
    TYPE,
    /** Una directory del server. */
    DIRECTORY
}
