package deer.client.ai;

import deer.client.core.Explanation;

/** Gli errori dell'assistente AI, del modello sul computer e del server MCP. Nessuno ripete una chiave. */
public enum AiProblem implements Explanation.Code {
    INVALID_URL("Indirizzo del servizio non valido"),
    INVALID_URL_AT("Indirizzo del servizio non valido: errore al carattere {0}"),
    URL_NOT_HTTP("L'indirizzo del servizio deve cominciare con http:// o https://"),
    URL_WITH_CREDENTIALS("L'indirizzo del servizio non deve contenere credenziali né parametri"),
    KEY_IN_CLEAR("La chiave non si manda in chiaro: usa https:// per un servizio remoto"),
    NO_CONVERSATION("Il provider non gestisce la conversazione"),
    NO_MODEL_LIST("Il provider non elenca i modelli"),
    NOT_CONFIGURED("Nessun provider configurato"),
    MISSING_KEY("Manca la chiave API del provider"),
    MISSING_URL("Manca l'indirizzo del servizio"),
    NO_LOCAL_MODEL("Il modello sul computer non è disponibile"),
    MODEL_NOT_READY("Il modello {0} non è scaricato: scaricalo nelle preferenze"),
    INTERRUPTED("Interrotto"),
    INVALID_MODEL_NAME("Nome del modello non valido: {0}"),
    NOT_PREPARED("Richiesta non preparata: {0}"),
    KEY_NOT_ALLOWED("Richiesta non preparata: la chiave API contiene caratteri che un'intestazione HTTP non accetta"),
    NO_KEY("Richiesta non preparata: manca la chiave API"),
    EMPTY_REPLY("Il provider ha dato una risposta vuota"),
    INVALID_REPLY("Risposta non valida: {0}"),
    INVALID_REPLY_STATUS("Risposta non valida dal provider (HTTP {0})"),
    HTTP_STATUS("Il provider ha risposto HTTP {0}"),
    HTTP_STATUS_BECAUSE("Il provider ha risposto HTTP {0}: {1}"),
    INVALID_EVENT("Evento non valido nella risposta del provider"),
    STOPPED_BY_PROVIDER("Il provider ha interrotto la risposta: {0}"),
    INCOMPLETE_REPLY("La risposta si è interrotta prima della fine"),
    TOKEN_LIMIT("Il modello si è fermato al limite di token: la risposta è incompleta"),
    TIMEOUT("Il provider non ha risposto in tempo"),
    UNREACHABLE("Il provider non è raggiungibile"),
    NETWORK_ERROR("Errore di rete: {0}"),
    SERVER_ANSWERED("Il server ha risposto {0} per {1}"),
    FILE_TOO_LARGE("Il file è più grande del previsto: {0}"),
    FILE_HALF("Il file è arrivato a metà ({0} byte su {1}): {2}"),
    WRONG_SHA256("L'impronta SHA-256 non corrisponde: il file è stato scartato ({0})"),
    NO_ENGINE_FOR_SYSTEM("llama.cpp non ha un motore per questo sistema"),
    SERVER_NOT_FOUND("llama-server non trovato in {0}"),
    WRONG_MODEL_SHA256("L'impronta SHA-256 del modello non corrisponde: il file è stato scartato"),
    ENGINE_NOT_EXTRACTED("Il motore non si è estratto: {0}"),
    PATH_OUTSIDE_ARCHIVE("Percorso fuori dalla cartella nell'archivio: {0}"),
    ENGINE_NOT_DOWNLOADED("Il motore del modello non è scaricato"),
    MODEL_NOT_DOWNLOADED("Il modello {0} non è scaricato"),
    MODEL_CHANGED("Il file del modello è cambiato sul disco: va scaricato di nuovo"),
    ENGINE_STOPPED("Il motore del modello si è fermato all'avvio (codice {0}): vedi {1}"),
    MODEL_TOO_SLOW("Il modello non si è caricato entro {0} s"),
    MCP_START_INTERRUPTED("avvio interrotto"),
    MCP_REFUSED("Rifiutata: {0}"),
    MCP_REFUSED_BY_USER("Rifiutata dall'utente"),
    MCP_CONFIRMATION_BUSY("Un'altra richiesta attende conferma. Riprova dopo la risposta dell'utente."),
    MCP_UNKNOWN_TOOL("Strumento sconosciuto: {0}"),
    MCP_UNKNOWN_CONNECTION("Connessione sconosciuta: {0}"),
    MCP_MISSING_ARGUMENT("Manca l'argomento «{0}»"),
    SQL_EMPTY("istruzione vuota"),
    SQL_BACKSLASH("la barra rovesciata non è accettata: alcuni motori la leggono come escape"),
    SQL_EXECUTABLE_COMMENT("i commenti /*! … */ non sono accettati: MySQL li esegue"),
    SQL_DASH_COMMENT("-- senza uno spazio dopo non è accettato: MySQL non lo legge come commento"),
    SQL_MANY_STATEMENTS("una sola istruzione per volta (ne ho trovate {0})"),
    SQL_ONLY_READS("solo SELECT, WITH ... SELECT ed EXPLAIN: «{0}» no"),
    SQL_FUNCTION("la funzione «{0}» ha effetti fuori dalla lettura"),
    SQL_WORD("la parola «{0}» può modificare o bloccare dati"),
    SQL_ONE_STATEMENT("una sola istruzione per volta"),
    SQL_NOT_A_READ("non è una lettura");

    private final String italian;

    AiProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "ai";
    }
}
