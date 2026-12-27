package deer.client.core;

import java.security.GeneralSecurityException;

/** Un certificato o una chiave rifiutati, con il motivo come dato. Il messaggio è quello italiano. */
public class ExplainedSecurityException extends GeneralSecurityException implements Explained {
    private static final long serialVersionUID = 1L;

    private final transient Explanation explanation;

    public ExplainedSecurityException(Explanation explanation) {
        super(explanation.message());
        this.explanation = explanation;
    }

    @Override
    public Explanation explanation() {
        return explanation;
    }
}
