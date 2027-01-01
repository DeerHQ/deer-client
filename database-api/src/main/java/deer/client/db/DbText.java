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
    EVENTS("Eventi"),
    DIRECTORIES("Directory"),
    PUBLIC_SYNONYMS("Sinonimi pubblici"),
    MVIEW_LOGS("Log delle viste materializzate"),
    REFRESH_GROUPS("Gruppi di aggiornamento"),
    DATABASE_TRIGGERS("Trigger di database"),
    PARTITION_FUNCTIONS("Funzioni di partizione"),
    PARTITION_SCHEMES("Schemi di partizione"),
    LINKED_SERVERS("Server collegati"),
    ASSEMBLIES("Assembly"),
    KEYS("Chiavi"),
    CERTIFICATES("Certificati"),
    NEW_DB_LINK("Nuovo database link"),
    NEW_LINKED_SERVER("Nuovo server collegato"),
    MAP_LOGIN("Associa un accesso"),
    NEW_DIRECTORY("Nuova directory"),
    NEW_MVIEW("Nuova vista materializzata"),
    TEST_LINK("Prova il collegamento"),
    REFRESH_COMPLETE("Aggiorna adesso, completo"),
    REFRESH_FAST("Aggiorna adesso, veloce"),
    FIELD_NAME("Nome"),
    FIELD_USER("Utente remoto"),
    FIELD_PASSWORD("Password"),
    FIELD_ADDRESS("Indirizzo del server"),
    FIELD_PUBLIC("Pubblico"),
    FIELD_PATH("Percorso sul server"),
    FIELD_QUERY("Query"),
    FIELD_METHOD("Metodo di aggiornamento"),
    FIELD_BUILD("Primo riempimento"),
    FIELD_PROVIDER("Provider (vuoto: quello del server)"),
    FIELD_LOCAL_LOGIN("Accesso locale (vuoto: tutti)");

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
