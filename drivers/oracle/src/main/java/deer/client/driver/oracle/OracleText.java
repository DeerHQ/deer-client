package deer.client.driver.oracle;

import deer.client.core.Explanation;

/** I testi che il driver Oracle dà all'interfaccia. */
enum OracleText implements Explanation.Code {
    SPACE_OBJECTS("Segmenti più grandi"),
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
    SLOW_HOWTO("Le statistiche vengono dalla shared pool (V$SQL): le istruzioni uscite dalla cache non ci "
            + "sono più."),
    HISTORY_NOTICE("La storia viene da AWR (DBA_HIST): richiede la licenza Oracle Diagnostics Pack e il permesso di leggere le viste."),
    SLOW_PERMISSION("Serve il permesso di leggere V$SQL, per esempio con il ruolo SELECT_CATALOG_ROLE."),
    NO_ALTER_SYSTEM("Manca il privilegio ALTER SYSTEM: i parametri non si modificano.");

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
