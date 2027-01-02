package deer.client.driver.oracle;

import deer.client.core.Explanation;

/** I testi delle viste e delle azioni sull'istanza Oracle. */
enum OracleInstanceText implements Explanation.Code {
    REPLICAS("Standby e ritardi"),
    REPLICAS_HELP("I ritardi di invio (transport lag) e di applicazione (apply lag) si leggono sullo standby. "
            + "Aprire uno standby in lettura mentre applica i redo richiede Active Data Guard, un'opzione a pagamento: "
            + "l'app non la attiva."),
    DESTINATIONS("Destinazioni di archivio"),
    GROUPS("Gruppi di redo"),
    MEMBERS("Membri di redo"),
    SWITCHES("Cambi di log"),
    ARCHIVE("Modalità di archivio"),
    CONTROL_FILES("File di controllo"),
    RECOVERY("Area di recupero"),
    PDBS("Database collegabili"),
    USE_PDB("Usa in un editor"),
    USE_PDB_NOTE("Cambia il database collegabile della sola sessione dell'editor in cui si esegue."),
    PERMISSION("Serve il permesso di leggere le viste V$, per esempio collegandosi come SYSDBA o con il ruolo "
            + "SELECT_CATALOG_ROLE."),
    DEST_ERROR("La destinazione {0} ha un errore: {1}"),
    SWITCH("Forza un cambio di log"),
    SWITCH_NOTE("Tocca l'intera istanza: il gruppo corrente si chiude e si passa al successivo. Non si torna "
            + "indietro, ma non si perdono dati."),
    ADD_GROUP("Aggiungi un gruppo…"),
    ADD_GROUP_NOTE("Crea nuovi file di redo sul server. Si annulla eliminando il gruppo quando è inattivo."),
    GROUP_NUMBER("Numero del gruppo (facoltativo)"),
    GROUP_FILES("File sul server, separati da virgola"),
    GROUP_SIZE("Dimensione in MB"),
    DROP_GROUP("Elimina il gruppo"),
    DROP_GROUP_NOTE("Il gruppo esce dal database: per riaverlo va aggiunto di nuovo. I file restano sul disco."),
    GROUP_IN_USE("Il gruppo è {0}: si elimina solo un gruppo INACTIVE o UNUSED. Forza un cambio di log e aspetta "
            + "che torni inattivo."),
    ADD_MEMBER("Aggiungi un membro…"),
    ADD_MEMBER_NOTE("Aggiunge una copia del gruppo scelto. Si annulla eliminando il membro."),
    MEMBER_FILE("File sul server"),
    DROP_MEMBER("Elimina il membro"),
    DROP_MEMBER_NOTE("Il gruppo resta con una copia in meno. Il file resta sul disco."),
    LAST_MEMBER("È l'unico membro del gruppo: senza, il gruppo non esisterebbe più. Elimina il gruppo."),
    OPEN("Apri"),
    OPEN_NOTE("Il database collegabile torna raggiungibile. Si annulla chiudendolo."),
    ALREADY_OPEN("È già aperto."),
    CLOSE("Chiudi"),
    CLOSE_NOTE("Le sessioni del database collegabile (colonna SESSIONS) vengono interrotte e le loro transazioni "
            + "annullate. Si può riaprire."),
    NOT_OPEN("È già chiuso."),
    CREATE("Nuovo database collegabile…"),
    CREATE_NOTE("Quanti database collegabili si possono creare dipende da versione e licenza di Oracle: "
            + "controlla la tua prima di eseguire. Si annulla eliminandolo."),
    CLONE("Clona…"),
    CLONE_NOTE("Copia il database scelto. La licenza di Oracle limita il numero di database collegabili. Si annulla "
            + "eliminando la copia."),
    NEW_NAME("Nome del nuovo database"),
    ADMIN_USER("Utente amministratore"),
    ADMIN_PASSWORD("Password dell'amministratore"),
    CONVERT_FROM("Cartella dei file di origine (vuoto con Oracle Managed Files)"),
    CONVERT_TO("Cartella dei file del nuovo database"),
    DROP("Elimina…"),
    DROP_NOTE("Elimina il database collegabile con i suoi file di dati. NON si torna indietro."),
    DROP_OPEN("Per eliminarlo va prima chiuso."),
    NAME_NEEDED("Scrivi un nome."),
    PASSWORD_NEEDED("Scrivi utente e password dell'amministratore, senza virgolette doppie."),
    SIZE_NEEDED("Scrivi i file e una dimensione in MB.");

    private final String italian;

    OracleInstanceText(String italian) {
        this.italian = italian;
    }

    Explanation text() {
        return Explanation.of(this);
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "oracleInstance";
    }
}
