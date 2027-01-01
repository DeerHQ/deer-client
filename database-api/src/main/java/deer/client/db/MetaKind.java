package deer.client.db;

/** Tipi di oggetto del Database Navigator. */
public enum MetaKind {
    CATALOG, SCHEMA, FOLDER, TABLE, VIEW, MATERIALIZED_VIEW, SYSTEM_TABLE, COLUMN, PRIMARY_KEY, FOREIGN_KEY, INDEX,
    PROCEDURE, FUNCTION, SEQUENCE, TRIGGER, SYNONYM, PACKAGE, OTHER,
    /** Un utente o un ruolo del server, sotto la cartella «Utenti e ruoli» della connessione. */
    ROLE,
    /** Una partizione di una tabella partizionata. */
    PARTITION,
    /** Un tipo definito dall'utente: enumerazione, composito, dominio. */
    TYPE,
    /** Un job pianificato del server. */
    JOB,
    /** Un collegamento a un altro database. */
    DB_LINK,
    /** Una coda di messaggi del server. */
    QUEUE,
    XML_SCHEMA,
    TEXT_INDEX,
    TEXT_CATALOG;

    /** Vero per gli oggetti che contengono righe e si possono aprire nell'editor dati. */
    public boolean hasRows() {
        return this == TABLE || this == VIEW || this == MATERIALIZED_VIEW || this == SYSTEM_TABLE;
    }
}
