package deer.client.app.widgets;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Il thread che legge e disegna le anteprime pesanti (PDF e immagini) del
 * pannello «Valore». Uno per tutta l'applicazione: si disegna una cosa per
 * volta, e la memoria che serve resta quella di una pagina.
 *
 * <p>Un lavoro di solito si ferma da solo. Se non lo fa, dopo {@code limit}, o
 * poco dopo che non serve più, si abbandona: chi aspetta riceve {@link Stuck},
 * il suo thread scende alla priorità minima e gli altri lavori passano a un
 * thread nuovo. Java non sa fermare un thread che non collabora.
 */
final class PreviewThread {
    private static final PreviewThread SHARED = new PreviewThread(Duration.ofSeconds(25), Duration.ofSeconds(3), 2);

    private final Duration limit;
    private final Duration grace;
    private final int maxLost;
    private final ScheduledExecutorService watch = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("deer-anteprima-guardia").factory());
    private ExecutorService thread = thread();
    private int lost;

    /**
     * @param limit quanto può durare un lavoro
     * @param grace quanto si aspetta un lavoro che non serve più
     * @param maxLost con tanti thread abbandonati ancora al lavoro, {@link #isCrowded}
     */
    PreviewThread(Duration limit, Duration grace, int maxLost) {
        this.limit = limit;
        this.grace = grace;
        this.maxLost = maxLost;
    }

    /** Un lavoro che può fallire. */
    interface Work<T> {
        T run() throws Exception;
    }

    /** Il lavoro non è tornato, e si è abbandonato. */
    static final class Stuck extends Exception {
        private static final long serialVersionUID = 1L;
    }

    private static ExecutorService thread() {
        return Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("deer-anteprima").factory());
    }

    /**
     * Mette in coda un lavoro.
     *
     * @param cancelled vero quando il risultato non serve più
     */
    static <T> CompletableFuture<T> run(Work<T> work, BooleanSupplier cancelled) {
        return SHARED.submit(work, cancelled);
    }

    /** Vero se troppi thread abbandonati lavorano ancora: un altro PDF non si comincia. */
    static boolean crowded() {
        return SHARED.isCrowded();
    }

    synchronized boolean isCrowded() {
        return lost >= maxLost;
    }

    synchronized <T> CompletableFuture<T> submit(Work<T> work, BooleanSupplier cancelled) {
        Job<T> job = new Job<>(work, cancelled);
        thread.execute(job);
        return job.result;
    }

    private final class Job<T> implements Runnable {
        final CompletableFuture<T> result = new CompletableFuture<>();
        private final Work<T> work;
        private final BooleanSupplier cancelled;
        private Thread runner;
        private long started;
        /** Da quando non serve più; vale se {@code unwanted}. Li usa solo il guardiano. */
        private long unwantedSince;
        private boolean unwanted;
        private boolean done;
        private boolean abandoned;

        Job(Work<T> work, BooleanSupplier cancelled) {
            this.work = work;
            this.cancelled = cancelled;
        }

        @Override
        public void run() {
            runner = Thread.currentThread();
            started = System.nanoTime();
            long every = Math.max(1, Math.min(limit.toMillis(), grace.toMillis()) / 5);
            ScheduledFuture<?> look = watch.scheduleWithFixedDelay(this::look, every, every, TimeUnit.MILLISECONDS);
            T value = null;
            Throwable failure = null;
            try {
                value = work.run();
            } catch (Throwable e) {
                failure = e;
            }
            look.cancel(false);
            synchronized (PreviewThread.this) {
                done = true;
                if (abandoned) {
                    lost--;
                    return;
                }
            }
            if (failure == null) {
                result.complete(value);
            } else {
                result.completeExceptionally(failure);
            }
        }

        private void look() {
            long now = System.nanoTime();
            if (!unwanted && cancelled.getAsBoolean()) {
                unwanted = true;
                unwantedSince = now;
            }
            if (now - started <= limit.toNanos() && !(unwanted && now - unwantedSince > grace.toNanos())) {
                return;
            }
            synchronized (PreviewThread.this) {
                if (done || abandoned) {
                    return;
                }
                abandoned = true;
                lost++;
                runner.setPriority(Thread.MIN_PRIORITY);
                List<Runnable> waiting = thread.shutdownNow();
                thread = thread();
                waiting.forEach(thread::execute);
            }
            result.completeExceptionally(new Stuck());
        }
    }
}
