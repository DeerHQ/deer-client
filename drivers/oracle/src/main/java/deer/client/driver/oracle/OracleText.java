package deer.client.driver.oracle;

import deer.client.core.Explanation;

/** I testi che il driver Oracle dà all'interfaccia. */
enum OracleText implements Explanation.Code {
    ROLE_NOTE("Un utente nuovo riceve CREATE SESSION. I nomi si scrivono come sono: in maiuscolo, se non "
            + "vuoi doverli citare tra virgolette."),
    ACCOUNT_LOCKED_HELP("L'utente non può collegarsi"),
    GATHER("Raccoglie le statistiche dell'ottimizzatore. CASCADE le raccoglie anche per gli indici."),
    REBUILD("Ricostruisce l'indice. ONLINE (Enterprise Edition) non blocca le scritture."),
    SLOW_HOWTO("Le statistiche vengono dalla shared pool (V$SQL): le istruzioni uscite dalla cache non ci "
            + "sono più."),
    SLOW_PERMISSION("Serve il permesso di leggere V$SQL, per esempio con il ruolo SELECT_CATALOG_ROLE."),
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
