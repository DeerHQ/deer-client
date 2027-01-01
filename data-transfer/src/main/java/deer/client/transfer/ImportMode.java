package deer.client.transfer;

/** Che cosa si fa delle righe del file rispetto a quelle già nella tabella, riconosciute per chiave. */
public enum ImportMode {
    /** Inserisce tutte le righe. */
    INSERT,
    /** Aggiorna quelle presenti, ignora le nuove. */
    UPDATE,
    /** Inserisce le nuove e aggiorna le presenti. */
    UPSERT,
    /** Inserisce le nuove e salta le presenti. */
    SKIP;

    /** Vero se le righe nuove si scrivono. */
    public boolean inserts() {
        return this != UPDATE;
    }

    /** Vero se le righe cambiate si scrivono. */
    public boolean updates() {
        return this == UPDATE || this == UPSERT;
    }
}
