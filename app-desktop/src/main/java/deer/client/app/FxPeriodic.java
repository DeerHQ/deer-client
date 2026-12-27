package deer.client.app;

import java.time.Duration;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;

/**
 * Un lavoro periodico sul thread JavaFX che non tiene acceso l'impulso.
 * Una {@code Timeline} infinita, anche con un passo ogni 30 secondi, è
 * un'animazione in corso: JavaFX ridisegna la scena 60 volte al secondo
 * finché gira, anche a riposo. Qui il tempo lo conta un thread a
 * parte, che a ogni passo manda il lavoro al thread JavaFX.
 */
public final class FxPeriodic {
    private static final ScheduledThreadPoolExecutor TICKS = new ScheduledThreadPoolExecutor(1, r -> {
        Thread t = new Thread(r, "deer-periodico");
        t.setDaemon(true);
        return t;
    });

    static {
        // Un lavoro fermato esce subito dalla coda: non tiene viva la sua scheda.
        TICKS.setRemoveOnCancelPolicy(true);
    }

    private final Duration period;
    private final Runnable action;
    private ScheduledFuture<?> future;

    /**
     * @param period ogni quanto
     * @param action il lavoro, sul thread JavaFX
     */
    public FxPeriodic(Duration period, Runnable action) {
        this.period = period;
        this.action = action;
    }

    /** Comincia, se non è già in corso: il primo passo arriva dopo un periodo. */
    public void play() {
        if (future == null) {
            long ms = Math.max(1, period.toMillis());
            future = TICKS.scheduleAtFixedRate(() -> Platform.runLater(this::tick), ms, ms, TimeUnit.MILLISECONDS);
        }
    }

    /** Si ferma; un passo già mandato al thread JavaFX non fa nulla. */
    public void stop() {
        if (future != null) {
            future.cancel(false);
            future = null;
        }
    }

    /** Vero mentre è in corso. */
    public boolean isRunning() {
        return future != null;
    }

    private void tick() {
        if (future != null) {
            action.run();
        }
    }
}
