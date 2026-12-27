package deer.client.analysis.growth;

import deer.client.core.Explanation;

/** Perché il file locale della crescita non si apre. */
public enum GrowthProblem implements Explanation.Code {
    NO_DATA_FOLDER("Cartella dati non disponibile: {0}");

    private final String italian;

    GrowthProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "growth";
    }
}
