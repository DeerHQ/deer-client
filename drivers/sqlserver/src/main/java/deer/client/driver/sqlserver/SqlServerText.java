package deer.client.driver.sqlserver;

import deer.client.core.Explanation;

/** I testi che il driver SQL Server dà all'interfaccia. */
enum SqlServerText implements Explanation.Code {
    ROLE_NOTE("Un utente nuovo ha un login del server con lo stesso nome. Togliere l'utente lascia il "
            + "login: si toglie a parte con DROP LOGIN."),
    CHECK_POLICY("Criteri delle password"),
    CHECK_POLICY_HELP("Applica i criteri delle password di Windows"),
    CHECK_EXPIRATION("Scadenza della password"),
    CHECK_EXPIRATION_HELP("Applica la scadenza delle password di Windows"),
    STATISTICS("Aggiorna le statistiche dell'ottimizzatore. Sul database intero usa sp_updatestats."),
    REBUILD("Ricostruisce gli indici. ONLINE = ON (edizioni Enterprise e Azure) non blocca la tabella."),
    REORGANIZE("Compatta e riordina le pagine foglia degli indici, sempre online."),
    CHECKTABLE("Controlla l'integrità delle pagine e delle strutture della tabella."),
    CHECKDB("Controlla l'integrità di tutto il database. Può durare a lungo."),
    UNUSED_INDEXES_HELP("Da sys.dm_db_index_usage_stats: i contatori ripartono a ogni riavvio del server e quando "
            + "il database si chiude. Serve il permesso VIEW SERVER STATE."),
    SLOW_HOWTO("Le statistiche vengono dalla cache dei piani (sys.dm_exec_query_stats) e si perdono al "
            + "riavvio. Per una storia che resta, accendi il Query Store: ALTER DATABASE CURRENT SET "
            + "QUERY_STORE = ON."),
    SLOW_PERMISSION("Serve il permesso VIEW SERVER STATE."),
    ROW_POLICIES("Regole sulle righe"),
    RULES_HELP("Si vede solo ciò che i permessi dell'utente lasciano vedere: un elenco vuoto non prova che non ci siano regole."),
    MASKED_COLUMNS("Colonne oscurate"),
    MASK_HELP("L'oscuramento non è una barriera completa: chi può scrivere query può dedurre alcuni valori."),
    UNMASK("Chi vede in chiaro"),
    UNMASK_HELP("Oltre a questi, vedono in chiaro gli amministratori del server (sysadmin)."),
    LABELS("Etichette di riservatezza"),
    AUDIT_SPECS("Specifiche di audit"),
    AUDIT_PERMISSION("Servono i permessi VIEW ANY DEFINITION o ALTER ANY SERVER AUDIT."),
    AUDIT_LOG("Registro di audit (file)"),
    AUDIT_COVERAGE("Contiene solo ciò che le specifiche di audit attive registrano, nei file ancora presenti: un elenco vuoto non vuol dire che non ci siano stati accessi. Serve il permesso CONTROL SERVER.");

    private final String italian;

    SqlServerText(String italian) {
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
        return "sqlserverAdmin";
    }
}
