package deer.client.updater;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;

/**
 * Un aggiornamento rifiutato o non raggiungibile: firma non valida, pacchetto
 * diverso da quello dichiarato, indirizzo non https, versione più vecchia.
 */
public final class UpdateException extends ExplainedIOException {
    private static final long serialVersionUID = 1L;

    public UpdateException(Explanation explanation) {
        super(explanation);
    }

    public UpdateException(Explanation explanation, Throwable cause) {
        super(explanation, cause);
    }
}
