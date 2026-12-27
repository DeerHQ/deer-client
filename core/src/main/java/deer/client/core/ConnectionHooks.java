package deer.client.core;

/**
 * I comandi della shell di una connessione: prima di aprirla, dopo averla
 * chiusa, e quello che dà la password. Si eseguono solo se approvati
 * dall'utente (vedi {@link ConnectionCommand}).
 *
 * @param beforeConnect eseguito prima di aprire la connessione
 * @param afterDisconnect eseguito dopo averla chiusa
 * @param credentialCommand il suo standard output è la password; mai scritto nei log né su disco
 */
public record ConnectionHooks(ConnectionCommand beforeConnect, ConnectionCommand afterDisconnect,
        ConnectionCommand credentialCommand) {
    /** Nessun comando. */
    public static final ConnectionHooks NONE = new ConnectionHooks(null, null, null);

    public ConnectionHooks {
        beforeConnect = beforeConnect == null ? ConnectionCommand.NONE : beforeConnect;
        afterDisconnect = afterDisconnect == null ? ConnectionCommand.NONE : afterDisconnect;
        credentialCommand = credentialCommand == null ? ConnectionCommand.NONE : credentialCommand;
    }

    /** Vero se c'è almeno un comando. */
    public boolean any() {
        return beforeConnect.present() || afterDisconnect.present() || credentialCommand.present();
    }

    /** Il comando di un uso. */
    public ConnectionCommand get(ConnectionCommand.Kind kind) {
        return switch (kind) {
            case BEFORE_CONNECT -> beforeConnect;
            case AFTER_DISCONNECT -> afterDisconnect;
            case PASSWORD -> credentialCommand;
        };
    }
}
