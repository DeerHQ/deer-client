package deer.client.app;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Dice se il thread dell'interfaccia aspetta un file che la prova tiene fermo. Non giudica dal tempo che il
 * thread impiega, che su un runner lento è lungo anche senza file, ma dalla causa:
 *
 * <ul>
 * <li>il file resta fermo finché il thread non ha risposto a domande messe in
 * coda dopo l'azione. Chi legge o scrive il file fermo non risponde: alla
 * scadenza è un problema, e il file si libera perché la prova finisca;</li>
 * <li>un'attesa con un suo limite finisce anche con il file fermo. Si riconosce
 * dal thread, che in quel fermo è sospeso in un'attesa chiesta dal codice
 * dell'app: conta quel tempo, non quello passato a lavorare o a caricare
 * classi.</li>
 * </ul>
 *
 * <p>Le domande continuano finché dura la prova con il file fermo, quindi anche
 * per il lavoro che l'azione accoda. Dentro un dialogo risponde il suo ciclo.
 */
final class SondaFileFermo {
    /** Quanto si guarda ancora il thread, dopo la prima risposta. */
    private static final Duration WINDOW = Duration.ofSeconds(2);
    /** Un'attesa sospesa più lunga è un problema anche se finisce da sola. */
    private static final Duration WAIT_LIMIT = Duration.ofMillis(1500);
    /** Oltre, il thread non risponde: molto più di quanto impiega un runner lento. */
    private static final Duration DEADLINE = Duration.ofSeconds(30);
    /** Risposte di seguito: un lavoro accodato da un altro lavoro arriva un turno dopo. */
    private static final int TURNS = 10;
    private static final long SAMPLE_MS = 20;
    /** Quanto vale al più un campione: se è la sonda a restare indietro, quel tempo non è stato visto. */
    private static final long SAMPLE_CAP_MS = 100;
    private static final List<String> TOOLKIT = List.of("javafx.", "com.sun.javafx.", "com.sun.glass.",
            "com.sun.prism.", "com.sun.scenario.", "com.sun.webkit.");
    private static final List<String> CLASS_LOADING = List.of("java.lang.ClassLoader", "jdk.internal.loader.");

    /**
     * Che cosa si è visto.
     *
     * @param longest il fermo più lungo, in millisecondi
     * @param waited in un solo fermo, il tempo più lungo passato in un'attesa dell'app, in millisecondi
     * @param problem perché il thread aspetta il file, o {@code null}
     */
    record Outcome(long longest, long waited, String problem) {}

    private final Executor ui;
    private final Thread thread;
    private final Duration window;
    private final Duration deadline;
    private final ProvaFile.Steps release;
    private final CountDownLatch settled = new CountDownLatch(1);
    private final AtomicBoolean released = new AtomicBoolean();
    private volatile boolean stopping;
    private volatile boolean dead;
    private volatile Throwable failed;
    private volatile String problem;
    private volatile long longest;
    private volatile long waited;
    private Thread sampler;

    /** @param release libera il file: si chiama al più una volta, e solo se c'è un problema */
    SondaFileFermo(Executor ui, Thread thread, ProvaFile.Steps release) {
        this(ui, thread, release, WINDOW, DEADLINE);
    }

    SondaFileFermo(Executor ui, Thread thread, ProvaFile.Steps release, Duration window, Duration deadline) {
        this.ui = ui;
        this.thread = thread;
        this.release = release;
        this.window = window;
        this.deadline = deadline;
    }

    /** Manda l'azione al thread, senza aspettarne la fine, e comincia a guardarlo. */
    void start(Runnable action) {
        ui.execute(() -> {
            try {
                action.run();
            } catch (RuntimeException | Error e) {
                failed = e;
                throw e;
            }
        });
        // La prima domanda è in coda dopo l'azione: la risposta dice che l'azione è finita o è in un dialogo.
        sampler = Thread.ofPlatform().daemon().name("sonda-file-fermo").start(this::sample);
    }

    /** Torna quando il thread ha risposto, con ciò che l'azione ha accodato; il file è ancora fermo. */
    void settle() throws InterruptedException {
        settled.await();
        if (dead) {
            throw new IllegalStateException("il thread JavaFX non risponde neanche con il file libero");
        }
    }

