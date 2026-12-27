package deer.client.engine;

import deer.client.core.Explanation;
import deer.client.db.DatabaseException;
import java.util.Optional;

/**
 * L'apertura di una connessione si è fermata perché l'utente l'ha annullata:
 * non è un errore da mostrare come tale.
 */
public final class ConnectCancelledException extends DatabaseException {
    private static final long serialVersionUID = 1L;

    private final transient Explanation warning;

    /**
     * @param message il messaggio, per il log
     */
    public ConnectCancelledException(String message) {
        this(message, null);
    }

    ConnectCancelledException(String message, Explanation warning) {
        super(message);
        this.warning = warning;
    }

    /**
     * Che cosa dire comunque all'utente: una query d'avvio può avere già
     * scritto.
     *
     * @param error l'errore, anche avvolto
     * @return l'avviso, se l'annullamento ne ha uno
     */
    public static Optional<Explanation> warning(Throwable error) {
        for (Throwable t = error; t != null && t.getCause() != t; t = t.getCause()) {
            if (t instanceof ConnectCancelledException c) {
                return Optional.ofNullable(c.warning);
            }
        }
        return Optional.empty();
    }

    /**
     * Vero se l'errore, o una sua causa, è un annullamento.
     *
     * @param error l'errore, anche avvolto in una {@code CompletionException}
     * @return vero per un annullamento
     */
    public static boolean is(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof ConnectCancelledException) {
                return true;
            }
            if (t.getCause() == t) {
                return false;
            }
        }
        return false;
    }
}
