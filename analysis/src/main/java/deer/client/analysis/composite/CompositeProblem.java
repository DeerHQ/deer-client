package deer.client.analysis.composite;

import deer.client.core.Explanation;

/** Perché un'attività composta non si salva. */
public enum CompositeProblem implements Explanation.Code {
    /** Un'altra attività composta ha già quel nome. */
    NAME_TAKEN("Un'attività composta «{0}» c'è già: scegli un altro nome.");

    private final String italian;

    CompositeProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "composite";
    }
}
