package deer.client.platform;

import deer.client.core.Explained;
import deer.client.core.Explanation;

/** Un errore dell'archivio delle credenziali con il suo motivo come dato. Il messaggio è quello italiano. */
public class ExplainedCredentialException extends CredentialException implements Explained {
    private static final long serialVersionUID = 1L;

    private final transient Explanation explanation;

    public ExplainedCredentialException(Explanation explanation) {
        this(explanation, null);
    }

    public ExplainedCredentialException(Explanation explanation, Throwable cause) {
        super(explanation.message(), cause);
        this.explanation = explanation;
    }

    @Override
    public Explanation explanation() {
        return explanation;
    }
}
