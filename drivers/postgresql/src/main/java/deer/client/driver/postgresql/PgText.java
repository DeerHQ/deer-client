package deer.client.driver.postgresql;

import deer.client.core.Explanation;

/** I testi che il driver PostgreSQL dà all'interfaccia. */
enum PgText implements Explanation.Code {
    DEBUG_EXTENSION("L'estensione pldbgapi non è creata in questo database."),
    DEBUG_PACKAGE("Sul server non c'è il componente pldebugger (pacchetto postgresql-NN-pldebugger)."),
    DEBUG_PRELOAD("Il server non carica plugin_debugger: va aggiunto a shared_preload_libraries e il server riavviato."),
    DEBUG_LANGUAGE("Si fa il debug solo delle routine PL/pgSQL."),
    DEBUG_PERMISSION("Serve essere superutente o proprietario della routine."),
    DEBUG_KEEP_SEQUENCES("I valori presi dalle sequenze restano consumati."),
    DEBUG_KEEP_EXTERNAL("Chiamate fuori dal database (dblink, tabelle esterne, programmi, rete) restano fatte."),
    DEBUG_KEEP_FILES("I file scritti sul server (COPY TO, lo_export) restano scritti."),
    DEBUG_KEEP_LOG("I messaggi già scritti nel log del server restano."),
    ROLE_NOTE("La password diventa un verificatore SCRAM-SHA-256 calcolato sul client: il server non la "
            + "riceve in chiaro."),
    ROLE_MEMBERS("Membri dei ruoli"),
    SUPERUSER("Superutente"),
    SUPERUSER_HELP("Supera ogni controllo dei permessi"),
    CREATEDB("Crea database"),
    CREATEDB_HELP("Può creare database"),
    CREATEROLE("Crea ruoli"),
    CREATEROLE_HELP("Può creare, modificare e togliere ruoli"),
    INHERIT("Eredita i privilegi"),
    INHERIT_HELP("Ha i privilegi dei ruoli di cui è membro"),
    REPLICATION("Replica"),
    REPLICATION_HELP("Può avviare la replica in streaming e i backup"),
    BYPASSRLS("Ignora la sicurezza di riga"),
    BYPASSRLS_HELP("Non è soggetto alle policy di riga"),
    VACUUM("Recupera lo spazio delle righe morte. FULL riscrive la tabella e la blocca finché non "
            + "finisce; ANALYZE aggiorna anche le statistiche."),
    ANALYZE("Aggiorna le statistiche che il pianificatore usa per scegliere i piani."),
    REINDEX("Ricostruisce gli indici. Senza CONCURRENTLY blocca le scritture sulla tabella."),
    CLUSTER("Riordina la tabella secondo l'indice scelto con CLUSTER in precedenza. Blocca la tabella."),
    EXTENSIONS("Estensioni"),
    PUBLICATIONS("Pubblicazioni"),
    PUBLICATIONS_HELP("Le pubblicazioni servono alla replica logica: il server vuole wal_level = logical."),
    SUBSCRIPTIONS("Sottoscrizioni"),
    SUBSCRIPTIONS_HELP("Leggere le sottoscrizioni può richiedere un superutente o il ruolo pg_read_all_settings."),
    TABLESPACES("Tablespace"),
    DEFAULT_PRIVILEGES("Privilegi predefiniti"),
    DEFAULT_PRIVILEGES_HELP("Si cambiano con ALTER DEFAULT PRIVILEGES."),
    INDEX_USAGE_HELP("Da pg_stat_user_indexes. PostgreSQL non distingue le ricerche dalle scansioni e non conta "
            + "gli aggiornamenti di ogni indice; le letture alla tabella sono righe."),
    UNUSED_INDEXES_HELP("Da pg_stat_user_indexes: le letture contano dall'ultimo azzeramento delle statistiche "
            + "(pg_stat_reset) e solo su questo server, non sulle repliche. Gli indici unici e quelli "
            + "delle chiavi primarie non si propongono."),
    STATEMENTS_MISSING("L'estensione pg_stat_statements non è installata in questo database."),
    STATEMENTS_HOWTO("Per accenderla: aggiungi pg_stat_statements a shared_preload_libraries in "
            + "postgresql.conf, riavvia il server, poi esegui CREATE EXTENSION pg_stat_statements; in "
            + "questo database. Servono PostgreSQL 13 o successivo per i tempi di esecuzione."),
    STATEMENTS_PERMISSION("Per vedere le query di tutti gli utenti serve il ruolo pg_read_all_stats."),
    PG_DUMP("pg_dump: copia SQL del database"),
    PG_DUMP_TOO_OLD("pg_dump {0} è precedente al server PostgreSQL {1}. "
            + "In «Cartella degli strumenti» indica la cartella di pg_dump {2}."),
    PSQL("psql: esegue il file SQL nel database"),
    PG_RESTORE("pg_restore: ripristina l'archivio nel database");

    private final String italian;

    PgText(String italian) {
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
        return "postgresAdmin";
    }
}
