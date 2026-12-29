package deer.client.app.shell;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Il registro delle attività in background (export, import, confronti…):
 * titolo, avanzamento, annullamento ed esito. Chi lavora in background apre
 * un'attività con {@link #start}, ne aggiorna l'avanzamento e la chiude con
 * {@link Task#done} o {@link Task#failed}. Si usa da qualsiasi thread; gli
 * ascoltatori sono chiamati sul thread che ha fatto la modifica.
 *
 * <pre>{@code
 * BackgroundTasks.Task t = app.tasks().start("Export di ordini", () -> future.cancel(true));
 * t.progress(0.5, "5.000 righe");
 * t.done("10.000 righe esportate");
 * }</pre>
 */
public final class BackgroundTasks {
    private static final Logger LOG = LoggerFactory.getLogger(BackgroundTasks.class);

    /** Quante attività finite si ricordano. */
    static final int MAX_FINISHED = 50;

    /** Lo stato di un'attività. */
    public enum State {
        /** In corso. */
        RUNNING,
        /** Finita bene. */
        DONE,
        /** Finita con un errore. */
        FAILED,
        /** Annullata dall'utente. */
        CANCELLED;

        /** Vero se l'attività è finita, in qualsiasi modo. */
        public boolean finished() {
            return this != RUNNING;
        }
    }

    private final List<Task> tasks = new ArrayList<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    /**
     * Apre un'attività.
     *
     * @param title il titolo mostrato all'utente
     * @param cancel che cosa fare se l'utente annulla; {@code null} se non si può annullare
     * @return l'attività, in corso e con avanzamento indeterminato
     */
    public Task start(String title, Runnable cancel) {
        return start(title, cancel, true);
    }

    /**
     * Apre un'attività che resta in corso dopo la richiesta di annullamento.
     * Chi la esegue comunica l'esito anche se l'annullamento è arrivato tardi.
     */
    public Task startWithCancellationRequest(String title, Runnable cancel) {
        return start(title, cancel, false);
    }

    private Task start(String title, Runnable cancel, boolean finishOnCancel) {
        Task t = new Task(title, cancel, finishOnCancel);
        synchronized (this) {
            tasks.addFirst(t);
            trim();
        }
        fire();
        return t;
    }

    /**
     * Segue un {@link CompletableFuture} come attività: finisce quando finisce
     * il future; annullarla annulla il future.
     *
     * @return lo stesso future, per concatenare
     */
    public <T> CompletableFuture<T> track(String title, CompletableFuture<T> future) {
        Task t = start(title, () -> future.cancel(true));
        future.whenComplete((v, e) -> {
            if (e == null) {
                t.done("");
            } else if (!t.state().finished()) {
                t.failed(e);
            }
        });
        return future;
    }

    /** Le attività, dalla più recente: prima quelle in corso. */
    public synchronized List<Task> tasks() {
        List<Task> out = new ArrayList<>(tasks.stream().filter(t -> !t.state().finished()).toList());
        out.addAll(tasks.stream().filter(t -> t.state().finished()).toList());
        return List.copyOf(out);
    }

    /** Quante attività sono in corso. */
    public synchronized int running() {
        return (int) tasks.stream().filter(t -> !t.state().finished()).count();
    }

    /** Toglie dall'elenco le attività finite. */
    public void clearFinished() {
        synchronized (this) {
            tasks.removeIf(t -> t.state().finished());
        }
        fire();
    }

    /** Chiamato a ogni cambiamento: un'attività nuova, un avanzamento, un esito. */
    public void addListener(Runnable listener) {
        listeners.add(listener);
    }

    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    private void trim() {
        long finished = tasks.stream().filter(t -> t.state().finished()).count();
        for (int i = tasks.size() - 1; i >= 0 && finished > MAX_FINISHED; i--) {
            if (tasks.get(i).state().finished()) {
                tasks.remove(i);
                finished--;
            }
        }
    }

    private void fire() {
        for (Runnable l : listeners) {
            try {
                l.run();
            } catch (RuntimeException e) {
                LOG.warn("Ascoltatore delle attività: {}", e.toString());
            }
        }
    }

    /** Un'attività. I metodi si chiamano da qualsiasi thread. */
    public final class Task {
        private final String title;
        private final Runnable cancel;
        private final boolean finishOnCancel;
        private final Instant started = Instant.now();
        private volatile boolean cancellationRequested;
        private volatile Instant ended;
        private volatile State state = State.RUNNING;
        private volatile double progress = -1;
        private volatile String message = "";
        private volatile Throwable error;

        private Task(String title, Runnable cancel, boolean finishOnCancel) {
            this.title = title == null ? "" : title;
            this.cancel = cancel;
            this.finishOnCancel = finishOnCancel;
        }

        /**
         * Aggiorna l'avanzamento.
         *
         * @param fraction da 0 a 1; negativo se non si sa quanto manca
         * @param text una riga che dice a che punto è, o vuota
         */
        public void progress(double fraction, String text) {
            if (state.finished()) {
                return;
            }
            progress = fraction < 0 ? -1 : Math.min(1, fraction);
            message = text == null ? "" : text;
            fire();
        }

        /** Chiude l'attività con successo; {@code text} è l'esito mostrato. */
        public void done(String text) {
            finish(State.DONE, text == null ? "" : text, null);
        }

        /** Chiude l'attività con un errore. */
        public void failed(Throwable e) {
            Throwable cause = e;
            while (cause instanceof java.util.concurrent.CompletionException && cause.getCause() != null) {
                cause = cause.getCause();
            }
            var reason = deer.client.core.Explanation.find(cause);
            String text = cause == null ? ""
                    : reason.isPresent() ? deer.client.app.ExplanationTexts.text(reason.get())
                            : cause.getMessage() == null || cause.getMessage().isBlank()
                                    ? cause.getClass().getSimpleName() : cause.getMessage();
            finish(State.FAILED, text, cause);
        }

        /** Chiude l'attività dopo che si è fermata. */
        public void cancelled(String text) {
            finish(State.CANCELLED, text == null ? "" : text, null);
        }

        /** Chiede di annullare l'attività, se si può annullare. */
        public void cancel() {
            synchronized (this) {
                if (!cancellable()) {
                    return;
                }
                cancellationRequested = true;
            }
            if (finishOnCancel && !finish(State.CANCELLED, message, null)) {
                return;
            }
            try {
                cancel.run();
            } catch (RuntimeException e) {
                LOG.warn("Annullamento di «{}»: {}", title, e.toString());
            } finally {
                if (!finishOnCancel) {
                    fire();
                }
            }
        }

        private boolean finish(State next, String text, Throwable e) {
            synchronized (this) {
                if (state.finished()) {
                    return false;
                }
                state = next;
                message = text;
                error = e;
                ended = Instant.now();
                if (next == State.DONE) {
                    progress = 1;
                }
            }
            synchronized (BackgroundTasks.this) {
                trim();
            }
            fire();
            return true;
        }

        public String title() {
            return title;
        }

        public State state() {
            return state;
        }

        /** L'avanzamento da 0 a 1, o -1 se indeterminato. */
        public double progress() {
            return progress;
        }

        /** L'ultima riga di avanzamento o l'esito. */
        public String message() {
            return message;
        }

        /** L'errore, se è finita con {@link State#FAILED}. */
        public Throwable error() {
            return error;
        }

        /** Vero se l'utente la può annullare. */
        public boolean cancellable() {
            return cancel != null && !cancellationRequested && !state.finished();
        }

        boolean cancellationRequested() {
            return cancellationRequested;
        }

        public Instant started() {
            return started;
        }

        /** Quando è finita, o {@code null} se è in corso. */
        public Instant ended() {
            return ended;
        }
    }
}
