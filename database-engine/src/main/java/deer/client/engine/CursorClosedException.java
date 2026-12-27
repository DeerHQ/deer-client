package deer.client.engine;

import deer.client.core.Explained;
import deer.client.core.Explanation;
import deer.client.db.DatabaseException;

/**
 * Il cursore di un risultato non c'è più: un'altra istruzione sulla stessa
 * connessione lo ha chiuso, chi lo mostrava lo ha lasciato, o la connessione
 * si è riaperta. Le righe già lette restano valide; per averne altre la
 * query va rieseguita.
 */
public final class CursorClosedException extends DatabaseException implements Explained {
    private static final long serialVersionUID = 1L;

    public CursorClosedException() {
        super(EngineProblem.CURSOR_CLOSED.italian());
    }

    @Override
    public Explanation explanation() {
        return Explanation.of(EngineProblem.CURSOR_CLOSED);
    }
}
