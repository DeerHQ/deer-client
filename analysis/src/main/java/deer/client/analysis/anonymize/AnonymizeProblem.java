package deer.client.analysis.anonymize;

import deer.client.core.Explanation;

/** Perché un sottoinsieme non si legge o una copia anonimizzata non si scrive. */
public enum AnonymizeProblem implements Explanation.Code {
    FILTER_NOT_CONDITION("Il filtro dev'essere una condizione, senza punto e virgola: {0}"),
    TOO_MANY_ROWS("Il sottoinsieme supera {0} righe: restringi il filtro o il limite delle righe figlie"),
    READ_CANCELLED("Lettura del sottoinsieme annullata"),
    NO_READABLE_COLUMNS("La tabella {0} non ha colonne leggibili"),
    COPY_CANCELLED("Copia annullata"),
    EMAIL_UNAVAILABLE("Non si può generare un indirizzo finto distinto che entri nella colonna");

    private final String italian;

    AnonymizeProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "anonymize";
    }
}
