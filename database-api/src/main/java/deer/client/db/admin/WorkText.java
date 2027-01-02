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
    //+
    ;

    private final String italian;

    WorkText(String italian) {
        this.italian = italian;
    }

    /** Il testo da mostrare. */
    public Explanation text() {
        return Explanation.of(this);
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
