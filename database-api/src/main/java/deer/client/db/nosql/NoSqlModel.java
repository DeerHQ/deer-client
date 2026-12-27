package deer.client.db.nosql;

/** Come un motore non SQL organizza i dati: decide quale spazio di lavoro apre l'interfaccia. */
public enum NoSqlModel {
    /** Database, collezioni, documenti JSON: la connessione è un {@link DocumentStore}. */
    DOCUMENTS,
    /** Chiavi con un valore tipizzato: la connessione è un {@link KeyValueStore}. */
    KEY_VALUE
}
