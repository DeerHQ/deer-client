package deer.client.drivers;

import deer.client.core.Explanation;

/** Gli errori del download e del caricamento di un driver JDBC. */
public enum DriverProblem implements Explanation.Code {
    REPOSITORY_UNREACHABLE("Impossibile connettersi a {1} per scaricare il driver {0}. "
            + "Controlla la rete e le impostazioni del proxy, poi riprova."),
    SERVER_ANSWERED("Il repository ha risposto {0} per {1}"),
    LARGER_THAN_EXPECTED("Il file scaricato è più grande del previsto"),
    TOO_LARGE_UNDECLARED("Il driver supera {0} MB senza una dimensione dichiarata: il file è stato scartato"),
    WRONG_SHA256("L'impronta SHA-256 del driver non corrisponde: il file è stato scartato"),
    WRONG_SIZE("La dimensione del driver non corrisponde: il file è stato scartato"),
    NOT_REPLACED("Impossibile sostituire il driver {0}: il file di prima è rimasto. Chiudi Deer Client e riprova"),
    NO_DRIVER_CLASS("Indica la classe del driver JDBC"),
    NO_JARS("Aggiungi almeno un file JAR del driver"),
    REMOTE_JAR("Il JAR del driver deve stare su questo computer, non su un percorso di rete: {0}"),
    INVALID_PATH("Percorso del driver non valido: {0}"),
    MISSING_FILE("Il file del driver non esiste: {0}"),
    NOT_DOWNLOADED("Il driver {0} non è ancora scaricato"),
    CHANGED_ON_DISK("Il driver {0} è stato modificato dopo il download: eliminalo e scaricalo di nuovo"),
    UNREADABLE("Impossibile leggere il driver {0}"),
    CLASS_NOT_FOUND("Driver JDBC non trovato: {0}");

    private final String italian;

    DriverProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "driver";
    }
}
