package deer.client.db.nosql;

import deer.client.core.Explained;
import deer.client.core.Explanation;
import deer.client.db.DatabaseException;
import deer.client.db.DbProblem;

/** Una scrittura chiesta a una connessione in sola lettura: non è arrivata al server. */
public final class NoSqlReadOnlyException extends DatabaseException implements Explained {
    private static final long serialVersionUID = 1L;

    private final transient Explanation explanation;

    public NoSqlReadOnlyException(String what) {
        this(Explanation.of(DbProblem.NOSQL_READ_ONLY, what));
    }

    private NoSqlReadOnlyException(Explanation explanation) {
        super(explanation.message());
        this.explanation = explanation;
    }

    @Override
    public Explanation explanation() {
        return explanation;
    }
}
