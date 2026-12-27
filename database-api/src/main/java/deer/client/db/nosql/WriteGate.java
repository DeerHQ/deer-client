package deer.client.db.nosql;

/**
 * Che cosa fare prima di eseguire un comando non SQL: la regola è una sola
 * per i documenti e per le chiavi, così l'interfaccia non la ripete.
 */
public final class WriteGate {
    private WriteGate() {}

    /** La decisione. */
    public enum Decision {
        /** Legge soltanto: si esegue. */
        RUN,
        /** Scrive: si mostra il comando e si chiede conferma una volta. */
        CONFIRM,
        /** Pericoloso: due conferme, la seconda scrivendo il nome del comando. */
        CONFIRM_TWICE,
        /** Scrive su una connessione in sola lettura: non si esegue. */
        REFUSE
    }

    public static Decision decide(CommandRisk risk, boolean readOnly) {
        return switch (risk) {
            case READ -> Decision.RUN;
            case WRITE -> readOnly ? Decision.REFUSE : Decision.CONFIRM;
            case DANGEROUS -> readOnly ? Decision.REFUSE : Decision.CONFIRM_TWICE;
        };
    }

    /** Per un comando di documenti: scrive o legge. */
    public static Decision decide(DocumentCommand command, boolean readOnly) {
        return decide(command.writes() ? CommandRisk.WRITE : CommandRisk.READ, readOnly);
    }

    /**
     * La seconda conferma di un comando pericoloso: vale solo se l'utente ha
     * riscritto il nome del comando (senza badare a maiuscole e spazi).
     */
    public static boolean secondConfirmation(String commandName, String typed) {
        return typed != null && !commandName.isBlank() && typed.strip().equalsIgnoreCase(commandName.strip());
    }
}
