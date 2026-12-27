package deer.client.driver.h2;

import deer.client.core.Explanation;

/** I testi che il driver H2 dà all'interfaccia. */
enum H2Text implements Explanation.Code {
    CHECKPOINT("Scrive su disco le modifiche confermate. SYNC aspetta anche la sincronizzazione del file."),
    ANALYZE("Aggiorna la selettività delle colonne.");

    private final String italian;

    H2Text(String italian) {
        this.italian = italian;
    }

    /** Il motivo da dare all'interfaccia. */
    Explanation text() {
        return Explanation.of(this);
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "h2Admin";
    }
}
