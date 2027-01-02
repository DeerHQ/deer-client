package deer.client.driver.oracle;

import deer.client.core.Explanation;

/** Testi di oracleRedef. */
enum OracleRedefText implements Explanation.Code {
    PANEL("Riorganizzazione in linea"),
    TABLES("Tabelle"),
    JOBS("Lavori in corso"),
    ERRORS("Errori sugli oggetti copiati"),
    PERMISSION("Servono EXECUTE su DBMS_REDEFINITION e le viste DBA_ (SELECT_CATALOG_ROLE)."),
    START("Avvia la riorganizzazione"),
    START_NOTE("Richiede l'edizione Enterprise (o Free); partizioni e compressione possono richiedere opzioni a pagamento e si usano solo se le scrivi. Prima si controllano i requisiti; poi si crea la tabella provvisoria, si copiano i dati e gli oggetti dipendenti. Serve spazio per una seconda copia."),
    SYNC("Sincronizza"),
    SYNC_NOTE("Porta nella tabella provvisoria le modifiche fatte finora e accorcia il blocco finale."),
    FINISH("Completa"),
    FINISH_NOTE("La tabella si blocca brevemente e le due si scambiano; poi la provvisoria, con la vecchia struttura, si elimina."),
    FINISH_ANYWAY("Completa nonostante gli errori"),
    ABORT("Annulla"),
    ABORT_NOTE("Si annulla la riorganizzazione e si elimina la tabella provvisoria; la tabella originale resta com'era."),
    TABLESPACE("Tablespace (vuoto: lo stesso)"),
    COLUMNS("Colonne in ordine (vuoto: tutte)"),
    PARTITIONS("Clausola PARTITION BY (vuota: nessuna)"),
    COMPRESS("Compressione, per esempio COMPRESS (vuoto: nessuna)"),
    UNSUPPORTED("La tabella ha colonne LONG o BFILE, che la ridefinizione non supporta."),
    STANDARD("L'edizione Standard non ha la ridefinizione in linea."),
    HAS_ERRORS("Ci sono errori su oggetti copiati: guardali, o completa nonostante gli errori."),
    BAD_NAME("Nome non valido: niente apici, punti e virgola o a capo.");

    private final String italian;

    OracleRedefText(String italian) {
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
        return "oracleRedef";
    }
}
