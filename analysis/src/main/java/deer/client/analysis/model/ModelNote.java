package deer.client.analysis.model;

import deer.client.core.Explanation;

/** I commenti del DDL di un modello. */
enum ModelNote implements Explanation.Code {
    HEADER("{0} · {1}"),
    UNNAMED("Modello");

    private final String italian;

    ModelNote(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "model";
    }
}
