package deer.client.core;

/** Un'operazione che non si può fare nello stato in cui si è, con il motivo come dato. */
public class ExplainedStateException extends IllegalStateException implements Explained {
    private static final long serialVersionUID = 1L;

    private final transient Explanation explanation;

    public ExplainedStateException(Explanation explanation) {
        super(explanation.message());
        this.explanation = explanation;
    }

    @Override
    public Explanation explanation() {
        return explanation;
    }
}
