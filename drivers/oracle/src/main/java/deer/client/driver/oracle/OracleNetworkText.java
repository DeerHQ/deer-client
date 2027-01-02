package deer.client.driver.oracle;

import deer.client.core.Explanation;

/** Testi di oracleNetwork. */
enum OracleNetworkText implements Explanation.Code {
    PANEL("Listener e servizi"),
    LISTENER("Indirizzi del listener"),
    SERVICES("Servizi attivi"),
    PERMISSION("Servono le viste V$ (SELECT_CATALOG_ROLE).");

    private final String italian;

    OracleNetworkText(String italian) {
        this.italian = italian;
    }

    Explanation text() {
        return Explanation.of(this);
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "oracleNetwork";
    }
}
