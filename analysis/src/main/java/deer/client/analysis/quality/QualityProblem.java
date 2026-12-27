package deer.client.analysis.quality;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;

/** Perché una regola, un insieme o il loro file non va bene. */
public enum QualityProblem implements Explanation.Code {
    NO_ID("La regola non ha un id"),
    NO_QUERY("Scrivi la query che deve dare zero righe"),
    NO_TABLE("Scrivi la tabella"),
    NO_COLUMN("Scrivi la colonna"),
    NO_BOUND("Scrivi il minimo, il massimo o tutti e due"),
    MIN_NOT_A_NUMBER("Il minimo non è un numero: {0}"),
    MAX_NOT_A_NUMBER("Il massimo non è un numero: {0}"),
    MIN_OVER_MAX("Il minimo {0} supera il massimo {1}"),
    NO_PATTERN("Scrivi l'espressione regolare"),
    BAD_PATTERN("Espressione regolare non valida: {0}"),
    NO_REFERENCE("Scrivi la tabella e la colonna riferite"),
    HOURS_OUT_OF_RANGE("Le ore vanno da 1 a {0}, non {1}"),
    SET_NO_NAME("L'insieme di regole non ha un nome"),
    SET_NO_CONNECTION("L'insieme «{0}» non dice quale connessione controlla"),
    DUPLICATE_ID("Due regole di «{0}» hanno lo stesso id: {1}"),
    NOT_RULES("non è un file di regole leggibile"),
    EMPTY_FILE("il file è vuoto");

    private final String italian;

    QualityProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "quality";
    }

    ExplainedArgumentException refuse(Object... args) {
        return new ExplainedArgumentException(Explanation.of(this, args));
    }
}
