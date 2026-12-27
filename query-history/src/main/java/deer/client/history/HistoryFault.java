package deer.client.history;

import deer.client.core.Explanation;

/** Perché la cronologia delle query non si apre. */
public enum HistoryFault implements Explanation.Code {
    CANNOT_CREATE("Impossibile creare {0}"),
    CANNOT_PROTECT("Impossibile proteggere la cronologia in {0}");

    private final String italian;

    HistoryFault(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "history";
    }
}
