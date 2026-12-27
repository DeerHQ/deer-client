package deer.client.core.perf;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Il cane da guardia del thread grafico. Un thread a parte, ogni
 * {@code period}, manda al thread grafico un compito vuoto (per JavaFX con
 * {@code Platform.runLater}) e guarda quanto aspetta. Se aspetta più di
 * {@code threshold}, il thread grafico è bloccato. Da metà della soglia il cane
 * ne campiona la pila a ogni giro finché il compito non parte: così anche un
 * blocco poco oltre la soglia ha un punto. Alla fine annota il blocco con la
 * durata, la pila al primo campione, il passo di Deer Client visto più spesso
 * e la fase di un'esecuzione ({@link PerfTrace}) in corso quando è cominciato.
 *
 * <p>La precisione è il periodo: un blocco cominciato subito dopo un compito
 * si vede fino a un periodo più corto. Il core non conosce JavaFX: chi lo
 * accende passa il modo di mandare un compito e il thread da guardare.
 */
public final class FxWatchdog implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(FxWatchdog.class);

    /** La proprietà che accende il cane anche con il registro delle fasi spento. */
    public static final String PROPERTY = "deerclient.fxwatchdog";

    /** Il periodo di norma: 10 ms. */
    public static final Duration PERIOD = Duration.ofMillis(10);

    /** La soglia di norma: un blocco oltre 50 ms si annota. */
    public static final Duration THRESHOLD = Duration.ofMillis(50);

    /** Quanti blocchi si ricordano al massimo, e quanti campioni per blocco. */
    static final int KEEP = 1000;
    static final int MAX_SAMPLES = 200;

    /**
     * Un blocco del thread grafico.
     *
     * @param startNanos il {@link System#nanoTime()} in cui il compito è stato mandato
     * @param durationNanos quanto il compito ha aspettato
     * @param phase la fase di un'esecuzione in corso all'inizio, o vuota
     * @param stack la pila del thread grafico al primo campione
     * @param hotFrame il passo di Deer Client visto in cima più spesso nei campioni
     * @param samples quanti campioni sono stati presi
     */
    public record Block(long startNanos, long durationNanos, String phase, List<StackTraceElement> stack,
            String hotFrame, int samples) {
        /** La durata in millisecondi. */
        public double millis() {
            return durationNanos / 1e6;
        }
    }

    /** Il modo di accendere il cane: dice se la proprietà o il registro delle fasi lo chiedono. */
    public static boolean requested() {
        String v = System.getProperty(PROPERTY);
        if (v != null) {
            return v.strip().equalsIgnoreCase("on");
        }
        return PerfTrace.enabled();
    }

    private final Consumer<Runnable> post;
    private final Thread target;
    private final long period;
    private final long threshold;
    private final Deque<Block> blocks = new ArrayDeque<>();
    private final Thread thread;
    private volatile boolean running = true;
    /** Il momento in cui è partito il compito in attesa, 0 se nessuno; lo scrive il thread grafico. */
    private volatile long pongAt;

    /**
     * Accende un cane.
     *
     * @param post manda un compito al thread grafico
     * @param target il thread grafico
     * @param period ogni quanto guardare
     * @param threshold da quanto un'attesa è un blocco
     */
    public FxWatchdog(Consumer<Runnable> post, Thread target, Duration period, Duration threshold) {
        this.post = Objects.requireNonNull(post, "post");
        this.target = Objects.requireNonNull(target, "target");
        this.period = period.toNanos();
        this.threshold = threshold.toNanos();
        this.thread = Thread.ofPlatform().daemon().name("deer-fx-watchdog").unstarted(this::loop);
        thread.start();
    }

    private void loop() {
        long sentAt = 0;
        List<StackTraceElement[]> samples = new ArrayList<>();
        while (running) {
            long now = System.nanoTime();
            if (sentAt == 0) {
                sentAt = now;
                pongAt = 0;
                samples.clear();
                try {
                    post.accept(() -> pongAt = System.nanoTime());
                } catch (RuntimeException e) {
                    // Il thread grafico è chiuso: non c'è più nulla da guardare.
                    return;
                }
            } else {
                long pong = pongAt;
                if (pong != 0) {
                    long waited = pong - sentAt;
                    if (waited >= threshold) {
                        record(sentAt, waited, samples);
                    }
                    sentAt = 0;
                    continue;
                }
                if (now - sentAt >= threshold / 2 && samples.size() < MAX_SAMPLES) {
                    StackTraceElement[] stack = target.getStackTrace();
                    if (stack.length > 0) {
                        samples.add(stack);
                    }
                }
            }
            LockSupport.parkNanos(period);
        }
    }

    private void record(long start, long waited, List<StackTraceElement[]> samples) {
        List<StackTraceElement> first = samples.isEmpty() ? List.of() : List.of(samples.getFirst());
        Block b = new Block(start, waited, phaseAt(start), first, hotFrame(samples), samples.size());
        synchronized (blocks) {
            blocks.addLast(b);
            while (blocks.size() > KEEP) {
                blocks.removeFirst();
            }
        }
        LOG.warn("Thread grafico bloccato per {} ms{}: {}", String.format(Locale.ROOT, "%.0f", b.millis()),
                b.phase().isEmpty() ? "" : " (fase " + b.phase() + ")", b.hotFrame());
        FxBlockEvent.emit(b);
    }

    /**
     * Il passo di Deer Client più in alto in ogni campione, il più frequente:
     * dice dove il thread grafico passa il tempo. Se nessun campione passa da
     * Deer Client, la cima del primo.
     */
    static String hotFrame(List<StackTraceElement[]> samples) {
        Map<String, Integer> counts = new HashMap<>();
        String best = null;
        int bestCount = 0;
        for (StackTraceElement[] s : samples) {
            for (StackTraceElement e : s) {
                if (e.getClassName().startsWith("deer.client.") && !e.getClassName().equals(
                        FxWatchdog.class.getName())) {
                    int c = counts.merge(e.toString(), 1, Integer::sum);
                    if (c > bestCount) {
                        best = e.toString();
                        bestCount = c;
                    }
                    break;
                }
            }
        }
        if (best != null) {
            return best;
        }
        return samples.isEmpty() || samples.getFirst().length == 0 ? "?" : samples.getFirst()[0].toString();
    }

    /** La fase dell'ultima esecuzione cominciata prima di {@code nanos}, se non era già finita. */
    static String phaseAt(long nanos) {
        if (!PerfTrace.enabled()) {
            return "";
        }
        String phase = "";
        long latest = Long.MIN_VALUE;
        for (PerfTrace.Execution e : PerfTrace.recent(Duration.ofSeconds(30))) {
            if (e.originNanos() > nanos || e.originNanos() < latest) {
                continue;
            }
            latest = e.originNanos();
            Phase last = null;
            for (PerfTrace.Execution.Step s : e.steps()) {
                if (e.originNanos() + s.offsetNanos() <= nanos) {
                    last = s.phase();
                }
            }
            phase = last == null || last == Phase.INTERACTIVE || last == Phase.DRAWN ? "" : last.label();
        }
        return phase;
    }

    /** I blocchi annotati, dal più vecchio. */
    public List<Block> blocks() {
        synchronized (blocks) {
            return List.copyOf(blocks);
        }
    }

    /** Dimentica i blocchi annotati. */
    public void reset() {
        synchronized (blocks) {
            blocks.clear();
        }
    }

    /** Spegne il cane; i blocchi annotati restano leggibili. */
    @Override
    public void close() {
        running = false;
        LockSupport.unpark(thread);
    }
}
