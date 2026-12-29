package deer.client.driver.postgresql;

import deer.client.core.Explanation;

/** Gli errori e gli avvisi di PostgreSQL; quelli delle importazioni sono in {@link PgImportProblem}. */
enum PgProblem implements Explanation.Code {
    NO_PLAN("EXPLAIN non ha restituito un piano."),
    UNREADABLE_PLAN("Il piano non si legge: {0}"),
    BAD_EXPIRY("La scadenza va scritta AAAA-MM-GG: {0}"),
    PARTITION_BOUNDS("Scrivi i limiti della partizione, per esempio FOR VALUES FROM (1) TO (100) "
            + "oppure DEFAULT."),
    NO_PUBLICATION("Scegli almeno una pubblicazione."),
    PLACEHOLDERS("La query ha dei segnaposto ($1, $2…) al posto dei valori: non si può eseguire "
            + "per misurarla. Metti dei valori veri e riprova."),
    NO_HYPOTHETICAL_INDEX("hypopg non ha creato l'indice ipotetico."),
    SOURCE_OTHER("Il testo deve cominciare con CREATE MATERIALIZED VIEW {0}: non tocco nulla. Per una vista nuova "
            + "apri il testo nell'editor SQL."),
    SOURCE_NO_ORIGINAL("Non riesco a leggere la definizione attuale di «{0}» (permessi?): senza una copia da "
            + "rimettere non la tolgo."),
    NUMERIC_SCALE_REDUCTION("Ridurre la scala di «{0}» può arrotondare i valori esistenti.");

    private final String italian;

    PgProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "postgresql";
    }
}
