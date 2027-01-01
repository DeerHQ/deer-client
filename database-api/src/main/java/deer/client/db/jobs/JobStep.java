package deer.client.db.jobs;

/**
 * Un passo di un job.
 *
 * @param type il sottosistema o il tipo di job, con il nome del motore
 * @param database il database in cui gira, o vuoto
 * @param proxy un proxy già esistente, o vuoto
 * @param onSuccess che cosa fare dopo un esito buono
 * @param onFailure che cosa fare dopo un errore
 */
public record JobStep(String name, String type, String command, String database, String proxy, Flow onSuccess,
        Flow onFailure, int retries, int retryMinutes, String outputFile) {

    /** Dove va il job dopo un passo. */
    public enum Action {
        QUIT_SUCCESS, QUIT_FAILURE, NEXT, GO_TO
    }

    /** L'azione, con il numero del passo (da 1) per {@link Action#GO_TO}. */
    public record Flow(Action action, int step) {
        public static final Flow SUCCESS = new Flow(Action.QUIT_SUCCESS, 0);
        public static final Flow FAILURE = new Flow(Action.QUIT_FAILURE, 0);
        public static final Flow NEXT = new Flow(Action.NEXT, 0);
    }

    /** Vuoto al posto di {@code null}. */
    public JobStep {
        name = name == null ? "" : name;
        type = type == null ? "" : type;
        command = command == null ? "" : command;
        database = database == null ? "" : database;
        proxy = proxy == null ? "" : proxy;
        outputFile = outputFile == null ? "" : outputFile;
        onSuccess = onSuccess == null ? Flow.SUCCESS : onSuccess;
        onFailure = onFailure == null ? Flow.FAILURE : onFailure;
    }
}
