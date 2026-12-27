package deer.client.engine;

import deer.client.core.Explained;
import deer.client.core.Explanation;
import deer.client.db.DatabaseException;
import deer.client.sql.StatementKind;

/**
 * L'istruzione non è partita perché chiede una conferma: è distruttiva, o la
 * connessione è in un ambiente protetto. Si riesegue con
 * {@link ExecutionOptions#confirm()} dopo il sì dell'utente.
 */
public final class ConfirmationRequiredException extends DatabaseException implements Explained {
    private static final long serialVersionUID = 1L;
    private final StatementKind kind;

    private final transient Explanation explanation;

    public ConfirmationRequiredException(Explanation explanation, StatementKind kind) {
        super(explanation.message());
        this.explanation = explanation;
        this.kind = kind;
    }

    @Override
    public Explanation explanation() {
        return explanation;
    }

    public StatementKind kind() {
        return kind;
    }
}
