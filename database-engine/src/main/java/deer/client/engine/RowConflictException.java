package deer.client.engine;

import deer.client.core.Explanation;
import deer.client.db.ExplainedDatabaseException;

/**
 * Le modifiche non sono partite perché una riga, da quando è stata letta, è cambiata o ha lasciato la chiave a
 * un'altra ({@link RowChecks}). Dopo il sì dell'utente si applicano senza controlli.
 */
public final class RowConflictException extends ExplainedDatabaseException {
    private static final long serialVersionUID = 1L;

    RowConflictException(Explanation explanation) {
        super(explanation);
    }
}
