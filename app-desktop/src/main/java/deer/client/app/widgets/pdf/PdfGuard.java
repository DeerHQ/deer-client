package deer.client.app.widgets.pdf;

import deer.client.app.widgets.pdf.PdfProblem.Kind;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * I limiti di un lavoro su un PDF: tempo, byte prodotti, annullamento. Chi legge,
 * decomprime e disegna lo chiede con {@link #current()}, perché PDFBox non lascia
 * passare un argomento. PDFBox ignora molte eccezioni e va avanti: il primo
 * motivo resta, ed esce di nuovo a ogni controllo.
 */
final class PdfGuard {
    /** I byte letti e decompressi in tutto da un lavoro solo, al massimo. */
    static final long MAX_TOTAL = 512L << 20;
    private static final long MAX_NANOS = TimeUnit.SECONDS.toNanos(20);
    /** Ogni quanti byte si guarda se fermarsi. */
    private static final int STEP = 64 * 1024;

    private static final ThreadLocal<PdfGuard> CURRENT = new ThreadLocal<>();

    private final BooleanSupplier cancelled;
    private final long start = System.nanoTime();
    private PdfProblem failure;
    private long total;
    private int unchecked;

    PdfGuard(BooleanSupplier cancelled) {
        this.cancelled = cancelled;
    }

    /** I limiti del lavoro in corso su questo thread, o {@code null}. */
    static PdfGuard current() {
        return CURRENT.get();
    }

    void enter() {
        CURRENT.set(this);
    }

    static void leave() {
        CURRENT.remove();
    }

    /** Perché il lavoro si è fermato, o {@code null}. */
    PdfProblem failure() {
        return failure;
    }

    /** Ferma il lavoro se non serve più, se dura troppo o se si era già fermato. */
    void check() throws PdfProblem {
        if (failure != null) {
            throw failure;
        }
        if (cancelled.getAsBoolean()) {
            throw fail(Kind.CANCELLED);
        }
        if (System.nanoTime() - start > MAX_NANOS) {
            throw fail(Kind.TOO_SLOW);
        }
    }

    /** Segna altri {@code bytes} byte in memoria. */
    void count(long bytes) throws PdfProblem {
        total += bytes;
        if (total > MAX_TOTAL) {
            throw fail(Kind.TOO_LARGE);
        }
        step((int) Math.min(bytes, STEP));
    }

    /** Un passo che costa poco: il controllo si fa solo ogni tanto. */
    void step(int cost) throws PdfProblem {
        unchecked += cost;
        if (failure != null || unchecked >= STEP) {
            unchecked = 0;
            check();
        }
    }

    /** Ferma il lavoro per {@code kind}, se non era già fermo; da lanciare. */
    PdfProblem fail(Kind kind) {
        if (failure == null) {
            failure = new PdfProblem(kind, null);
        }
        return failure;
    }
}
