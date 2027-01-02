package deer.client.driver.oracle;

import deer.client.core.Explanation;

/** Testi di oracleRestore. */
enum OracleRestoreText implements Explanation.Code {
    FILE_NOTE("Il file va fuori linea durante il ripristino; il resto del database resta aperto. Non si perdono dati. Lo script si apre nell'editor."),
    PANEL("Ripristino a un istante"),
    POINTS("Punti di ripristino"),
    FLASHBACK("Flashback Database"),
    COVERAGE("Fin dove si torna"),
    TIMELINE("Linea del tempo e backup"),
    TABLESPACES("Tablespace"),
    PDBS("Database collegabili"),
    DATAFILES("File di dati"),
    PERMISSION("Servono le viste V$ (SELECT_CATALOG_ROLE)."),
    CREATE_NORMAL("Nuovo punto"),
    CREATE_GUARANTEED("Nuovo punto garantito"),
    CREATE_NOTE("Un punto normale invecchia con i log di flashback."),
    GUARANTEED_NOTE("Richiede l'edizione adatta. Occupa spazio finché non si elimina: se l'area di recupero si riempie, il database si ferma."),
    DROP("Elimina il punto"),
    DROP_NOTE("Dopo l'eliminazione non si torna più a quel punto."),
    POINT_NAME("Nome del punto"),
    TO_POINT("Script fino al punto"),
    TO_TIME("Script a un istante"),
    TO_SCN("Script a un SCN"),
    DUPLICATE("Script per un duplicato"),
    TABLESPACE("Script per il tablespace"),
    PDB("Script per il database collegabile"),
    DATAFILE("Script per il file"),
    LOSS_NOTE("Tutte le modifiche successive al punto scelto vanno perse nella destinazione. Lo script si apre nell'editor, oppure si avvia con RMAN dopo la conferma. Richiede SYSDBA."),
    SAFE_NOTE("Il database originale non si tocca. Serve un'istanza ausiliaria avviata in NOMOUNT. Lo script si apre nell'editor."),
    TIME("Istante (AAAA-MM-GG HH:MI:SS)"),
    SCN("SCN"),
    NEW_NAME("Nome del duplicato"),
    FOLDER("Cartella dei file del duplicato"),
    AUX_ALIAS("Alias dell'istanza ausiliaria (con wallet)"),
    AUXILIARY("Cartella ausiliaria sul server"),
    BAD_TIME("Scrivi l'istante come 2026-01-31 14:30:00."),
    BAD_VALUE("Manca un valore, o contiene apici o a capo."),
    NOT_COVERED("Istante non coperto: i backup completi partono da {0} e il redo arriva a {1}."),
    NO_BACKUP("Non c'è alcun backup completo registrato: nessuno script."),
    MISSING_LOGS("Mancano {0} log archiviati, cancellati senza backup: oltre quel buco non si arriva."),
    SCN_NOT_COVERED("SCN non coperto: dai backup completi si torna da {0} a {1}."),
    NOARCHIVELOG("Il database non è in ARCHIVELOG: si torna solo all'ultimo backup a freddo."),
    FLASHBACK_OFF("Flashback Database è spento: senza un punto garantito si ripristina solo dai backup.");

    private final String italian;

    OracleRestoreText(String italian) {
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
        return "oracleRestore";
    }
}
