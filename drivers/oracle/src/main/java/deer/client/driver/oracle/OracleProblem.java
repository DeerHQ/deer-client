package deer.client.driver.oracle;

import deer.client.core.Explanation;

/** Gli errori di Oracle; quelli di un tnsnames.ora sono in {@link TnsProblem}. */
enum OracleProblem implements Explanation.Code {
    NO_RENAME("Oracle non rinomina utenti e ruoli: creane uno nuovo."),
    QUOTE_IN_PASSWORD("Una password di Oracle non può contenere le virgolette doppie."),
    LONG_BINARY("Un binario di {0} byte non sta in un letterale di Oracle, che si ferma a 2000."),
    NO_COLUMN_REVOKE("Oracle non revoca una sola colonna: revoca il privilegio sulla tabella e riconcedi le colonne che restano."),
    BAD_LIMIT("Limite non valido: «{0}»."),
    INDEX_REQUIRED("ALTER INDEX … REBUILD vuole un indice."),
    BAD_SESSION_ID("Identificatore di sessione Oracle non valido: {0} (atteso sid,serial#)"),
    SOURCE_NO_ORIGINAL("Non riesco a leggere la definizione attuale di «{0}» (permessi?): senza una copia da "
            + "rimettere non la tolgo."),
    SOURCE_OTHER("Il testo deve cominciare con CREATE MATERIALIZED VIEW {0}: non tocco nulla. Per una vista nuova "
            + "apri il testo nell'editor SQL."),
    NO_MEASURE("Su Oracle il piano misurato si chiede solo per le query che leggono."),
    NO_MEASURE_GRANT("Il piano misurato vuole SELECT su V_$SESSION e V_$SQL_PLAN_STATISTICS_ALL (per esempio con "
            + "SELECT_CATALOG_ROLE): chiedilo all'amministratore. Il piano stimato resta disponibile."),
    NO_TRIAL_INDEX("Si può provare come invisibile solo un indice ordinario, non unico, su colonne di una tabella."),
    NO_PLAN("Oracle non ha dato un piano per questa istruzione.");

    private final String italian;

    OracleProblem(String italian) {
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
