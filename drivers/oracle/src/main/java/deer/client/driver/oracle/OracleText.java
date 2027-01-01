package deer.client.driver.oracle;

import deer.client.core.Explanation;

/** I testi che il driver Oracle dà all'interfaccia. */
enum OracleText implements Explanation.Code {
    ROLE_NOTE("Un utente nuovo riceve CREATE SESSION. I nomi si scrivono come sono: in maiuscolo, se non "
            + "vuoi doverli citare tra virgolette."),
    ACCOUNT_LOCKED_HELP("L'utente non può collegarsi"),
    GATHER("Raccoglie le statistiche dell'ottimizzatore. CASCADE le raccoglie anche per gli indici."),
    REBUILD("Ricostruisce l'indice. ONLINE (Enterprise Edition) non blocca le scritture."),
    INDEX_USAGE_HELP("Da DBA_INDEX_USAGE, che di norma campiona: un uso raro può non comparire. Le scansioni sono "
            + "gli accessi contati; la data è quella di creazione dell'indice. Serve SELECT_CATALOG_ROLE."),
    UNUSED_INDEXES_HELP("Indici senza accessi in DBA_INDEX_USAGE, che di norma campiona: un uso raro può non "
            + "comparire. Quelli unici o di un vincolo non si propongono. Serve SELECT_CATALOG_ROLE."),
    SLOW_HOWTO("Le statistiche vengono dalla shared pool (V$SQL): le istruzioni uscite dalla cache non ci "
            + "sono più."),
    SLOW_PERMISSION("Serve il permesso di leggere V$SQL, per esempio con il ruolo SELECT_CATALOG_ROLE.");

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
