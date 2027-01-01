package deer.client.db.restore;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * La sequenza di backup da ripristinare, o il motivo per cui non c'è.
 *
 * @param steps i backup nell'ordine
 * @param problem {@code NONE} se la sequenza arriva dove chiesto
 * @param reachable fin dove si arriva con i backup che ci sono
 * @param missingFrom per {@code MISSING_LOG}, il numero di sequenza da cui manca il log
 * @param missingTo per {@code MISSING_LOG}, dove riprende il log successivo
 * @param nextStart per {@code MISSING_LOG}, quando è cominciato il log successivo
 * @param target il punto chiesto
 */
public record RestorePlan(List<BackupSet> steps, Problem problem, LocalDateTime reachable, BigDecimal missingFrom,
        BigDecimal missingTo, LocalDateTime nextStart, RestoreTarget target) {

    /** Perché la sequenza non è completa. */
    public enum Problem { NONE, NO_FULL, MISSING_LOG, BEYOND_LAST_BACKUP }

    /** Copia i passi. */
    public RestorePlan {
        steps = List.copyOf(steps);
    }

    /** Vero se si può avviare. */
    public boolean complete() {
        return problem == Problem.NONE;
    }
}
