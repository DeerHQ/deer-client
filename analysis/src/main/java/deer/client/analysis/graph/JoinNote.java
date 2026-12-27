package deer.client.analysis.graph;

import deer.client.core.Explanation;

/** I commenti delle query che uniscono le tabelle. */
enum JoinNote implements Explanation.Code {
    VIRTUAL_KEY("chiave virtuale");

    private final String italian;

    JoinNote(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "join";
    }
}
