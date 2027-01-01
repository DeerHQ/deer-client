package deer.client.engine;

import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * La sveglia di un'istruzione con una durata massima: allo scadere chiede
 * una volta sola di fermarla. Chi la crea la chiude quando l'istruzione
 * finisce.
 */
final class TimeLimit implements AutoCloseable {
    private static final Set<EngineProblem> EXPIRED = Set.of(EngineProblem.TIME_LIMIT, EngineProblem.TIME_LIMIT_OPEN,
            EngineProblem.TIME_LIMIT_FAILED, EngineProblem.TIME_LIMIT_LOST);
    private static final ScheduledThreadPoolExecutor CLOCK = clock();

    private final ScheduledFuture<?> alarm;
    private volatile boolean expired;
    private boolean closed;

    /**
     * @param seconds dopo quanti secondi suona
     * @param stop ferma l'istruzione senza aspettare il driver; falso se non c'era niente da fermare
     */
    TimeLimit(int seconds, BooleanSupplier stop) {
        alarm = CLOCK.schedule(() -> ring(stop), seconds, TimeUnit.SECONDS);
    }

    private synchronized void ring(BooleanSupplier stop) {
        if (!closed) {
            expired = stop.getAsBoolean();
        }
    }

    /** Vero se l'istruzione è stata fermata perché il tempo è finito. */
    boolean expired() {
        return expired;
    }

    @Override
    public synchronized void close() {
        closed = true;
        alarm.cancel(false);
    }

    /** Vero se l'errore dice che è finito il tempo, non che il database ha rifiutato. */
    static boolean isExpired(Throwable error) {
        // La coda della sessione avvolge l'errore SQL: la spiegazione sta in una delle cause.
        Throwable t = error;
        for (int depth = 0; t != null && depth < 10; depth++, t = t.getCause()) {
            if (t instanceof deer.client.core.Explained e && e.explanation() != null
                    && e.explanation().code() instanceof EngineProblem p && EXPIRED.contains(p)) {
                return true;
            }
        }
        return false;
    }

    private static ScheduledThreadPoolExecutor clock() {
        ScheduledThreadPoolExecutor out = new ScheduledThreadPoolExecutor(1, r -> {
            Thread t = new Thread(r, "durata-massima");
            t.setDaemon(true);
            return t;
        });
        out.setRemoveOnCancelPolicy(true);
        return out;
    }
}
