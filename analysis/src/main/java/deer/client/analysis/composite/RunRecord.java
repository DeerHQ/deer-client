package deer.client.analysis.composite;

import java.util.List;
import java.util.Objects;

/**
 * Un'esecuzione di un'attività, composta o salvata, con lo stato e il log
 * di ogni passo.
 *
 * @param id identificatore
 * @param task il nome dell'attività
 * @param trigger chi l'ha fatta partire: {@code manuale}, {@code pianificata}, {@code cli}
 * @param startedMillis inizio
 * @param endedMillis fine, 0 se è ancora in corso
 * @param status l'esito complessivo
 * @param steps i passi
 */
public record RunRecord(String id, String task, String trigger, long startedMillis, long endedMillis, Status status,
        List<StepRun> steps) {
    /** L'esito di un passo o di un'esecuzione. */
    public enum Status {
        /** Non ancora partito. */
        PENDING,
        /** In corso. */
        RUNNING,
        /** Finito bene. */
        OK,
        /** Fallito. */
        FAILED,
        /** Fallito, ma si è continuato. */
        FAILED_CONTINUED,
        /** Non eseguito, perché un passo prima ha fermato l'attività. */
        SKIPPED,
        /** Annullato dall'utente. */
        CANCELLED
    }

    /**
     * Un passo eseguito.
     *
     * @param index la posizione, da 1
     * @param label la descrizione, nella lingua in cui l'esecuzione è stata registrata
     * @param status l'esito
     * @param startedMillis inizio, 0 se non è partito
     * @param endedMillis fine
     * @param log le righe del log
     */
    public record StepRun(int index, String label, Status status, long startedMillis, long endedMillis,
            List<String> log) {
        /** Copia il log. */
        public StepRun {
            log = log == null ? List.of() : List.copyOf(log);
        }
    }

    /** Copia i passi. */
    public RunRecord {
        Objects.requireNonNull(id, "id");
        steps = steps == null ? List.of() : List.copyOf(steps);
    }
}
