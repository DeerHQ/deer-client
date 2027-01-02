package deer.client.driver.oracle;

import deer.client.core.Explanation;

/** Testi di oracleCatalog. */
enum OracleCatalogText implements Explanation.Code {
    PANEL("Java, librerie e altri oggetti"),
    LIBRARIES("Librerie"),
    OPERATORS("Operatori"),
    INDEXTYPES("Indextype"),
    CLUSTERS("Cluster"),
    DIMENSIONS("Dimensioni"),
    CONTEXTS("Contesti applicativi"),
    JAVA("Java"),
    ERRORS("Errori Java"),
    DEPENDENCIES("Dipendenze"),
    PERMISSION("Mancano i permessi sulle viste ALL_, o il componente del server non è installato."),
    DDL("Script del DDL"),
    DDL_NOTE("Apre nell'editor la query che chiede il DDL al server."),
    PERMISSIONS("Script dei permessi"),
    PERMISSIONS_NOTE("Apre nell'editor la query dei permessi concessi sull'oggetto."),
    DROP("Elimina"),
    DROP_NOTE("Non si torna indietro. Prima guarda la scheda delle dipendenze: gli oggetti che lo usano diventano non validi."),
    COMPILE("Compila"),
    RESOLVE("Risolvi"),
    COMPILE_NOTE("Ricompila l'oggetto Java; gli errori compaiono nella scheda degli errori."),
    SOURCE("Script per modificare il sorgente"),
    SOURCE_NOTE("Apre nell'editor la query del sorgente e l'intestazione con cui ricrearlo.");

    private final String italian;

    OracleCatalogText(String italian) {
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
        return "oracleCatalog";
    }
}
