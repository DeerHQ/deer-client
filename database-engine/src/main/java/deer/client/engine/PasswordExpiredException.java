package deer.client.engine;

import deer.client.db.DatabaseException;

/**
 * Il server ha rifiutato l'accesso perché la password è scaduta e va
 * cambiata. Lo riconosce il plugin del motore
 * ({@link deer.client.db.DatabasePlugin#passwordExpired}); se il plugin sa
 * cambiarla, {@link ConnectionFactory#changeExpiredPassword} lo fa.
 */
public final class PasswordExpiredException extends DatabaseException {
    private static final long serialVersionUID = 1L;
    private final boolean changeable;

    /**
     * @param cause l'errore del server
     * @param changeable vero se il plugin sa cambiare la password scaduta
     */
    public PasswordExpiredException(DatabaseException cause, boolean changeable) {
        super(cause.getMessage(), cause.sqlState(), cause.vendorCode(), cause);
        this.changeable = changeable;
    }

    /** Vero se il plugin sa cambiare la password da qui. */
    public boolean changeable() {
        return changeable;
    }

    /**
     * La password scaduta dentro un errore, anche avvolto.
     *
     * @param error l'errore
     * @return l'eccezione, o {@code null}
     */
    public static PasswordExpiredException find(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof PasswordExpiredException p) {
                return p;
            }
            if (t.getCause() == t) {
                return null;
            }
        }
        return null;
    }
}
