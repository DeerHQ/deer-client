package deer.client.app.grid;

import deer.client.core.SimulationMode;
import deer.client.db.ExecutionResult;
import deer.client.engine.DatabaseSession;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * Le pagine successive di un risultato mostrato in una griglia: una sola
 * richiesta in volo per risultato, e niente più dopo che il risultato è
 * stato sostituito.
 *
 * <p>La griglia chiede una pagina quando l'utente lo dice o, in anticipo,
 * quando la vista si avvicina alla fine delle righe caricate. La richiesta
 * parte verso la {@link Source}, che legge fuori dal thread dell'interfaccia,
 * e finché non torna ogni altra richiesta è rifiutata: chi scorre più in
 * fretta di quanto le righe arrivano non mette richieste in coda.
 *
 * <p>{@link #cancel()} è per il risultato che non si mostra più (un'altra
 * esecuzione, la scheda chiusa): una pagina che arriva dopo si butta, e la
 * sorgente chiude il suo cursore.
 *
 * <p>Tutti i metodi si chiamano dal thread dell'interfaccia; le risposte
 * tornano lì attraverso l'{@link Executor} dato.
 */
public final class ResultPager {
    /**
     * Quando l'ultima riga in vista supera questa parte delle righe caricate,
     * la griglia chiede la pagina successiva in anticipo. La usa anche il
     * banco che scorre un milione di righe su ogni motore ({@code drivers/live-tests}).
     */
    public static final double PREFETCH_AT = 0.75;

    /** Da dove arrivano le pagine di un risultato. */
    public interface Source {
        /**
         * Chiede la pagina successiva. Non aspetta: legge altrove.
         *
         * @param rows le righe da leggere, al più
         * @return la pagina, con {@code hasMore} falso se è l'ultima
         */
        CompletableFuture<ExecutionResult.Rows> next(int rows);

        /** Vero quando la simulazione sospende la lettura di un risultato reale. */
        default boolean blockedBySimulation() {
            return false;
        }

        /** Il risultato non si mostra più: le letture in coda non servono e il cursore si chiude. */
        default void close() {}

        /**
         * Vero se il driver ha già in memoria tutto il risultato, anche le
         * righe che la griglia non ha ancora chiesto
         * ({@link DatabaseSession#driverHoldsWholeResult()}).
         */
        default boolean wholeResultInDriver() {
            return false;
        }

        /**
         * Finisce quando il resto di un risultato letto a blocchi è stato
         * portato tutto in memoria ({@link DatabaseSession#wholeResultLoaded}).
         * Per predefinito non finisce mai.
         */
        default CompletableFuture<Void> wholeResultLater() {
            return new CompletableFuture<>();
        }

        /**
         * Si leggeranno tutte le righe, una pagina dopo l'altra: la sorgente può
         * portarle nel client insieme ({@link DatabaseSession#wantWholeResult}).
         * Per predefinito non fa niente.
         */
        default void wantWholeResult() {}
    }

    private final Source source;
    private final Executor ui;
    private final Consumer<ExecutionResult.Rows> onPage;
    private final Consumer<Throwable> onError;
    private boolean inFlight;
    private boolean cancelled;
    private int requests;

    /**
     * @param source da dove arrivano le pagine
     * @param ui esegue sul thread dell'interfaccia
     * @param onPage riceve ogni pagina arrivata, sul thread dell'interfaccia
     * @param onError riceve l'errore di una richiesta fallita, sul thread dell'interfaccia
     */
    public ResultPager(Source source, Executor ui, Consumer<ExecutionResult.Rows> onPage,
            Consumer<Throwable> onError) {
        this.source = source;
        this.ui = ui;
        this.onPage = onPage;
        this.onError = onError;
    }

    /**
     * Le pagine del cursore di un risultato della sessione
     * ({@link ExecutionResult.Rows#cursor()}): mai quelle di un altro
     * risultato, anche se nel frattempo la connessione ha eseguito altro.
     */
    public static Source cursor(DatabaseSession session, long cursor) {
        // Lo stato di quando il risultato è stato letto: un auto-commit cambiato dopo non lo cambia.
        boolean wholeInDriver = session.driverHoldsWholeResult(cursor);
        CompletableFuture<Void> loaded = session.wholeResultLoaded(cursor);
        return new Source() {
            @Override
            public boolean wholeResultInDriver() {
                return wholeInDriver;
            }

            @Override
            public CompletableFuture<Void> wholeResultLater() {
                return loaded;
            }

            @Override
            public void wantWholeResult() {
                session.wantWholeResult(cursor);
            }

            @Override
            public CompletableFuture<ExecutionResult.Rows> next(int rows) {
                return session.fetchMore(cursor, rows, 0);
            }

            @Override
            public boolean blockedBySimulation() {
                return SimulationMode.isOn(session.profile().id());
            }

            @Override
            public void close() {
                session.releaseCursor(cursor);
            }
        };
    }

    /**
     * Chiede la pagina successiva, se non ce n'è già una in volo.
     *
     * @param rows le righe da leggere, al più
     * @return vero se la richiesta è partita; falso se un'altra è in volo o il risultato è stato lasciato
     */
    public boolean request(int rows) {
        if (inFlight || cancelled) {
            return false;
        }
        inFlight = true;
        requests++;
        CompletableFuture<ExecutionResult.Rows> page;
        try {
            page = source.next(rows);
        } catch (RuntimeException e) {
            page = CompletableFuture.failedFuture(e);
        }
        page.whenComplete((value, failure) -> ui.execute(() -> {
            inFlight = false;
            if (cancelled) {
                return;
            }
            if (failure == null) {
                onPage.accept(value);
            } else {
                onError.accept(unwrap(failure));
            }
        }));
        return true;
    }

    private static Throwable unwrap(Throwable t) {
        Throwable cur = t;
        while ((cur instanceof java.util.concurrent.CompletionException
                || cur instanceof java.util.concurrent.ExecutionException) && cur.getCause() != null) {
            cur = cur.getCause();
        }
        return cur;
    }

    /** Dice alla sorgente che le pagine si chiederanno tutte ({@link Source#wantWholeResult}). */
    public void wantWholeResult() {
        if (!cancelled) {
            source.wantWholeResult();
        }
    }

    /** Vero mentre una pagina è stata chiesta e non è ancora tornata. */
    public boolean inFlight() {
        return inFlight;
    }

    /** Vero quando la sorgente reale è sospesa dalla simulazione della sua connessione. */
    public boolean blockedBySimulation() {
        return source.blockedBySimulation();
    }

    /** Vero dopo {@link #cancel()}. */
    public boolean cancelled() {
        return cancelled;
    }

    /** Quante richieste sono partite davvero verso la sorgente. */
    public int requests() {
        return requests;
    }

    /**
     * Il risultato non si mostra più: nessuna richiesta parte da qui in poi,
     * la pagina in volo si butta quando arriva e la sorgente chiude il
     * cursore. Chiamarlo due volte non fa niente.
     */
    public void cancel() {
        if (cancelled) {
            return;
        }
        cancelled = true;
        source.close();
    }
}
