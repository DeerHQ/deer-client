package deer.client.analysis.keys;

import deer.client.core.Explanation;

/** Perché una chiave virtuale non si può dichiarare. */
public enum VirtualKeyProblem implements Explanation.Code {
    NO_TABLES("Servono la tabella e la tabella puntata"),
    COLUMN_COUNT("Le colonne e le colonne puntate devono essere tante quante");

    private final String italian;

    VirtualKeyProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "vkey";
    }
}
