package deer.client.driver.oracle;

import deer.client.core.Explanation;

/** Testi di oracleEdition. */
enum OracleEditionText implements Explanation.Code {
    PANEL("Edizioni"),
    TREE("Albero delle edizioni"),
    CURRENT("Edizione corrente"),
    OBJECTS("Oggetti propri o ereditati"),
    DIFFERENCES("Differenze di codice dal genitore"),
    PERMISSION("Servono i privilegi sulle edizioni (CREATE ANY EDITION, DROP ANY EDITION, ALTER DATABASE) e le viste ALL_/DBA_."),
    CREATE("Nuova edizione figlia"),
    CREATE_NOTE("Gli oggetti sono ereditati dal genitore finché non si compilano nella figlia."),
    NAME("Nome"),
    USER("Utente"),
    DROP("Elimina l'edizione"),
    DROP_NOTE("Con CASCADE si perdono tutte le versioni degli oggetti compilate in questa edizione (vedi «Oggetti propri o ereditati»)."),
    DEFAULT("Rendi predefinita"),
    DEFAULT_NOTE("Le nuove sessioni, comprese quelle dell'applicazione, useranno questa edizione."),
    GRANT("Concedi l'uso"),
    GRANT_NOTE("L'utente potrà usare questa edizione."),
    ENABLE("Abilita le edizioni a un utente"),
    ENABLE_NOTE("Non si torna indietro: un utente abilitato alle edizioni non si può più disabilitare."),
    SESSION("Script per usarla"),
    SESSION_NOTE("Lo script cambia l'edizione della scheda in cui lo esegui."),
    VIEW("Script per una vista di edizione"),
    TRIGGER("Script per un trigger fra edizioni"),
    TEMPLATE_NOTE("La vista e il trigger nascono nell'edizione corrente della scheda; il corpo del trigger è da scrivere."),
    VIEW_NAME("Nome della vista"),
    TABLE("Tabella"),
    COLUMNS("Colonne"),
    TRIGGER_NAME("Nome del trigger"),
    COMPARE("Script di confronto del codice"),
    COMPARE_NOTE("La query elenca le righe di codice diverse fra l'edizione scelta e l'altra."),
    OTHER("Altra edizione");

    private final String italian;

    OracleEditionText(String italian) {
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
        return "oracleEdition";
    }
}
