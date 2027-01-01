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
    COMPATIBILITY("Il livello di compatibilità può cambiare i piani di esecuzione e il risultato di alcune "
            + "istruzioni. Confronta le query lente prima e dopo."),
    DROP_OFFLINE("Il database non è in linea: dopo l'eliminazione i suoi file restano sul server."),
    ADVANCED_OPTION("È un'opzione avanzata: «show advanced options» si accende per il tempo del cambio."),
    NO_CREATE("Manca il permesso CREATE ANY DATABASE."),
    NO_ALTER_DATABASE("Manca il permesso ALTER ANY DATABASE."),
    NO_ALTER_SETTINGS("Manca il permesso ALTER SETTINGS: i parametri del server non si modificano."),
    NO_SERVER_STATE("Manca il permesso VIEW SERVER STATE: le sessioni da chiudere non si vedono tutte.");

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
