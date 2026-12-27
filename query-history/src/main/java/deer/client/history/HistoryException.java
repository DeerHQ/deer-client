package deer.client.history;

import deer.client.core.Explained;
import deer.client.core.Explanation;
import java.sql.SQLException;

/** Un errore della cronologia con il suo motivo come dato. Il messaggio è quello italiano. */
public final class HistoryException extends SQLException implements Explained {
    private static final long serialVersionUID = 1L;

    private final transient Explanation explanation;

    HistoryException(Explanation explanation, Throwable cause) {
        super(explanation.message(), cause);
        this.explanation = explanation;
    }

    @Override
    public Explanation explanation() {
        return explanation;
    }
}
