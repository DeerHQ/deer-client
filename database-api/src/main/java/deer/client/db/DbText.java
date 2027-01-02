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
    INDEX_INVISIBLE("Rendi invisibile l'indice"),
    INDEX_VISIBLE("Rendi visibile l'indice"),
    REBUILD_UNUSABLE("Ricostruisci gli indici inutilizzabili"),
    NEW_TABLE_STORAGE("Nuova tabella con opzioni di memorizzazione"),
    NEW_PARTITIONED_TABLE("Nuova tabella partizionata"),
    NEW_COMPUTED_COLUMN("Nuova colonna calcolata"),
    IDENTITY_COLUMN("Colonna ad aumento automatico"),
    TABLE_STORAGE("Spazio e compressione"),
    NEW_INDEX_OPTIONS("Nuovo indice con opzioni"),
    SPLIT_PARTITION("Dividi la partizione"),
    MERGE_PARTITIONS("Unisci con un'altra partizione"),
    MOVE_PARTITION("Sposta la partizione"),
    TRUNCATE_PARTITION("Svuota la partizione"),
    RENAME_PARTITION("Rinomina la partizione"),
    EXCHANGE_PARTITION("Scambia con una tabella"),
    SLIDING_WINDOW("Finestra scorrevole"),
    FIELD_COLUMNS("Colonne e vincoli"),
    FIELD_TABLE_KIND("Tipo di tabella"),
    FIELD_TABLESPACE("Tablespace (vuoto: predefinito)"),
    FIELD_COMPRESSION("Compressione"),
    FIELD_LOB_COLUMN("Colonna LOB (facoltativa)"),
    FIELD_LOB_TABLESPACE("Tablespace dei LOB"),
    FIELD_LOB_COMPRESSION("Compressione dei LOB"),
    FIELD_PAID_OPTION("Ho la licenza per le opzioni a pagamento"),
    FIELD_PARTITION_METHOD("Metodo di partizionamento"),
    FIELD_PARTITION_KEY("Colonna di partizionamento"),
    FIELD_SUBPARTITION_METHOD("Sottopartizioni (-: nessuna)"),
    FIELD_SUBPARTITION_KEY("Colonna delle sottopartizioni"),
    FIELD_SUBPARTITIONS("Sottopartizioni: numero o modello"),
    FIELD_PARTITIONS("Partizioni, separate da virgole"),
    FIELD_TYPE("Tipo (facoltativo)"),
    FIELD_EXPRESSION("Formula"),
    FIELD_EXISTING_COLUMN("La colonna esiste già"),
    FIELD_START("Inizio"),
    FIELD_STEP("Passo"),
    FIELD_INDEX_COLUMNS("Colonne o espressioni"),
    FIELD_INDEX_TYPE("Tipo di indice"),
    FIELD_REVERSE("A chiave inversa"),
    FIELD_PREFIX_COMPRESSION("Colonne di prefisso da comprimere"),
    FIELD_INVISIBLE("Invisibile"),
    FIELD_LOCAL_INDEX("Partizionato come la tabella"),
    FIELD_LEAVE_INDEXES("Non aggiornare gli indici (restano inutilizzabili)"),
    FIELD_BOUNDARY("Limite o valori"),
    FIELD_FIRST_PARTITION("Nome della prima partizione"),
    FIELD_SECOND_PARTITION("Nome della seconda partizione"),
    FIELD_OTHER_PARTITION("Altra partizione"),
    FIELD_TARGET_TABLE("Tabella di scambio"),
    FIELD_NEW_PARTITION("Nome del periodo nuovo"),
    FIELD_OLD_PARTITION("Partizione più vecchia da staccare"),
    FIELD_ARCHIVE_TABLE("Tabella di archivio"),
    DROP_PARTITION_FUNCTION("Elimina la funzione di partizione"),
    DROP_PARTITION_SCHEME("Elimina lo schema di partizione"),
    REBUILD_PARTITION("Ricostruisci gli indici della partizione"),
    NEW_PARTITION_FUNCTION("Nuova funzione di partizione"),
    NEW_PARTITION_SCHEME("Nuovo schema di partizione"),
    FIELD_FILEGROUP("Gruppo di file"),
    FIELD_LOB_FILEGROUP("Gruppo di file dei LOB"),
    FIELD_FILEGROUPS("Gruppi di file, separati da virgole (vuoto: PRIMARY)"),
    FIELD_PARTITION_SCHEME("Schema di partizione"),
    FIELD_PARTITION_FUNCTION("Funzione di partizione"),
    FIELD_KEY_TYPE("Tipo di dato"),
    FIELD_RANGE_SIDE("Il confine appartiene alla partizione"),
    FIELD_PERSISTED("Salvata su disco"),
    FIELD_INCLUDE("Colonne incluse"),
    FIELD_FILTER("Condizione del filtro"),
    FIELD_NEW_BOUNDARY("Confine nuovo, in formato ISO"),
    FIELD_OLD_BOUNDARY("Confine più vecchio da togliere, in formato ISO"),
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
