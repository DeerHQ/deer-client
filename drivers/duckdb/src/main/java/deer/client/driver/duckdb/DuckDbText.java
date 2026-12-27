package deer.client.driver.duckdb;

import deer.client.core.Explanation;

/** I testi che il driver DuckDB dà all'interfaccia. */
enum DuckDbText implements Explanation.Code {
    CHECKPOINT("Scrive il log delle modifiche nel file del database. FORCE non aspetta le transazioni "
            + "aperte."),
    ANALYZE("Ricalcola le statistiche delle tabelle.");

    private final String italian;

    DuckDbText(String italian) {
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
        return "duckdbAdmin";
    }
}
