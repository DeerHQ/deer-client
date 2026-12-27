package deer.client.driver.live;

import deer.client.app.grid.ResultMemory;
import deer.client.app.grid.ResultPager;
import deer.client.db.ExecutionResult;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * Un utente che scorre un risultato, senza finestra: tiene la regola
 * di prelettura di {@code ResultsView} con le sue stesse classi,
 * {@link ResultPager} (una richiesta in volo) e {@link ResultMemory} (il
 * limite di memoria), e misura le <em>attese</em>.
 *
 * <p>Un'attesa è il tempo tra il momento in cui l'ultima riga in vista è
 * l'ultima caricata e quello in cui arriva la pagina dopo. Se la pagina
 * arriva prima che l'utente sia in fondo, l'attesa di quella pagina è 0.
 *
 * <p>L'utente scende di {@code rowsPerSecond} righe al secondo; con 0 salta
 * in fondo appena arriva ogni pagina (come con il tasto Fine), e l'attesa è
 * allora tutto il tempo della pagina: è il caso peggiore. Al limite di
 * memoria la prelettura si ferma, come nella vista: arrivato in fondo
 * l'utente preme «Carica comunque», senza che il suo tempo di reazione conti.
 *
 * <p>Tutto avviene sul thread di chi chiama {@link #read}, che fa la parte
 * del thread dell'interfaccia. Non c'è disegno: il costo di mostrare le
 * righe non è compreso.
 */
final class GridReader {
    /** Le righe in vista all'inizio: una griglia alta circa 960 pixel. */
    static final int VIEWPORT = 40;

    /** Il tempo e la coda del thread dell'interfaccia; finto nelle prove. */
    interface UiLoop extends Executor {
        long nanoTime();

        /**
         * Esegue ciò che è in coda, o aspetta che arrivi qualcosa, al più fino a {@code deadline}.
         *
         * @return falso se è scaduto il tempo senza eseguire niente
         */
        boolean await(long deadline) throws InterruptedException;
    }

    /** Che cosa è successo durante lo scorrimento. */
    static final class Outcome {
        /** L'attesa a ogni pagina dopo la prima, in nanosecondi; 0 se è arrivata in tempo. */
        final List<Long> waits = new ArrayList<>();
        /** Le righe caricate a ogni «Carica comunque». */
        final List<Long> limitAt = new ArrayList<>();
        /** Le attese delle pagine chieste con «Carica comunque»: sono anche in {@link #waits}. */
        final List<Long> waitsAtLimit = new ArrayList<>();
        long rows;
        long estimatedBytes;
        long nanos;
    }

    private final UiLoop ui;
    private final ResultMemory memory;
    private final double rowsPerNano;
    private final long pageTimeout;
    private final Consumer<ExecutionResult.Rows> onPage;
    private final Outcome out = new Outcome();
    private boolean hasMore;
    private double position;
    private long positionAt;
    /** Da quando l'utente è in fondo alle righe caricate, o -1. */
    private long atEndSince = -1;
    private boolean askedAtLimit;
    private Throwable failure;

    /**
     * @param rowsPerSecond la velocità dell'utente; 0 per chi salta sempre in fondo
     * @param pageTimeout quanto aspettare una pagina prima di rinunciare, in nanosecondi
     * @param onPage riceve ogni pagina arrivata, la prima compresa
     */
    GridReader(UiLoop ui, ResultMemory memory, double rowsPerSecond, long pageTimeout,
            Consumer<ExecutionResult.Rows> onPage) {
        this.ui = ui;
        this.memory = memory;
        this.rowsPerNano = rowsPerSecond / 1e9;
        this.pageTimeout = pageTimeout;
        this.onPage = onPage;
    }

    /** Scorre da {@code first}, già arrivata, fino all'ultima riga che {@code source} dà. */
    Outcome read(ExecutionResult.Rows first, ResultPager.Source source) throws Exception {
        long start = ui.nanoTime();
        ResultPager pager = new ResultPager(source, ui, this::arrived, e -> failure = e);
        int pageRows = Math.max(1, first.rows().size());
        add(first);
        position = Math.min(VIEWPORT, out.rows);
        positionAt = start;
        try {
            while (hasMore) {
                advance(ui.nanoTime());
                if (!pager.inFlight()) {
                    // La stessa condizione di ResultsView: canPrefetch e prefetchIfNear; e loadNext in fondo.
                    if (memory.exceeded()) {
                        if (atEndSince >= 0) {
                            out.limitAt.add(out.rows);
                            memory.allowMore();
                            askedAtLimit = true;
                            pager.request(pageRows);
                        }
                    } else if (position >= out.rows * ResultPager.PREFETCH_AT) {
                        pager.request(pageRows);
                    }
                }
                if (atEndSince >= 0) {
                    if (!ui.await(ui.nanoTime() + pageTimeout)) {
                        throw new IllegalStateException("nessuna pagina in " + pageTimeout / 1_000_000_000L
                                + " secondi, dopo " + out.rows + " righe");
                    }
                } else {
                    double target = pager.inFlight() || memory.exceeded() ? out.rows
                            : Math.ceil(out.rows * ResultPager.PREFETCH_AT);
                    ui.await(positionAt + (long) Math.ceil((target - position) / rowsPerNano));
                }
                if (failure != null) {
                    throw new IllegalStateException("pagina non letta dopo " + out.rows + " righe: "
                            + failure.getMessage(), failure);
                }
            }
        } finally {
            pager.cancel();
            out.nanos = ui.nanoTime() - start;
        }
        return out;
    }

    /** Quello che è successo fin qui, anche dopo un errore. */
    Outcome soFar() {
        return out;
    }

    private void add(ExecutionResult.Rows page) {
        out.rows += page.rows().size();
        hasMore = page.hasMore();
        memory.add(page.rows());
        out.estimatedBytes = memory.bytes();
        onPage.accept(page);
    }

    private void arrived(ExecutionResult.Rows page) {
        long now = ui.nanoTime();
        advance(now);
        long wait = atEndSince >= 0 ? now - atEndSince : 0;
        out.waits.add(wait);
        if (askedAtLimit) {
            out.waitsAtLimit.add(wait);
            askedAtLimit = false;
        }
        atEndSince = -1;
        add(page);
        positionAt = now;
    }

    /** Porta l'utente dove è arrivato adesso, senza superare le righe caricate. */
    private void advance(long now) {
        if (atEndSince >= 0) {
            return;
        }
        double moved = rowsPerNano <= 0 ? Double.POSITIVE_INFINITY : (now - positionAt) * rowsPerNano;
        if (position + moved >= out.rows) {
            // Il momento esatto in cui è arrivato in fondo, non quello in cui ce ne siamo accorti.
            atEndSince = rowsPerNano <= 0 ? positionAt
                    : Math.min(now, positionAt + (long) ((out.rows - position) / rowsPerNano));
            position = out.rows;
        } else {
            position += moved;
        }
        positionAt = now;
    }
}
