package deer.client.db.jobs;

import deer.client.core.Explanation;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.List;

/**
 * Un job come compare nell'elenco.
 *
 * @param owner il proprietario; in Oracle è anche lo schema del job
 * @param lastRun l'inizio dell'ultima esecuzione, o {@code null}
 * @param lastDuration la sua durata, o {@code null}
 * @param nextRun la prossima partenza secondo il server, o {@code null}
 * @param recentFailures gli errori ripetuti: di fila, o quanti ne conta il motore
 * @param whyNot perché non partirà; vuota se niente lo impedisce
 */
public record ServerJob(String name, String owner, String category, boolean enabled, boolean running,
        Outcome lastOutcome, ZonedDateTime lastRun, Duration lastDuration, ZonedDateTime nextRun,
        int recentFailures, List<Explanation> whyNot) {

    /** Com'è finita un'esecuzione. */
    public enum Outcome {
        NONE, SUCCEEDED, FAILED, RETRY, STOPPED, RUNNING, UNKNOWN
    }

    /** Copia i motivi. */
    public ServerJob {
        whyNot = whyNot == null ? List.of() : List.copyOf(whyNot);
    }

    /** Vero se nome, proprietario o categoria contengono il testo, senza badare alle maiuscole. */
    public boolean matches(String filter) {
        String f = filter == null ? "" : filter.strip().toLowerCase(java.util.Locale.ROOT);
        return f.isEmpty() || (name + "\n" + owner + "\n" + category).toLowerCase(java.util.Locale.ROOT).contains(f);
    }
}
