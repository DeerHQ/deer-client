package deer.client.driver.oracle;

import deer.client.core.Explanation;

/** I testi che il driver Oracle dà all'interfaccia. */
enum OracleText implements Explanation.Code {
    PLANS_HELP("Piani approvati (SQL Plan Management, DBMS_SPM): servono il privilegio ADMINISTER SQL MANAGEMENT OBJECT per modificarli, la lettura di DBA_SQL_PLAN_BASELINES e, per i piani in memoria, di V$SQL. Edizione e versione limitano alcune funzioni: controlla il manuale delle licenze."),
    SPACE_OBJECTS("Segmenti più grandi"),
    PROFILE_PACKAGE("Manca il permesso di eseguire DBMS_PROFILER."),
    PROFILE_TABLES("Mancano le tabelle del profilo (proftab.sql)."),
    HPROF_PACKAGE("Manca il permesso di eseguire DBMS_HPROF."),
    HPROF_TABLES("Mancano le tabelle del profilo delle chiamate."),
    UTPLSQL_MISSING("utPLSQL non è installato o non è visibile a questo utente."),
    DEBUG_CONNECT("Manca il privilegio DEBUG CONNECT SESSION."),
    DEBUG_PRIVILEGE("La routine è di un altro schema: serve il privilegio DEBUG sull'oggetto."),
    DEBUG_KEEP_SEQUENCES("I numeri presi dalle sequenze non tornano indietro."),
    DEBUG_KEEP_AUTONOMOUS("Le transazioni autonome e i COMMIT scritti nel codice restano."),
    DEBUG_KEEP_EXTERNAL("Posta, richieste di rete, code e pipe già partite restano."),
    DEBUG_KEEP_FILES("I file scritti sul server con UTL_FILE restano."),
    SPACE_TEMP("Spazio temporaneo in uso"),
    SPACE_UNDO("Undo in uso"),
    SPACE_RETENTION("Durata utile dell'undo"),
    SPACE_PERMISSION("Serve leggere le viste DBA e V$, per esempio con il ruolo SELECT_CATALOG_ROLE."),
    ROLE_NOTE("Un utente nuovo riceve CREATE SESSION. I nomi si scrivono come sono: in maiuscolo, se non "
            + "vuoi doverli citare tra virgolette."),
    PROFILES("Profili"),
    QUOTAS("Quote dei tablespace"),
    ROLE_MEMBERS("Membri dei ruoli"),
    PROXY_USERS("Collegamenti per conto di altri"),
    DBA_PERMISSION("Serve accesso alle viste di amministrazione (SELECT_CATALOG_ROLE): senza, l'elenco non si legge."),
    ACCOUNT_LOCKED_HELP("L'utente non può collegarsi"),
    GATHER("Raccoglie le statistiche dell'ottimizzatore. CASCADE le raccoglie anche per gli indici."),
    REBUILD("Ricostruisce l'indice. ONLINE (Enterprise Edition) non blocca le scritture."),
    INDEX_USAGE_HELP("Da DBA_INDEX_USAGE, che di norma campiona: un uso raro può non comparire. Le scansioni sono "
            + "gli accessi contati; la data è quella di creazione dell'indice. Serve SELECT_CATALOG_ROLE."),
    UNUSED_INDEXES_HELP("Indici senza accessi in DBA_INDEX_USAGE, che di norma campiona: un uso raro può non "
            + "comparire. Quelli unici o di un vincolo non si propongono. Serve SELECT_CATALOG_ROLE."),
    SLOW_HOWTO("Le statistiche vengono dalla shared pool (V$SQL): le istruzioni uscite dalla cache non ci "
            + "sono più."),
    HISTORY_NOTICE("La storia viene da AWR (DBA_HIST): richiede la licenza Oracle Diagnostics Pack e il permesso di leggere le viste."),
    SLOW_PERMISSION("Serve il permesso di leggere V$SQL, per esempio con il ruolo SELECT_CATALOG_ROLE."),
    NO_ALTER_SYSTEM("Manca il privilegio ALTER SYSTEM: i parametri non si modificano."),
    ROW_POLICIES("Regole sulle righe"),
    RULES_HELP("Si vede solo ciò che i permessi dell'utente lasciano vedere: un elenco vuoto non prova che non ci siano regole."),
    REDACTION("Colonne oscurate"),
    REDACTION_HELP("Serve il permesso di leggere REDACTION_COLUMNS. L'oscuramento non è una barriera completa: chi può scrivere query può dedurre alcuni valori."),
    EXEMPT("Esenti da regole e oscuramento"),
    CONTEXTS("Contesti applicativi"),
    AUDIT_POLICIES("Regole di audit attive"),
    FINE_AUDIT("Audit di dettaglio"),
    AUDIT_PERMISSION("Serve il ruolo AUDIT_VIEWER o SELECT_CATALOG_ROLE; l'audit di dettaglio dipende dall'edizione."),
    AUDIT_LOG("Registro di audit"),
    AUDIT_COVERAGE("Contiene solo ciò che le regole di audit attive registrano, per il periodo conservato: un elenco vuoto non vuol dire che non ci siano stati accessi. Serve il ruolo AUDIT_VIEWER."),
    HISTORY_LICENSED("AWR e ASH (richiedono il Diagnostics Pack)"),
    HISTORY_FREE("Statspack"),
    HISTORY_QUESTION("Questo database ha la licenza Oracle Diagnostics Pack? Serve per AWR, ASH e ADDM. Poterne "
            + "leggere le viste non vuol dire avere la licenza. Senza, si usa solo Statspack."),
    HISTORY_LICENSED_MISSING("Nessuna fotografia AWR da leggere. Serve il permesso sulle viste DBA_HIST, per "
            + "esempio con il ruolo SELECT_CATALOG_ROLE, e che il server raccolga le fotografie."),
    HISTORY_FREE_MISSING("Nessuna fotografia Statspack da leggere. Statspack va installato da chi amministra "
            + "(script spcreate.sql), serve il permesso di lettura sulle tabelle di PERFSTAT e almeno due "
            + "fotografie.");

    private final String italian;

    OracleText(String italian) {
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
        return "oracleAdmin";
    }
}
