package deer.client.app;

import com.sun.glass.ui.Application;
import com.sun.glass.ui.Timer;
import com.sun.javafx.tk.Toolkit;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Il ritmo dei fotogrammi segue lo schermo e non il timer di JavaFX.
 *
 * <p>Su Windows e Linux JavaFX fa partire un fotogramma da due parti: da un
 * timer a millisecondi interi (16 ms) e, quando il disegno di un fotogramma è
 * finito, da un avviso legato alla sincronia verticale. Uno schermo a 60 Hz ne
 * mostra uno ogni 16,67 ms: il timer è un po' più veloce, il suo fotogramma
 * parte ogni volta più in anticipo e aspetta il disegno di quello prima
 * tenendo fermo il thread JavaFX. Finché l'attesa copre un colpo del timer e
 * anche l'avviso, e il fotogramma dopo parte con 32 ms di ritardo: uno ogni 25.
 *
 * <p>Qui un colpo del timer non fa nulla se un disegno è ancora in corso:
 * quando finisce, l'avviso fa partire il fotogramma dopo, a tempo con lo
 * schermo e senza attese. Il timer resta per tutto il resto: il primo
 * fotogramma dopo un momento fermo, e i disegni senza sincronia verticale.
 *
 * <p>Così lavoro e disegno di un fotogramma stanno uno dopo l'altro nello
 * stesso periodo. Se insieme non ci stanno è meglio il modo di JavaFX, che li
 * sovrappone: dopo {@link #LATE_FRAMES} fotogrammi così di seguito il timer
 * torna a contare per {@link #OVERLAP_NANOS}, poi si riprova. Conta il tempo
 * dall'inizio di un fotogramma alla fine del suo disegno, e non il ritardo con
 * cui comincia il fotogramma dopo, che può venire da altro lavoro.
 *
 * <p>Non si fa cominciare un fotogramma appena finito il lavoro di quello prima:
 * il thread JavaFX passerebbe tutto il tempo ad aspettare il disegno, e chi gli
 * dà un lavoro alla volta, come le pagine di «Carica tutte», ne farebbe uno solo
 * per fotogramma (un milione di righe in 75 secondi invece di 2).
 *
 * <p>JavaFX non ha un'API per questo: si passa dai campi interni di JavaFX 25.
 * Se non ci sono, o se il sistema dà già lui il ritmo (macOS) o disegna senza
 * scheda grafica, tutto resta com'è. {@code FramePacingTest} si accorge di un
 * JavaFX cambiato; {@code -Ddeerclient.framepacing=false} spegne la correzione.
 */
public final class FramePacing {
    private static final Logger LOG = LoggerFactory.getLogger(FramePacing.class);
    static final String PROPERTY = "deerclient.framepacing";

    /** Se lavoro e disegno di un fotogramma durano più di così, a 60 Hz se n'è saltato uno. */
    static final long LATE_NANOS = 22_000_000;
    /** Quanti fotogrammi troppo lunghi di seguito dicono che lavoro e disegno non stanno in un periodo. */
    static final int LATE_FRAMES = 6;
    /** Quanti ne bastano se si è appena riprovato. */
    static final int LATE_AGAIN = 2;
    /** Per quanto si sovrappongono lavoro e disegno, e per quanto dopo bastano {@link #LATE_AGAIN} per tornarci. */
    static final long OVERLAP_NANOS = 2_000_000_000L;

    /** Due disegni più vicini di così sono un movimento; il cursore del testo ne fa uno ogni mezzo secondo. */
    static final long MOVING_GAP_NANOS = 300_000_000;
    /** Per quanto, dopo l'ultimo movimento, la finestra si considera ancora in uso. */
    static final long MOVING_NANOS = 2_000_000_000L;

    private static volatile FramePacing installed;

    /**
     * Un disegno finito.
     *
     * @param frame quando è cominciato il suo fotogramma
     * @param end quando è finito
     */
    private record Rendered(long frame, long end) { }

    private final BooleanSupplier drawing;
    private final LongSupplier clock;
    // Il timer batte su un suo thread, i fotogrammi partono sul thread JavaFX.
    private volatile long overlapUntil;
    /** L'ultimo disegno finito: può non essere ancora quello di {@link #lastFrame}. */
    private volatile Rendered rendered;
    private volatile long lastMove;
    private long lastDrawn;
    private long lastFrame;
    private boolean paced;
    private int late;

    /**
     * @param drawing vero se un disegno è in corso e alla fine farà partire il fotogramma dopo
     * @param clock l'ora in nanosecondi
     */
    FramePacing(BooleanSupplier drawing, LongSupplier clock) {
        this.drawing = drawing;
        this.clock = clock;
        this.overlapUntil = clock.getAsLong() - OVERLAP_NANOS;
        this.lastFrame = clock.getAsLong();
        this.rendered = new Rendered(lastFrame - 1, lastFrame);
        this.lastDrawn = lastFrame - MOVING_GAP_NANOS;
        this.lastMove = lastFrame - MOVING_NANOS;
    }

    /**
     * Vero se sullo schermo qualcosa si muove o si è mosso da poco: un lavoro
     * che ferma l'applicazione può aspettare. Senza questo ritmo dei fotogrammi
     * non si sa, ed è falso.
     */
    public static boolean moving() {
        FramePacing pacing = installed;
        return pacing != null && pacing.moved();
    }

    boolean moved() {
        return clock.getAsLong() - lastMove < MOVING_NANOS;
    }

    /** Un fotogramma ha qualcosa di nuovo da disegnare, sul thread JavaFX. */
    void drawn() {
        long now = clock.getAsLong();
        if (now - lastDrawn < MOVING_GAP_NANOS) {
            lastMove = now;
        }
        lastDrawn = now;
    }

    /** Vero se questo colpo del timer deve far partire un fotogramma. */
    boolean tick() {
        return overlapping() || !drawing.getAsBoolean();
    }

    private boolean overlapping() {
        return clock.getAsLong() - overlapUntil < 0;
    }

    /** Un fotogramma comincia, sul thread JavaFX. */
    void frame() {
        long now = clock.getAsLong();
        // Un disegno appena finito può far partire questo fotogramma prima che se ne segni l'ora: è adesso.
        // Finché manca, l'ultima ora segnata è di un disegno di prima, anche se è arrivata dopo.
        Rendered last = rendered;
        long end = last.frame() == lastFrame ? last.end() : now;
        late = paced && end - lastFrame > LATE_NANOS ? late + 1 : 0;
        // Mentre lavoro e disegno si sovrappongono un fotogramma comprende l'attesa di quello prima.
        paced = !overlapping();
        lastFrame = now;
        if (late >= (now - overlapUntil < OVERLAP_NANOS ? LATE_AGAIN : LATE_FRAMES)) {
            late = 0;
            overlapUntil = now + OVERLAP_NANOS;
        }
    }

    /**
     * Finito il lavoro di un fotogramma, sul thread JavaFX.
     *
     * @return vero se bisogna segnare quando finisce il suo disegno ({@link #rendered(long)})
     */
    boolean worked() {
        paced &= drawing.getAsBoolean();
        return paced;
    }

    /** Quando è cominciato l'ultimo fotogramma, sul thread JavaFX: dice di chi è un disegno. */
    long started() {
        return lastFrame;
    }

    /**
     * È finito un disegno.
     *
     * @param frame quando è cominciato il suo fotogramma ({@link #started()})
     */
    void rendered(long frame) {
        rendered = new Rendered(frame, clock.getAsLong());
    }

    /** Mette il ritmo dello schermo, se si può. Sul thread JavaFX, prima della prima finestra. */
    public static void install() {
        if (Boolean.parseBoolean(System.getProperty(PROPERTY, "true"))) {
            install(run -> Application.GetApplication().createTimer(run), true);
        }
    }

    /**
     * Come {@link #install()}, con un timer dato: le prove ne usano uno che
     * batte come quello di Windows.
     *
     * @param timer crea il timer che chiama il lavoro dato
     * @param paced falso per il solo cambio del timer, senza correzione
     * @return vero se il timer è stato cambiato
     */
    static boolean install(Function<Runnable, Timer> timer, boolean paced) {
        try {
            Internals fx = new Internals(Toolkit.getToolkit());
            if (!fx.verticalSync()) {
                return false;
            }
            Runnable tick = (Runnable) fx.timerRunnable.get(fx.toolkit);
            if (paced) {
                FramePacing pacing = new FramePacing(fx::drawing, System::nanoTime);
                installed = pacing;
                // Mette in coda un fotogramma, se serve e se non ce n'è già uno.
                Runnable original = tick;
                tick = () -> {
                    if (pacing.tick()) {
                        original.run();
                    }
                };
                Runnable pulse = (Runnable) fx.pulseRunnable.get(fx.toolkit);
                ExecutorService watcher = Executors.newSingleThreadExecutor(
                        Thread.ofPlatform().daemon().name("ritmo-fotogrammi").factory());
                fx.pulseRunnable.setVolatile(fx.toolkit, (Runnable) () -> {
                    pacing.frame();
                    pulse.run();
                    if (pacing.worked()) {
                        CountDownLatch end = fx.end();
                        long frame = pacing.started();
                        watcher.execute(() -> {
                            try {
                                end.await();
                                pacing.rendered(frame);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                        });
                    }
                    if (fx.drawing()) {
                        pacing.drawn();
                    }
                });
            }
            Timer replacement = timer.apply(tick);
            Timer old = (Timer) fx.pulseTimer.get(fx.toolkit);
            replacement.start((int) fx.interval.get(fx.toolkit));
            fx.pulseTimer.setVolatile(fx.toolkit, replacement);
            old.stop();
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            // Un altro JavaFX: i fotogrammi restano al suo ritmo.
            LOG.warn("Ritmo dei fotogrammi: resta quello di JavaFX", e);
            return false;
        }
    }

    /** I campi interni di JavaFX che servono, tutti trovati o nessuno. */
    static final class Internals {
        private static final String QUANTUM = "com.sun.javafx.tk.quantum.";

        final Object toolkit;
        final VarHandle pulseTimer;
        final VarHandle timerRunnable;
        final VarHandle pulseRunnable;
        final VarHandle interval;
        private final MethodHandle collector;
        private final VarHandle remaining;
        private final VarHandle hint;
        private final MethodHandle vsync;
        private final VarHandle systemVsync;

        Internals(Object toolkit) throws ReflectiveOperationException {
            this.toolkit = toolkit;
            Class<?> quantum = type("QuantumToolkit");
            MethodHandles.Lookup in = MethodHandles.privateLookupIn(quantum, MethodHandles.lookup());
            pulseTimer = in.findVarHandle(quantum, "pulseTimer", Timer.class).withInvokeBehavior();
            timerRunnable = in.findVarHandle(quantum, "timerRunnable", Runnable.class).withInvokeBehavior();
            pulseRunnable = in.findVarHandle(quantum, "pulseRunnable", Runnable.class).withInvokeBehavior();
            interval = in.findVarHandle(quantum, "PULSE_INTERVAL", int.class).withInvokeBehavior();
            systemVsync = in.findVarHandle(quantum, "nativeSystemVsync", boolean.class).withInvokeBehavior();
            vsync = in.findVirtual(quantum, "isVsyncEnabled", MethodType.methodType(boolean.class));
            Class<?> paint = type("PaintCollector");
            collector = in.findStatic(paint, "getInstance", MethodType.methodType(paint));
            MethodHandles.Lookup inPaint = MethodHandles.privateLookupIn(paint, MethodHandles.lookup());
            remaining = inPaint.findVarHandle(paint, "allWorkCompletedLatch", CountDownLatch.class).withInvokeBehavior();
            hint = inPaint.findVarHandle(paint, "needsHint", boolean.class).withInvokeBehavior();
        }

        /** Senza inizializzarla: lo fa JavaFX quando parte. */
        private static Class<?> type(String name) throws ClassNotFoundException {
            return Class.forName(QUANTUM + name, false, Toolkit.class.getClassLoader());
        }

        /** Vero se alla fine di un disegno JavaFX fa partire da sé il fotogramma dopo. */
        boolean verticalSync() {
            return !(boolean) systemVsync.get(toolkit) && (boolean) call(vsync, toolkit);
        }

        /** Vero se un disegno è in corso e finendo farà partire il fotogramma dopo. */
        boolean drawing() {
            Object paint = call(collector);
            return (boolean) hint.getVolatile(paint)
                    && ((CountDownLatch) remaining.getVolatile(paint)).getCount() > 0;
        }

        /** Arriva a zero quando finisce il disegno in corso, o l'ultimo se non ce n'è uno. */
        CountDownLatch end() {
            return (CountDownLatch) remaining.getVolatile(call(collector));
        }

        private static Object call(MethodHandle handle, Object... args) {
            try {
                return handle.invokeWithArguments(args);
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
