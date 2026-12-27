package deer.client.driver.oracle;

import deer.client.core.Explanation;

/** Che cosa dicono i commenti del DDL di Oracle. */
enum OracleNote implements Explanation.Code {
    SCHEMA_IS_USER("In Oracle uno schema è un utente: crealo con CREATE USER {0} IDENTIFIED BY ... e i suoi "
            + "permessi."),
    QUEUE("Tipo: {0}, accodamento: {1}, prelievo: {2}");

    private final String italian;

    OracleNote(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "oracle";
    }
}