    /** Aspetta le ultime risposte e dice com'è andata; il file si può liberare dopo. */
    Outcome stop() throws InterruptedException {
        stopping = true;
        sampler.join();
        String said = problem != null || failed == null ? problem : "l'azione non è riuscita: " + failed;
        return new Outcome(longest, waited, said);
    }

    // Finisce sempre: ogni domanda ha una risposta, o dopo due scadenze dead vale vero.
    private void sample() {
        try {
            int answers = 0;
            int closing = 0;
            long first = 0;
            do {
                closing = stopping ? closing + 1 : 0;
                if (!ask()) {
                    dead = true;
                    return;
                }
                if (answers++ == 0) {
                    first = System.nanoTime();
                }
                if (answers >= TURNS && System.nanoTime() - first >= window.toNanos()) {
                    settled.countDown();
                }
                Thread.sleep(5);
            } while (closing < TURNS);
        } catch (InterruptedException e) {
            problem("la sonda si è interrotta");
        } finally {
            settled.countDown();
        }
    }

    /** Una domanda al thread; falso se non risponde neanche dopo aver liberato il file. */
    private boolean ask() throws InterruptedException {
        CompletableFuture<Void> answer = new CompletableFuture<>();
        long start = System.nanoTime();
        ui.execute(() -> answer.complete(null));
        long last = start;
        // Il tempo visto, non quello dell'orologio: se si ferma tutto il processo, il thread non ha avuto modo
        // di rispondere, e una pausa sola non deve consumare anche la scadenza che vale con il file libero.
        long silent = 0;
        long waiting = 0;
        boolean before = false;
        boolean answered = false;
        while (!answered) {
            try {
                answer.get(SAMPLE_MS, TimeUnit.MILLISECONDS);
                answered = true;
            } catch (TimeoutException e) {
                StackTraceElement[] stack = thread.getStackTrace();
                boolean now = suspended(thread.getState()) && askedByApp(stack);
                long time = System.nanoTime();
                long seen = Math.min(millis(time - last), SAMPLE_CAP_MS);
                silent += seen;
                if (now && before) {
                    waiting += seen;
                    waited = Math.max(waited, waiting);
                }
                before = now;
                last = time;
                if (waiting >= WAIT_LIMIT.toMillis()) {
                    problem("il thread JavaFX è sospeso in un'attesa da " + waiting + " ms" + where(stack));
                }
                if (silent >= deadline.toMillis()) {
                    problem("il thread JavaFX non risponde da " + millis(time - start) + " ms con il file fermo"
                            + where(stack));
                }
                if (silent >= 2 * deadline.toMillis()) {
                    longest = Math.max(longest, millis(time - start));
                    return false;
                }
            } catch (ExecutionException e) {
                throw new IllegalStateException(e);
            }
        }
        longest = Math.max(longest, millis(System.nanoTime() - start));
        return true;
    }

    /** Vale il primo problema; il file si libera in un thread a parte, perché anche una pipe si apre in due. */
    private void problem(String text) {
        if (problem == null) {
            problem = text;
        }
        if (released.compareAndSet(false, true)) {
            Thread.ofPlatform().daemon().name("libera-file-fermo").start(() -> {
                try {
                    release.run();
                } catch (Exception e) {
                    e.printStackTrace(System.out);
                }
            });
        }
    }

    private static boolean suspended(Thread.State state) {
        return state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING || state == Thread.State.BLOCKED;
    }

    /** Vero se l'attesa l'ha chiesta il codice dell'app, non JavaFX che disegna o la JVM che carica una classe. */
    private static boolean askedByApp(StackTraceElement[] stack) {
        for (StackTraceElement frame : stack) {
            String type = frame.getClassName();
            if (CLASS_LOADING.stream().anyMatch(type::startsWith) || TOOLKIT.stream().anyMatch(type::startsWith)) {
                return false;
            }
            if (type.startsWith("deer.client.")) {
                return true;
            }
        }
        return false;
    }

    /** Il metodo dell'app più in alto nello stack. */
    private static String where(StackTraceElement[] stack) {
        for (StackTraceElement frame : stack) {
            if (frame.getClassName().startsWith("deer.client.")) {
                return ", in " + frame;
            }
        }
        return "";
    }

    private static long millis(long nanos) {
        return TimeUnit.NANOSECONDS.toMillis(nanos);
    }
}
