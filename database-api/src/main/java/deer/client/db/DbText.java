package deer.client.db;

import deer.client.core.Explanation;

/** I testi per l'interfaccia che più motori condividono, e il testo vuoto. */
public enum DbText implements Explanation.Code {
    NONE(""),
    USER("utente"),
    ROLE("ruolo"),
    ACCOUNT_LOCKED("Account bloccato"),
    PASSWORD_EXPIRED("Password scaduta"),
    PASSWORD_EXPIRED_HELP("Al prossimo accesso deve cambiare la password"),
    MATERIALIZED_VIEWS("Viste materializzate"),
    SEQUENCES("Sequenze"),
    TRIGGERS("Trigger"),
    EVENT_TRIGGERS("Trigger di evento"),
    SYNONYMS("Sinonimi"),
    XML_SCHEMAS("Raccolte di schemi XML"),
    TEXT_INDEXES("Indici di ricerca nel testo"),
    TEXT_CATALOGS("Cataloghi di ricerca nel testo"),
    TYPES("Tipi"),
    MACROS("Macro"),
    PACKAGES("Package"),
    JOBS("Job"),
    SQL_AGENT_JOBS("Job di SQL Server Agent"),
    DB_LINKS("Database link"),
    QUEUES("Code"),
    DICTIONARIES("Dizionari"),
    EVENTS("Eventi");

    private final String italian;

    DbText(String italian) {
        this.italian = italian;
    }

    /** Il motivo da dare all'interfaccia. */
    public Explanation text() {
        return Explanation.of(this);
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "db";
    }
}
