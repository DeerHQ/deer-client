package deer.client.core;

import java.io.IOException;

/** Un errore di lettura o di scrittura con il suo motivo come dato. Il messaggio è quello italiano. */
public class ExplainedIOException extends IOException implements Explained {
    private static final long serialVersionUID = 1L;

    private final transient Explanation explanation;

    public ExplainedIOException(Explanation explanation) {
        this(explanation, null);
    }

    public ExplainedIOException(Explanation explanation, Throwable cause) {
        super(explanation.message(), cause);
        this.explanation = explanation;
    }

    @Override
    public Explanation explanation() {
        return explanation;
    }
}
