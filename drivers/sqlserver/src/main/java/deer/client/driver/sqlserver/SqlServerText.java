package deer.client.driver.sqlserver;

import deer.client.core.Explanation;

/** I testi che il driver SQL Server dà all'interfaccia. */
enum SqlServerText implements Explanation.Code {
    RESTORE_MANAGED("In questo servizio gestito i comandi di ripristino non si possono usare."),
    SPACE_OBJECTS("Oggetti più grandi"),
    SPACE_LOG_WAIT("Log delle transazioni"),
    SPACE_LOG_HELP("wait_reason è il motivo per cui il log non si libera; la riga mostra la transazione aperta più vecchia. Con ACTIVE_TRANSACTION è lei a impedirlo. Serve VIEW SERVER STATE."),
    SPACE_VLF("Parti interne del log"),
    SPACE_TEMP("Database temporaneo"),
    SPACE_PERMISSION("Serve il permesso VIEW SERVER STATE."),
    ROLE_NOTE("Un utente nuovo ha un login del server con lo stesso nome. Togliere l'utente lascia il "
            + "login: si toglie a parte con DROP LOGIN."),
    LOGINS("Accessi del server"),
    ORPHANS("Utenti senza accesso"),
    ROLE_MEMBERS("Membri dei ruoli"),
    OWNED_SCHEMAS("Schemi posseduti"),
    METADATA_PERMISSION("Senza il permesso di vedere i metadati il server mostra solo una parte: l'elenco può essere incompleto."),
    CHECK_POLICY("Criteri delle password"),
    CHECK_POLICY_HELP("Applica i criteri delle password di Windows"),
    CHECK_EXPIRATION("Scadenza della password"),
    CHECK_EXPIRATION_HELP("Applica la scadenza delle password di Windows"),
    STATISTICS("Aggiorna le statistiche dell'ottimizzatore. Sul database intero usa sp_updatestats."),
    REBUILD("Ricostruisce gli indici. ONLINE = ON (edizioni Enterprise e Azure) non blocca la tabella."),
    REORGANIZE("Compatta e riordina le pagine foglia degli indici, sempre online."),
    CHECKTABLE("Controlla l'integrità delle pagine e delle strutture della tabella."),
    CHECKDB("Controlla l'integrità di tutto il database. Può durare a lungo."),
    INDEX_USAGE_HELP("Da sys.dm_db_index_usage_stats: i contatori ripartono a ogni riavvio del server. Serve il "
            + "permesso VIEW SERVER STATE."),
    UNUSED_INDEXES_HELP("Da sys.dm_db_index_usage_stats: i contatori ripartono a ogni riavvio del server e quando "
            + "il database si chiude. Serve il permesso VIEW SERVER STATE."),
    SLOW_HOWTO("Le statistiche vengono dalla cache dei piani (sys.dm_exec_query_stats) e si perdono al "
            + "riavvio. Per una storia che resta, accendi il Query Store: ALTER DATABASE CURRENT SET "
            + "QUERY_STORE = ON."),
    HISTORY_NOTICE("La storia viene da Query Store: dev'essere acceso sul database e serve VIEW DATABASE STATE."),
    SLOW_PERMISSION("Serve il permesso VIEW SERVER STATE."),
    BACKUP_UNAVAILABLE("Questo servizio non consente il backup con BACKUP: le copie le gestisce il fornitore."),
    BACKUP_NO_FULL("Manca un backup completo da cui partire: fai prima un backup completo, non di sola copia."),
    BACKUP_NO_LOG("Il database usa il modello di recupero SIMPLE: il backup del log non è possibile."),
    BACKUP_NO_PART("Scegli il file o il gruppo di file."),
    BACKUP_NO_DESTINATION("Indica il database e dove scrivere il backup."),
    BACKUP_NO_COMPRESSION("Questa edizione del server non comprime i backup."),
    BACKUP_COPY_ONLY("Un backup di sola copia non può essere differenziale."),
    DEADLOCK_NOT_A_REPORT("Il testo non è un rapporto di deadlock, o è rovinato."),
    DEADLOCK_OFFLINE("Senza connessione il nome non si può leggere."),
    DEADLOCK_NOT_FOUND("L'oggetto non esiste più, o i permessi non lasciano vederne il nome."),
    DEADLOCK_PERMISSION("Serve il permesso VIEW SERVER STATE (o VIEW SERVER PERFORMANCE STATE). Alcuni servizi "
            + "gestiti non conservano la sessione di eventi da cui si legge."),
    PLANS_HELP("I piani vengono dal Query Store, che deve essere acceso: ALTER DATABASE CURRENT SET QUERY_STORE = "
            + "ON. Per leggerlo serve VIEW DATABASE STATE, per fissare un piano ALTER sul database. Il motivo per cui "
            + "un piano non si applica compare dopo che la query è girata di nuovo."),
    PLANS_AUTO("Con la correzione automatica accesa il server, quando vede un piano peggiorato rispetto a uno "
            + "precedente, fissa da sé quello precedente, misura l'effetto e toglie il vincolo se non migliora. "
            + "Richiede il Query Store e un'edizione che la comprende (Enterprise, Developer o Azure)."),
    COMPATIBILITY("Il livello di compatibilità può cambiare i piani di esecuzione e il risultato di alcune "
            + "istruzioni. Confronta le query lente prima e dopo."),
    DROP_OFFLINE("Il database non è in linea: dopo l'eliminazione i suoi file restano sul server."),
    ADVANCED_OPTION("È un'opzione avanzata: «show advanced options» si accende per il tempo del cambio."),
    NO_CREATE("Manca il permesso CREATE ANY DATABASE."),
    NO_ALTER_DATABASE("Manca il permesso ALTER ANY DATABASE."),
    NO_ALTER_SETTINGS("Manca il permesso ALTER SETTINGS: i parametri del server non si modificano."),
    NO_SERVER_STATE("Manca il permesso VIEW SERVER STATE: le sessioni da chiudere non si vedono tutte."),
    EVENTS_PERMISSION("Servono i permessi VIEW SERVER STATE e ALTER ANY EVENT SESSION."),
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
    AUDIT_COVERAGE("Contiene solo ciò che le specifiche di audit attive registrano, nei file ancora presenti: un elenco vuoto non vuol dire che non ci siano stati accessi. Serve il permesso CONTROL SERVER."),
    KEYS_STATE_UNKNOWN("Stato e certificato della cifratura non si leggono per intero: serve il permesso "
            + "VIEW SERVER STATE."),
    KEYS_MASTER_UNKNOWN("Chiavi e certificati di master non si leggono con questo utente."),
    KEYS_BACKUPS_UNKNOWN("La cronologia dei backup in msdb non si legge: non è noto quali certificati servono "
            + "ai backup."),
    PROTECT_TYPE("Questo tipo di colonna non si cifra dall'applicazione."),
    PROTECT_COLUMN("La colonna non esiste, è già cifrata, è calcolata o è un'identità."),
    PROTECT_DEPENDS("La colonna ha un indice, un vincolo, un valore predefinito o statistiche: vanno tolti prima."),
    PROTECT_TABLE("Serve una chiave primaria; con trigger sulla tabella la colonna non si cifra."),
    PROTECT_VERIFY("La copia cifrata non coincide con l'originale: non è stato cambiato nulla."),
    PROTECT_CANCELLED("Cifratura annullata: non è stato cambiato nulla."),
    PROTECT_KEYSTORE("Il file di chiavi non si apre o non si scrive: controlla percorso e password."),
    KEYS_NEED_NAME("Scrivi il nome."),
    KEYS_NEED_PASSWORD("Scrivi la password."),
    KEYS_NEED_SUBJECT("Scrivi il soggetto del certificato."),
    KEYS_BAD_DATE("La scadenza si scrive come aaaa-mm-gg."),
    KEYS_NEED_FILES("Scrivi i percorsi dei file sul server."),
    NO_FULL_TEXT("Il componente per la ricerca nel testo non è installato su questo server."),
    NO_TEXT_KEY("La tabella non ha una chiave adatta: serve un indice univoco su una sola colonna NOT NULL, "
            + "senza filtro."),
    NO_TEXT_COLUMN("La tabella non ha colonne di testo, XML o documenti binari."),
    NEEDS_NEW_VERSION("Serve una versione del server più recente."),
    NO_SUCH_COLUMN("La tabella non ha colonne di questo tipo."),
    NEEDS_CLUSTERED_KEY("Serve una chiave primaria clustered."),
    NEEDS_PRIMARY_XML("Serve prima un indice XML primario."),
    FIREWALL_BLOCKED("Le regole di rete del server rifiutano l'indirizzo {0}. Per consentirlo, da un indirizzo "
            + "ammesso esegui nel database master, dopo averlo controllato: {1}");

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
