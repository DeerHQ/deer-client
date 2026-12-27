package deer.client.driver.sqlite;

import deer.client.core.Explanation;

/** I testi che il driver SQLite dà all'interfaccia. */
enum SqliteText implements Explanation.Code {
    VACUUM("Ricostruisce il file del database e restituisce lo spazio libero. Blocca il database."),
    ANALYZE("Aggiorna le statistiche che il pianificatore usa."),
    REINDEX("Ricostruisce gli indici."),
    INTEGRITY("Controlla a fondo il file: pagine, indici e vincoli. Risponde «ok» se è sano."),
    QUICK("Come integrity_check, più veloce: non confronta gli indici con le tabelle."),
    OPTIMIZE("Lascia decidere a SQLite quali statistiche aggiornare.");

    private final String italian;

    SqliteText(String italian) {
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
        return "sqliteAdmin";
    }
}
