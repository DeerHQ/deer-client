package deer.client.app.grid;

import deer.client.app.FramePacing;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * Restituisce al sistema la memoria di un risultato pesante che non si mostra
 * più.
 *
 * <p>Con l'app ferma G1 non fa cicli da sé: la memoria di un risultato da un
 * milione di righe resta al processo anche quando le righe non ci sono più.
 * Qualche secondo dopo che una griglia ne ha lasciato uno, qui si chiede un
 * solo GC completo, che riduce l'heap. Con i risultati normali non succede
 * nulla, e a riposo non c'è lavoro periodico.
 *
 * <p>Il GC ferma l'applicazione per un tempo che cresce con gli oggetti vivi:
 * per questo si fa solo se l'heap è grande, e non si ripete finché non è
 * cresciuto della metà rispetto a quello che l'ultimo GC ha lasciato. E se
 * intanto si sta scorrendo o scrivendo, aspetta che la finestra sia ferma.
 */
public final class HeapReturn {
    private static final long MB = 1024L * 1024L;
    /** Da quanta memoria stimata in griglia un risultato è pesante. */
    static final long HEAVY_RESULT = 64 * MB;
    /** Sotto questa dimensione dell'heap non vale la pena fermare l'applicazione. */
    static final long LARGE_HEAP = 512 * MB;
    /** L'attesa: chi esegue una query dopo l'altra non si ferma a ognuna. */
    static final long DELAY_SECONDS = 10;
    /** Ogni quanto si riguarda se la finestra è ferma. */
    static final long RETRY_SECONDS = 2;

    private static final class Shared {
        private static final ScheduledExecutorService LATER = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon().name("memoria-restituita").factory());
        private static final HeapReturn INSTANCE =
                new HeapReturn(LATER, Runtime.getRuntime()::totalMemory, FramePacing::moving, System::gc);
    }

    private final ScheduledExecutorService later;
    private final LongSupplier heapSize;
    private final BooleanSupplier moving;
    private final Runnable collect;
    private ScheduledFuture<?> pending;
    private long leftByLast;

    HeapReturn(ScheduledExecutorService later, LongSupplier heapSize, BooleanSupplier moving, Runnable collect) {
        this.later = later;
        this.heapSize = heapSize;
        this.moving = moving;
        this.collect = collect;
    }

    /**
     * Una griglia lascia un risultato.
     *
     * @param bytes la memoria stimata delle righe che teneva
     * @param heldByDriver vero se il driver teneva in memoria tutto il risultato
     */
    public static void resultReleased(long bytes, boolean heldByDriver) {
        if (heavy(bytes, heldByDriver)) {
            Shared.INSTANCE.schedule();
        }
    }

    /** Vero se lasciare questo risultato può liberare molta memoria; quella del driver non si conosce. */
    static boolean heavy(long bytes, boolean heldByDriver) {
        return heldByDriver || bytes >= HEAVY_RESULT;
    }

    /** Tra qualche secondo guarda l'heap; una richiesta nuova sostituisce quella in attesa. */
    void schedule() {
        schedule(DELAY_SECONDS);
    }

    private synchronized void schedule(long seconds) {
        if (pending != null) {
            pending.cancel(false);
        }
        pending = later.schedule(this::collectIfLarge, seconds, TimeUnit.SECONDS);
    }

    /** Chiede il GC se l'heap è grande e cresciuto dall'ultima volta. */
    void collectIfLarge() {
        long size = heapSize.getAsLong();
        if (size < LARGE_HEAP || size < leftByLast + leftByLast / 2) {
            return;
        }
        if (moving.getAsBoolean()) {
            schedule(RETRY_SECONDS);
            return;
        }
        collect.run();
        leftByLast = heapSize.getAsLong();
    }
}
