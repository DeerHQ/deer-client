package deer.client.analysis.schedule;

import java.util.Objects;

/**
 * Un'attività pianificata: che cosa si esegue e quando.
 *
 * @param id identificatore stabile, anche nel nome dei file dei job del sistema
 * @param target il tipo di attività eseguita
 * @param targetName il nome dell'attività salvata o composta, o dell'insieme di regole
 * @param schedule quando
 * @param enabled falsa per sospenderla senza cancellarla
 * @param allowProtectedWrites vera se l'utente ha accettato, vedendo l'attività, che scriva in UAT o PROD
 * @param createdMillis quando è stata creata, in millisecondi dal 1970
 * @param lastRunMillis l'ultima esecuzione partita, 0 se non è mai partita
 */
public record ScheduledJob(String id, Target target, String targetName, Schedule schedule, boolean enabled,
        boolean allowProtectedWrites, long createdMillis, long lastRunMillis) {
    /** Il tipo di attività. */
    public enum Target {
        /** Un'attività salvata: export o copia di tabelle. */
        SAVED_TASK,
        /** Un'attività composta da più passi. */
        COMPOSITE,
        /** Un insieme di regole di qualità dei dati: solo letture. */
        QUALITY
    }

    /** Controlla i campi. */
    public ScheduledJob {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(targetName, "targetName");
        Objects.requireNonNull(schedule, "schedule");
    }

    /** Lo stesso job con l'ultima esecuzione data. */
    public ScheduledJob withLastRun(long millis) {
        return new ScheduledJob(id, target, targetName, schedule, enabled, allowProtectedWrites, createdMillis, millis);
    }

    /** Lo stesso job acceso o spento. */
    public ScheduledJob withEnabled(boolean on) {
        return new ScheduledJob(id, target, targetName, schedule, on, allowProtectedWrites, createdMillis,
                lastRunMillis);
    }
}
