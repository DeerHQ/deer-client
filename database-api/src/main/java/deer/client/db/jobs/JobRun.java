package deer.client.db.jobs;

import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Una riga della storia: l'esito di un passo o, con {@code step == 0}, quello
 * dell'intera esecuzione.
 *
 * @param message il messaggio del server, com'è
 * @param output l'output, se il server lo conserva
 */
public record JobRun(int step, String stepName, ZonedDateTime started, Duration duration, ServerJob.Outcome outcome,
        String message, String output, String node) {

    /**
     * I passi rimasti fuori dall'ultima esecuzione fallita.
     *
     * @param newestFirst la storia, dalla riga più recente
     * @param steps i nomi dei passi del job, in ordine
     * @return i nomi dei passi senza esito in quella esecuzione, vuota se è andata bene
     */
    public static List<String> notRun(List<JobRun> newestFirst, List<String> steps) {
        List<String> ran = new ArrayList<>();
        boolean failed = false;
        boolean first = true;
        for (JobRun r : newestFirst) {
            // La riga dell'esito apre l'esecuzione più recente; la successiva chiude quella precedente.
            if (r.step == 0 && !first) {
                break;
            }
            first = false;
            failed |= r.outcome == ServerJob.Outcome.FAILED || r.outcome == ServerJob.Outcome.STOPPED;
            ran.add(r.stepName);
        }
        return failed ? steps.stream().filter(s -> !ran.contains(s)).toList() : List.of();
    }
}
