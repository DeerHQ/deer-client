package deer.client.engine;

import deer.client.core.Explanation;

/** I commenti degli script che portano una parte a essere come l'altra, e della cronologia. */
enum ScriptNote implements Explanation.Code {
    MIGRATION("Script di migrazione generato da Deer Client per {0}.\n"
            + "Porta lo schema di destinazione a essere come quello di origine: leggilo prima di eseguirlo."),
    SAME_SCHEMAS("Gli schemi sono uguali: non c'è niente da cambiare."),
    DROP_KEYS_AND_INDEXES("Chiavi esterne e indici da togliere"),
    DROP_TABLES("Tabelle da togliere"),
    NEW_TABLES("Tabelle nuove"),
    TABLE("Tabella «{0}»"),
    NEW_FOREIGN_KEYS("Chiavi esterne nuove"),
    DATA_SYNC("Sincronizzazione dei dati generata da Deer Client per {0}: rende «{1}» uguale alla parte "
            + "sinistra.\n"
            + "Righe da togliere: {2}, da aggiornare: {3}, da inserire: {4}."),
    PARTIAL("ATTENZIONE: le differenze erano più di quelle tenute dal confronto ({0}): lo script è "
            + "parziale. Ripeti il confronto dopo averlo eseguito."),
    SAME_DATA("Le due parti sono uguali: non c'è niente da cambiare."),
    SAME_COMPARED("Nessuna differenza nelle colonne confrontate: non c'è niente da cambiare."),
    NOT_COMPARED_LEFT("Colonne non confrontate, solo a sinistra ({0}): {1}"),
    NOT_COMPARED_RIGHT("Colonne non confrontate, solo a destra ({0}): {1}"),
    COMPUTED("Colonne calcolate dal database, che lo script non scrive ({0}): {1}"),
    COMPUTED_ONLY("ATTENZIONE: {0} righe differiscono solo in queste colonne, e lo script non le può rendere "
            + "uguali: la formula, o ciò che usa, è diversa nelle due parti."),
    DECIMALS_CUT("ATTENZIONE: {0} valori hanno più decimali di secondo di quanti ne tiene la colonna di destra: lo "
            + "script li tronca, senza arrotondare."),
    AMBIGUOUS_COLUMNS("Script non scritto: queste colonne differiscono solo per le maiuscole e non si sa quale "
            + "corrisponda a quale: {0}. Confronta due query che le chiamano con nomi diversi."),
    KEY_ONLY("In comune c'è solo la chiave: si è confrontata solo la presenza delle righe."),
    ROWS("{0} righe"),
    TABLE_CYCLE("ATTENZIONE: queste tabelle si riferiscono fra loro in cerchio e nessun ordine va bene: {0}. "
            + "Disattiva o rinvia i vincoli prima di eseguire."),
    TABLE_SELF("ATTENZIONE: queste tabelle si riferiscono a se stesse: le righe seguono la chiave, non "
            + "l'ordine dei riferimenti: {0}."),
    TABLE_DELETES("Righe da togliere, prima dalle tabelle figlie"),
    TABLE_CHANGES("Righe da aggiornare e da inserire, prima nelle tabelle padri"),
    TABLE_LEFT_OUT("ATTENZIONE: tabelle scelte senza script, perché non confrontabili o non lette: {0}");

    private final String italian;

    ScriptNote(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "script";
    }
}
