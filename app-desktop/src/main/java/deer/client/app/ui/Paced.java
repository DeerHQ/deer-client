package deer.client.app.ui;

import java.util.function.DoubleSupplier;
import java.util.function.LongSupplier;
import javafx.animation.PauseTransition;
import javafx.util.Duration;

/**
 * Un aggiornamento dell'interfaccia chiesto molte volte di seguito, come a ogni
 * istruzione di uno script. La prima volta si fa subito; poi, finché le
 * richieste continuano, al più una ogni tanto. L'ultima non si perde: si fa
 * alla fine dell'attesa, o prima con {@link #now()}.
 *
 * <p>Si usa solo dal thread JavaFX.
 */
public final class Paced {

    /** L'attesa prima del prossimo aggiornamento. */
    interface Timer {
        void start(double millis, Runnable then);

        void stop();
    }

    private final Runnable update;
    private final DoubleSupplier everyMillis;
    private final LongSupplier nanos;
    private final Timer timer;
    private boolean waiting;
    private boolean done;
    private long last;

    /**
     * @param update l'aggiornamento, con tutto ciò che è cambiato dall'ultima volta
     * @param everyMillis quanto deve passare tra due aggiornamenti: si chiede ogni volta, perché può crescere
     */
    public Paced(Runnable update, DoubleSupplier everyMillis) {
        this(update, everyMillis, System::nanoTime, new Timer() {
            private final PauseTransition pause = new PauseTransition();

            @Override
            public void start(double millis, Runnable then) {
                pause.setDuration(Duration.millis(millis));
                pause.setOnFinished(e -> then.run());
                pause.playFromStart();
            }

            @Override
            public void stop() {
                pause.stop();
            }
        });
    }

    Paced(Runnable update, DoubleSupplier everyMillis, LongSupplier nanos, Timer timer) {
        this.update = update;
        this.everyMillis = everyMillis;
        this.nanos = nanos;
        this.timer = timer;
    }

    /** Qualcosa è cambiato: si aggiorna subito, o appena è passato abbastanza dall'ultima volta. */
    public void request() {
        if (waiting) {
            return;
        }
        double left = done ? everyMillis.getAsDouble() - (nanos.getAsLong() - last) / 1e6 : 0;
        if (left <= 0) {
            run();
        } else {
            waiting = true;
            timer.start(left, this::run);
        }
    }

    /** Fa subito l'aggiornamento in attesa, se c'è. */
    public void now() {
        if (waiting) {
            timer.stop();
            run();
        }
    }

    private void run() {
        waiting = false;
        done = true;
        update.run();
        last = nanos.getAsLong();
    }
}
