package deer.client.driver.mysql;

import deer.client.core.Explanation;

/** I testi che il driver MySQL e MariaDB dà all'interfaccia. */
enum MySqlText implements Explanation.Code {
    ROLE_NOTE("Un account è utente@host: «%» vale per ogni host. Il limite di connessioni 0 vuol dire "
            + "nessun limite."),
    ACCOUNT_LOCKED_HELP("L'account non può collegarsi"),
    OPTIMIZE("Ricostruisce la tabella e recupera lo spazio; con InnoDB equivale a ricrearla."),
    ANALYZE("Aggiorna la distribuzione delle chiavi."),
    CHECK("Controlla la tabella e i suoi indici."),
    REPAIR("Ripara una tabella MyISAM, ARCHIVE o CSV danneggiata. Non vale per InnoDB."),
    SCHEMA_OFF("performance_schema è spento."),
    SCHEMA_HOWTO("Accendi performance_schema = ON nel file di configurazione del server e riavvialo: le "
            + "statistiche per digest si raccolgono da lì."),
    SCHEMA_PERMISSION("Serve il permesso SELECT su performance_schema."),
    MYSQLDUMP("mysqldump: copia SQL del database"),
    MYSQL("mysql: esegue il file SQL nel database"),
    MARIADB_DUMP("mariadb-dump: copia SQL del database"),
    MARIADB("mariadb: esegue il file SQL nel database"),
    INDEX_USAGE_HELP("Da performance_schema: le scansioni sono righe lette attraverso l'indice, dall'avvio del "
            + "server. Ricerche e aggiornamenti per indice non si distinguono."),
    UNUSED_INDEXES_HELP("Dallo schema sys (sys.schema_unused_indexes), che legge performance_schema: le letture "
            + "contano dall'avvio del server. Servono performance_schema acceso e il permesso SELECT su "
            + "sys."),
    SOURCE_NO_DATABASE("Non so in quale database sta «{0}»: non lo tocco."),
    SOURCE_UNREADABLE("Il testo non comincia con un CREATE {0} che riesco a leggere, senza commenti eseguibili "
            + "nell'intestazione: non tocco nulla."),
    SOURCE_OTHER_DATABASE("Il testo nomina il database «{0}», ma l'oggetto sta in «{1}»: non tocco nulla."),
    SOURCE_OTHER_NAME("Il testo crea «{0}», ma la pagina è di «{1}»: non tocco nulla. Per un oggetto nuovo "
            + "apri il testo nell'editor SQL."),
    SOURCE_NO_ORIGINAL("Non riesco a leggere la definizione attuale di «{0}» (permessi?): senza una copia da "
            + "rimettere non la tolgo.");

    private final String italian;

    MySqlText(String italian) {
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
        return "mysqlAdmin";
    }
}
