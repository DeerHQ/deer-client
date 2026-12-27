package deer.client.db;

import deer.client.core.Explained;
import deer.client.core.Explanation;

/** Un errore del database con il suo motivo come dato. Il messaggio è quello italiano. */
public class ExplainedDatabaseException extends DatabaseException implements Explained {
    private static final long serialVersionUID = 1L;

    private final transient Explanation explanation;

    public ExplainedDatabaseException(Explanation explanation) {
        this(explanation, null, 0, null);
    }

    public ExplainedDatabaseException(Explanation explanation, Throwable cause) {
        this(explanation, null, 0, cause);
    }

    public ExplainedDatabaseException(Explanation explanation, String sqlState, int vendorCode, Throwable cause) {
        super(explanation.message(), sqlState, vendorCode, cause);
        this.explanation = explanation;
    }

    @Override
    public Explanation explanation() {
        return explanation;
    }
}
