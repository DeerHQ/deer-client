package deer.client.core;

import java.sql.SQLException;

/**
 * Un rifiuto del client detto come {@link SQLException}, con il suo motivo come dato. Il messaggio è
 * quello italiano; quelli del server e del driver non passano di qui.
 */
public class ExplainedSQLException extends SQLException implements Explained {
    private static final long serialVersionUID = 1L;

    private final transient Explanation explanation;

    public ExplainedSQLException(Explanation explanation) {
        this(explanation, null);
    }

    public ExplainedSQLException(Explanation explanation, Throwable cause) {
        super(explanation.message(), cause);
        this.explanation = explanation;
    }

    @Override
    public Explanation explanation() {
        return explanation;
    }
}
