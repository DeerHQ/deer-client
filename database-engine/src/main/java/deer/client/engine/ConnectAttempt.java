package deer.client.engine;

import deer.client.core.Explanation;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Un'apertura di connessione in corso, che si può annullare da un altro
 * thread. Annullare chiude ciò che l'apertura ha già messo in piedi (tunnel
 * SSH, inoltro attraverso il proxy, connessione JDBC a metà) e fa finire
 * subito l'apertura con {@link ConnectCancelledException}. Dopo che
 * l'apertura è riuscita, annullare non chiude più niente.
 */
public final class ConnectAttempt {
    private final List<Runnable> onCancel = new ArrayList<>();
    private boolean cancelled;
    private boolean finished;
    private volatile StartupRun startup;

    /**
     * Annulla l'apertura, se è ancora in corso.
     *
     * @return vero se l'apertura era in corso e ora è annullata
     */
    public boolean cancel() {
        List<Runnable> hooks;
        synchronized (this) {
            if (cancelled || finished) {
                return false;
            }
            cancelled = true;
            hooks = List.copyOf(onCancel);
            onCancel.clear();
        }
        for (Runnable r : hooks.reversed()) {
            try {
                r.run();
            } catch (RuntimeException e) {
                // Chiudere ciò che resta non deve fermare gli altri passi.
            }
        }
        return true;
    }

    void startup(StartupRun run) {
        startup = run;
    }

    /**
     * Che cosa dire se la sessione di questa apertura non si usa: una query
     * d'avvio può avere già scritto. Vale mentre le query girano e dopo
     * che l'apertura è riuscita.
     *
     * @return l'avviso, vuoto se il database è di certo com'era
     */
    public Optional<Explanation> startupWarning() {
        StartupRun run = startup;
        return run != null && run.uncertain()
                ? Optional.of(Explanation.of(EngineProblem.STARTUP_CANCELLED_UNCERTAIN)) : Optional.empty();
    }

    /** Vero se l'apertura è stata annullata. */
    public synchronized boolean isCancelled() {
        return cancelled;
    }

    /**
     * Registra che cosa fare se l'apertura si annulla. Se è già annullata lo
     * fa subito; se è già finita non lo fa mai.
     */
    void onCancel(Runnable action) {
        boolean now;
        synchronized (this) {
            if (finished) {
                return;
            }
            now = cancelled;
            if (!now) {
                onCancel.add(action);
            }
        }
        if (now) {
            action.run();
        }
    }

    /**
     * Segna l'apertura come riuscita: da qui annullare non chiude più niente.
     *
     * @return falso se nel frattempo è stata annullata
     */
    synchronized boolean finish() {
        if (cancelled) {
            return false;
        }
        finished = true;
        onCancel.clear();
        return true;
    }
}
