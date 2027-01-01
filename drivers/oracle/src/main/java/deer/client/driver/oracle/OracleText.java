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
    ROW_POLICIES("Regole sulle righe"),
    RULES_HELP("Si vede solo ciò che i permessi dell'utente lasciano vedere: un elenco vuoto non prova che non ci siano regole."),
    REDACTION("Colonne oscurate"),
    REDACTION_HELP("Serve il permesso di leggere REDACTION_COLUMNS. L'oscuramento non è una barriera completa: chi può scrivere query può dedurre alcuni valori."),
    EXEMPT("Esenti da regole e oscuramento"),
    CONTEXTS("Contesti applicativi"),
    AUDIT_POLICIES("Regole di audit attive"),
    FINE_AUDIT("Audit di dettaglio"),
    AUDIT_PERMISSION("Serve il ruolo AUDIT_VIEWER o SELECT_CATALOG_ROLE; l'audit di dettaglio dipende dall'edizione."),
    AUDIT_LOG("Registro di audit"),
    AUDIT_COVERAGE("Contiene solo ciò che le regole di audit attive registrano, per il periodo conservato: un elenco vuoto non vuol dire che non ci siano stati accessi. Serve il ruolo AUDIT_VIEWER.");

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
