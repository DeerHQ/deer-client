package deer.client.app.help;

import java.util.Arrays;
import java.util.Optional;

/**
 * Le ancore stabili dell'aiuto: un identificativo che il codice usa e il
 * titolo della sezione del manuale italiano a cui porta. Se un titolo del
 * manuale cambia, {@code HelpTopicTest} fallisce finché qui non si aggiorna:
 * l'identificativo resta lo stesso.
 */
public enum HelpTopic {
    HOME("inizio", "Manuale di Deer Client"),
    START("primo-avvio", "1. Primo avvio"),
    WINDOW("finestra", "La finestra"),
    HELP("aiuto", "Aiuto in linea e giri guidati"),
    THEME_LANGUAGE("tema-lingua", "Tema e lingua"),
    DATA_DIRECTORIES("dati", "Dove stanno i dati"),
    PORTABLE("portatile", "Modalità portatile"),
    CONNECTIONS("connessioni", "2. Connessioni"),
    NEW_CONNECTION("connessione", "Creare una connessione"),
    DRIVERS("driver", "Driver scaricati col consenso"),
    GENERIC_JDBC("jdbc-generico", "JDBC generico"),
    ENVIRONMENTS("ambienti", "Ambienti: DEV, TEST, UAT, PROD"),
    READ_ONLY("sola-lettura", "Sola lettura"),
    PASSWORDS("password", "Password e archivio del sistema"),
    NETWORK("rete", "Tunnel SSH, proxy e SSL"),
    CONNECT_TIMEOUT("apertura", "Tempo d'apertura e annullare un'apertura"),
    FOLDERS("cartelle", "Cartelle, importazione ed esportazione"),
    PROFILE_SYNC("profilo", "Lo stesso profilo su più computer"),
    NOSQL("nosql", "MongoDB e Redis"),
    NAVIGATOR("navigator", "Sfogliare e filtrare"),
    OBJECT_PAGES("oggetti", "Le pagine di un oggetto"),
    OBJECT_EDIT("oggetti-modifica", "Creare, modificare ed eliminare oggetti"),
    TEXT_SEARCH("ricerca-testo", "Ricerca nel testo e indici speciali"),
    ER_DIAGRAM("er", "Il diagramma ER"),
    SCHEMA_COMPARE("confronto-schemi", "Confrontare due schemi"),
    ROUTINE_TESTS("test-routine", "Test delle routine"),
    MODEL("modello", "Progettare un modello prima del database"),
    ROUTINE("eseguire-routine", "Eseguire procedure e funzioni"),
    DATABASE_PROJECTS("progetti-database", "Progetti di database e pacchetti"),
    SEARCH("ricerca", "Cercare oggetti e dati"),
    NOTES("note", "Note sugli oggetti"),
    EDITOR("editor", "Aprire un editor"),
    RUN("esecuzione", "Eseguire un'istruzione o uno script"),
    PARAMETERS("parametri", "Parametri e variabili"),
    COMPLETION("completamento", "Completamento"),
    FORMAT("formattare", "Formattare"),
    PLAN("piano", "Piano di esecuzione"),
    SIMULATION("simulazione", "Simulazione"),
    CODE_REVIEW("controllo-del-codice", "Controllo del codice"),
    FIND_REPLACE("trova", "Trovare e sostituire"),
    TEMPLATES("modelli", "Modelli"),
    HISTORY("cronologia", "Cronologia, script e file"),
    NOTEBOOK("notebook", "Notebook SQL"),
    RESULTS("risultati", "5. Risultati e dati"),
    SORT_FILTER("filtri", "Ordinare e filtrare"),
    EDIT_ROWS("modifica-righe", "Modificare le righe"),
    VALUES("valori", "Valore, record, calcoli e gruppi"),
    COLORS("colori", "Colori, colonne e aggiornamento"),
    EXPORT("esportare", "Esportare"),
    IMPORT("importare", "Importare un file"),
    TRANSACTIONS("transazioni", "6. Transazioni"),
    PENDING_TRANSACTIONS("transazioni-sospese", "Transazioni in sospeso"),
    TOOLS("strumenti", "7. Strumenti"),
    COPY_TABLES("copia-tabelle", "Copiare ed esportare tabelle"),
    ANONYMIZE("anonimizza", "Copia anonimizzata per lo sviluppo"),
    SAVED_TASKS("attivita", "Attività salvate"),
    SCRIPT_FILE("script-file", "Eseguire uno script da file"),
    BACKUP("backup", "Backup e ripristino"),
    SESSIONS("sessioni", "Sessioni, lock e dashboard"),
    DEADLOCKS("deadlock", "Deadlock già avvenuti"),
    SERVER_PLANS("piani-server", "Piani del server"),
    ENCRYPTION("cifratura", "Cifratura, chiavi e certificati"),
    INSTANCE("istanza", "Istanza: repliche, redo e archivio"),
    SERVER_TOOLS("strumenti-del-server", "Replica, code e altri oggetti del server"),
    LINEAGE("lineage", "Lineage delle colonne"),
    CALL_MAP("mappa-chiamate", "Mappa delle chiamate"),
    QUALITY("qualita", "Controlli di qualità dei dati"),
    ADVISOR("consigli", "Consigli per una query"),
    QUERY_HISTORY("query-nel-tempo", "Query nel tempo"),
    SERVER_QUERY_HISTORY("storia-query", "Storia delle query"),
    QUERY_BUILDER("costruttore", "Costruttore di query"),
    DATA_COMPARE("confronto-dati", "Confrontare i dati di due tabelle"),
    RECOVERY("recupero", "Dati di prima e cestino"),
    CODE_QUERIES("query-nel-codice-delle-applicazioni", "Query nel codice delle applicazioni"),
    SIZE_ESTIMATE("stimare-lo-spazio-di-una-tabella", "Stimare lo spazio di una tabella"),
    LOAD_TEST("prove-di-carico", "Prove di carico"),
    MULTI_RUN("piu-connessioni", "Eseguire una query su più connessioni"),
    SERVER_EVENTS("eventi-del-server", "Eventi del server"),
    DASHBOARDS("dashboard", "Dashboard personali"),
    ANALYSIS("analisi", "Mappa, percorsi, impatto e crescita"),
    AI("ai", "8. Assistente AI"),
    AI_SETUP("ai-provider", "Configurare provider e chiave"),
    AI_GENERATE("ai-genera", "Generare e spiegare"),
    AI_PANEL("pannello-ai", "Il pannello AI"),
    AI_DESCRIBE("ai-descrivi", "Descrivi con l'AI"),
    MCP("mcp", "Server MCP per gli agenti"),
    PLUGINS("plugin", "Plugin esterni"),
    UPDATES("aggiornamenti", "Aggiornamenti"),
    SECURITY("sicurezza", "10. Sicurezza e privacy"),
    SECRETS("segreti", "Dove stanno i segreti"),
    SAFEGUARDS("protezioni", "Protezioni contro gli errori"),
    SHORTCUTS("scorciatoie", "11. Scorciatoie"),
    TROUBLESHOOTING("problemi", "12. Problemi comuni");

    private final String id;
    private final String heading;

    HelpTopic(String id, String heading) {
        this.id = id;
        this.heading = heading;
    }

    /** L'identificativo stabile, per esempio {@code confronto-dati}. */
    public String id() {
        return id;
    }

    /** Il titolo della sezione nel manuale italiano. */
    public String heading() {
        return heading;
    }

    /** L'argomento con l'identificativo dato. */
    public static Optional<HelpTopic> byId(String id) {
        return Arrays.stream(values()).filter(t -> t.id.equals(id)).findFirst();
    }
}
