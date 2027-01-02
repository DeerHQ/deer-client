package deer.client.db.admin;

import deer.client.core.Explanation;

/** Testi delle finestre di risorse, ASM, APEX e aggiornamento di versione. */
public enum WorkText implements Explanation.Code {
    PERMISSION("Mancano i permessi sulle viste di sistema, o il componente del server non è installato."),
    RESOURCES("Risorse e carichi"),
    PLANS("Piani"),
    LIMITS("Limiti"),
    GROUPS("Gruppi"),
    POOLS("Pool di risorse"),
    ASSIGNMENTS("Regole di assegnazione"),
    USAGE("Consumo e attese"),
    SESSIONS("Sessioni assegnate"),
    WINDOWS("Finestre orarie"),
    SERVICES("Servizi"),
    STATE("Stato e classificazione"),
    STARVED("Attenzione: un gruppo può restare senza risorse."),
    ACTIVATE("Attiva il piano"),
    EDITION_NOTE("Richiede l'edizione Enterprise. Vale per tutto il server."),
    CHANGE_LIMIT("Cambia il limite"),
    UNDO("Comando inverso"),
    UNDO_NOTE("Apre nell'editor il comando che riporta il valore di adesso."),
    NEW_GROUP("Nuovo gruppo"),
    NEW_POOL("Nuovo pool"),
    ASSIGN_USER("Assegna un utente"),
    MAPPING_NOTE("Vale per le sessioni dell'utente scelto."),
    NEW_SERVICE("Nuovo servizio"),
    SERVICE_NOTE("Chi si collega con questo servizio ne è colpito."),
    START("Avvia"),
    STOP("Ferma"),
    DELETE("Elimina"),
    DISABLE("Disattiva il governor"),
    GOVERNOR_NOTE("Vale per tutto il server; può richiedere l'edizione Enterprise."),
    NAME("Nome"),
    PLAN("Piano o pool"),
    USER("Utente"),
    LIMIT("CPU massima (percentuale)"),
    ASM("Gruppi di dischi ASM"),
    DISK_GROUPS("Gruppo di dischi"),
    DISKS("Dischi"),
    FILES("File e alias"),
    REBALANCE("Ribilanciamento"),
    NO_MARGIN("Lo spazio non basta per assorbire un guasto: il gruppo è senza margine."),
    NOT_IN_GROUP("Il disco non fa parte di un gruppo."),
    DISK_IN_USE("Il disco non è libero."),
    ADD_DISK("Aggiungi al gruppo"),
    DROP_DISK("Rimuovi il disco"),
    REBALANCE_POWER("Potenza del ribilanciamento"),
    POWER("Potenza"),
    NEW_DISK_GROUP("Nuovo gruppo di dischi"),
    DISK_PATH("Percorso del disco"),
    ASM_NOTE("Modifica l'archiviazione dell'istanza ASM e avvia un ribilanciamento. Serve un collegamento all'istanza ASM con il ruolo adatto."),
    APEX("APEX e servizi REST"),
    WORKSPACES("Workspace"),
    APPLICATIONS("Applicazioni"),
    PAGES("Pagine"),
    REST_SCHEMAS("Schemi REST"),
    MODULES("Moduli REST"),
    HANDLERS("Gestori"),
    REST_ROLES("Ruoli REST"),
    SEARCH_CODE("Cerca nel codice"),
    TEXT("Testo"),
    EXPORT_ONE("Esporta in un file solo"),
    EXPORT_SPLIT("Esporta in più file"),
    PAGE_CODE("SQL della pagina"),
    APEX_NOTE("Apre nell'editor la query da eseguire."),
    REST_SCRIPT("Script del modulo"),
    PUBLISH("Pubblica"),
    UNPUBLISH("Ritira"),
    CHANGE_HANDLER("Cambia il sorgente del gestore"),
    UPGRADE("Aggiornamento di versione"),
    UPGRADE_TARGET("Verso la {0}"),
    OPEN_LINE("Apri il codice alla riga"),
    NO_LINE("La segnalazione non riguarda una riga di codice."),
    NEW_PLAN("Nuovo piano"),
    DROP_PLAN("Inverso: elimina il piano"),
    DROP_GROUP("Inverso: elimina il gruppo"),
    NAMES("Nomi (separati da virgole)"),
    BULK_LIMIT("Cambia il limite in blocco"),
    BULK_ASSIGN("Assegna più utenti"),
    DROP_MAPPING("Togli la regola"),
    TRY_USER("Prova per un utente"),
    TRY_NOTE("Apre nell'editor la prova in sola lettura: non attiva niente."),
    RECREATE_SERVICE("Inverso: ricrea il servizio"),
    RECREATE("Inverso: ricrea"),
    CLASSIFIERS("Funzioni di classificazione"),
    NEW_CLASSIFIER("Nuova funzione di classificazione"),
    ACTIVATE_CLASSIFIER("Attiva la funzione"),
    FAIL_GROUPS("Gruppi di guasto"),
    FAIL_GROUP("Gruppo di guasto (facoltativo)"),
    NO_ASM("ASM non è in uso su questo server"),
    DISK_PATHS("Percorsi dei dischi (separati da virgole)"),
    REDUNDANCY("Ridondanza: EXTERNAL, NORMAL o HIGH (vuoto: NORMAL)"),
    MOUNT("Monta"),
    DISMOUNT("Smonta"),
    SET_ATTRIBUTE("Imposta un attributo"),
    ATTRIBUTE("Attributo"),
    DROP_DISK_GROUP("Elimina il gruppo"),
    APEX_WORKSPACES("Workspace APEX"),
    APEX_APPLICATIONS("Applicazioni APEX"),
    APEX_PAGES("Pagine APEX"),
    TEMPLATES("Modelli"),
    APEX_PERMISSION("Per APEX serve APEX_ADMINISTRATOR_ROLE o un workspace assegnato allo schema; per i servizi REST lo schema deve essere abilitato a ORDS."),
    SAVE_ONE("Salva l'esportazione…"),
    SAVE_SPLIT("Salva in più file…"),
    SAVE_SCRIPT("Salva lo script…"),
    TRY_REST("Prova l'indirizzo…"),
    OPEN_SOURCE("Apri l'oggetto alla riga"),
    PARTITION_DETAILS("Partizioni"),
    SPACE_DETAILS("Spazio"),
    //+
    ;

    private final String italian;

    WorkText(String italian) {
        this.italian = italian;
    }

    /** Il testo da mostrare, con i suoi valori. */
    public Explanation text(Object... values) {
        return Explanation.of(this, values);
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "work";
    }
}
