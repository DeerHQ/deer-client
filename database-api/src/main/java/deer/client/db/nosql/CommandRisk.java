package deer.client.db.nosql;

/** Quanto rischia un comando scritto nella console. */
public enum CommandRisk {
    /** Legge soltanto: si esegue subito. */
    READ,
    /** Scrive dati: si mostra e si conferma. */
    WRITE,
    /**
     * Cancella tutto, spegne il server o ne cambia la configurazione: si
     * blocca finché l'utente non conferma due volte, la seconda scrivendo il
     * nome del comando.
     */
    DANGEROUS
}
