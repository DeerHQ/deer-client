package deer.client.app.features;

import deer.client.app.Fx;
import deer.client.core.ConnectionProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Le ricerche della finestra «Ricerca nel database», una alla volta e una
 * connessione dopo l'altra. Una ricerca nuova annulla quella in corso e parte
 * subito; della vecchia non arriva più niente a chi ascolta: né risultati già
 * trovati e non ancora mostrati, né avanzamento, né la fine. Lo decide
 * l'identità della ricerca, non un indicatore condiviso.
 *
 * <p>Senza JavaFX: chi ascolta riceve tutto sull'{@code ui} che sceglie (il
 * thread dell'interfaccia, nella finestra). {@link #start}, {@link #cancel} e
 * le domande sullo stato si chiamano da quel thread.
 */
final class SearchRunner {

    /** Chi mostra la ricerca corrente. Si chiama sull'esecutore {@code ui}, solo per la ricerca corrente. */
    interface Listener {
        /** La ricerca passa a una connessione; {@code found} risultati fin qui. */
        void searching(ConnectionProfile profile, int found);

        /** Un risultato. */
        void hit(SearchHit hit);

        /**
         * La ricerca è finita.
         *
         * @param found i risultati, al più il limite
         * @param cancelled vero se annullata con {@link #cancel()}
         * @param limitReached vero se si è fermata al limite
         * @param errors una riga per ogni connessione che ha dato errore
         */
        void finished(int found, boolean cancelled, boolean limitReached, List<String> errors);
    }

    private final SearchProvider provider;
    private final Executor ui;
    private final Listener listener;
    private Run current;

    /**
     * @param provider chi cerca in una connessione
     * @param ui dove chiamare {@code listener} e proseguire con la connessione dopo
     * @param listener chi mostra la ricerca corrente
     */
    SearchRunner(SearchProvider provider, Executor ui, Listener listener) {
        this.provider = Objects.requireNonNull(provider);
        this.ui = Objects.requireNonNull(ui);
        this.listener = Objects.requireNonNull(listener);
    }

    /**
     * Avvia una ricerca. Se ce n'è una in corso, la annulla: il suo lavoro in
     * background si ferma alla prossima lettura e i suoi risultati non
     * arrivano più.
     *
     * @param query che cosa cercare
     * @param profiles dove, nell'ordine
     * @param key ciò che distingue questa ricerca da un'altra (testo, opzioni,
     *     connessioni): lo restituisce {@link #runningKey()}
     */
    void start(SearchQuery query, List<ConnectionProfile> profiles, Object key) {
        if (current != null) {
            current.cancelled.set(true);
        }
        Run run = new Run(query, List.copyOf(profiles), key);
        current = run;
        run.next();
    }

    /** Annulla la ricerca in corso senza farne partire un'altra; la fine arriva a chi ascolta. */
    void cancel() {
        if (current != null) {
            current.cancelled.set(true);
        }
    }

    /** Annulla e dimentica la ricerca in corso: non arriva più niente, nemmeno la fine. */
    void abandon() {
        cancel();
        current = null;
    }

    /** Vero se una ricerca è in corso, anche se annullata e non ancora fermata. */
    boolean running() {
        return current != null;
    }

    /** Vero se la ricerca in corso è stata annullata e aspetta di fermarsi. */
    boolean cancelling() {
        return current != null && current.cancelled.get();
    }

    /** La chiave della ricerca in corso, o {@code null}. */
    Object runningKey() {
        return current == null ? null : current.key;
    }

    /** Una ricerca. È la corrente finché un'altra non la sostituisce o finisce. */
    private final class Run implements SearchProvider.Sink {
        private final SearchQuery query;
        private final List<ConnectionProfile> profiles;
        private final Object key;
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private final AtomicInteger found = new AtomicInteger();
        /** I risultati trovati e non ancora mostrati. */
        private final Queue<SearchHit> pending = new ConcurrentLinkedQueue<>();
        private final List<String> errors = new ArrayList<>();
        private int index;

        Run(SearchQuery query, List<ConnectionProfile> profiles, Object key) {
            this.query = query;
            this.profiles = profiles;
            this.key = key;
        }

        /** Sull'esecutore {@code ui}: la connessione dopo, o la fine. */
        void next() {
            if (current != this) {
                return;
            }
            if (cancelled.get() || index >= profiles.size() || found.get() >= query.limit()) {
                finish();
                return;
            }
            ConnectionProfile p = profiles.get(index++);
            listener.searching(p, found.get());
            provider.search(p, query, this).whenComplete((v, e) -> ui.execute(() -> {
                if (e != null && current == this && !cancelled.get()) {
                    errors.add(p.name() + ": " + Fx.message(e));
                }
                next();
            }));
        }

        @Override
        public boolean accept(SearchHit hit) {
            if (cancelled.get()) {
                return false;
            }
            int n = found.incrementAndGet();
            if (n > query.limit()) {
                return false;
            }
            pending.add(hit);
            ui.execute(this::showPending);
            return n < query.limit();
        }

        /** Sull'esecutore {@code ui}. Una ricerca sostituita non mostra più niente, neanche ciò che aveva trovato. */
        private void showPending() {
            if (current != this) {
                return;
            }
            for (SearchHit hit = pending.poll(); hit != null; hit = pending.poll()) {
                listener.hit(hit);
            }
        }

        @Override
        public boolean cancelled() {
            return cancelled.get();
        }

        private void finish() {
            // Una ricerca breve può finire prima che i suoi risultati, in coda per la finestra, siano mostrati.
            showPending();
            current = null;
            int n = Math.min(found.get(), query.limit());
            listener.finished(n, cancelled.get(), !cancelled.get() && found.get() >= query.limit(),
                    List.copyOf(errors));
        }
    }
}
