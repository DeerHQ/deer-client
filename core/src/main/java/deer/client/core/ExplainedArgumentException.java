package deer.client.core;

/** Un valore rifiutato, con il motivo come dato. Il messaggio è quello italiano. */
public class ExplainedArgumentException extends IllegalArgumentException implements Explained {
    private static final long serialVersionUID = 1L;

    private final transient Explanation explanation;

    public ExplainedArgumentException(Explanation explanation) {
        this(explanation, null);
    }

    public ExplainedArgumentException(Explanation explanation, Throwable cause) {
        super(explanation.message(), cause);
        this.explanation = explanation;
    }

    @Override
    public Explanation explanation() {
        return explanation;
    }
}
