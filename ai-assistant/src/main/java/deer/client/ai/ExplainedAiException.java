package deer.client.ai;

import deer.client.core.Explained;
import deer.client.core.Explanation;
import java.io.Serial;

/** Un errore dell'assistente con il suo motivo come dato. Il messaggio è quello italiano. */
public final class ExplainedAiException extends AiException implements Explained {
    @Serial
    private static final long serialVersionUID = 1L;

    private final transient Explanation explanation;

    public ExplainedAiException(Explanation explanation) {
        this(explanation, null);
    }

    public ExplainedAiException(Explanation explanation, Throwable cause) {
        super(explanation.message(), cause);
        this.explanation = explanation;
    }

    @Override
    public Explanation explanation() {
        return explanation;
    }
}
