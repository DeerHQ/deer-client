package deer.client.app;

import deer.client.app.network.CommandConfirm;
import deer.client.app.network.RouteSecretsPrompt;
import deer.client.app.shell.LocalCatalog;
import deer.client.app.shell.MetadataIndex;
import deer.client.connections.NetworkProfileStore;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.core.Secret;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.engine.ConnectAttempt;
import deer.client.engine.ConnectCancelledException;
import deer.client.engine.DatabaseSession;
import deer.client.engine.MetadataCache;
import deer.client.engine.RouteSecrets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Le connessioni aperte: una per profilo, condivisa dagli editor che la
 * usano, e, per i profili che lo chiedono, una per ogni editor SQL, con la sua
 * transazione (ADR 0007). Sul thread dell'interfaccia chiede la password e il
 * download del driver, se mancano; li cerca e apre la connessione in background.
 *
 * <p>Un'apertura in corso si può annullare ({@link #cancelConnect}): ciò che
 * si era aperto a metà si chiude e il profilo si può riaprire subito.
 */
public final class SessionManager {
    private static final Logger LOG = LoggerFactory.getLogger(SessionManager.class);
    /** Poco più di quanto il motore aspetta che il server fermi una query d'avvio (5 secondi). */
    private static final int STARTUP_STOP_SECONDS = 7;

    /** Chi possiede una connessione sua: un editor SQL. */
    public interface EditorOwner {
        /**
         * Il titolo dell'editor, per dire all'utente di quale connessione si parla.
         *
         * @return il titolo
         */
        String editorTitle();
    }

    /** Un'apertura in corso. Annullarla e registrarne il risultato si escludono, sotto il suo lock. */
    static final class Opening {
        /** Il profilo com'era quando si è chiesto di aprire, prima di policy e profilo di rete. */
        private final ConnectionProfile requested;
        private final ConnectionProfile profile;
        final CompletableFuture<DatabaseSession> future = new CompletableFuture<>();
        private volatile ConnectAttempt attempt = new ConnectAttempt();
        private boolean cancelled;
        /** Quante volte è stata chiesta e non lasciata; sul thread dell'interfaccia. */
        private int requests = 1;

        Opening(ConnectionProfile requested, ConnectionProfile profile) {
            this.requested = requested;
            this.profile = profile;
        }

        ConnectAttempt attempt() {
            return attempt;
        }

        /**
         * Annulla. Se una query d'avvio può avere scritto l'apertura resta in corso
         * finché il server non l'ha fermata, al massimo per 5 secondi: si può riprovare
         * solo quando l'utente ha avuto l'avviso.
         */
        synchronized void cancel() {
            cancelled = true;
            attempt.cancel();
            if (attempt.startupWarning().isEmpty()) {
                finishCancelled();
            }
        }

        void finishCancelled() {
            future.completeExceptionally(new ConnectCancelledException(I18n.t("connect.cancelled")));
        }

        /** Un'altra apertura al posto di quella finita con la password scaduta; falso se è annullata. */
        synchronized boolean renew() {
            if (cancelled || future.isDone()) {
                return false;
            }
            attempt = new ConnectAttempt();
            return true;
        }

        /**
         * Registra la sessione e la consegna.
         *
         * @return falso se l'apertura è già annullata: la sessione è da chiudere
         */
        synchronized boolean deliver(DatabaseSession session, Consumer<DatabaseSession> opened) {
            if (cancelled || future.isDone()) {
                return false;
            }
            opened.accept(session);
            future.complete(session);
            return true;
        }
    }

    private final AppContext app;
    private final Map<String, DatabaseSession> open = new ConcurrentHashMap<>();
    private final Map<String, Opening> opening = new ConcurrentHashMap<>();
    private final Map<EditorOwner, DatabaseSession> editors = new ConcurrentHashMap<>();
    private final Map<EditorOwner, Opening> editorOpening = new ConcurrentHashMap<>();
    /** Le transazioni che si stanno chiudendo per disconnettersi. Solo sul thread JavaFX. */
    private final Map<DatabaseSession, CompletableFuture<Void>> settling = new java.util.WeakHashMap<>();
    /** Il profilo con cui si è chiesta ogni sessione: dice se nel frattempo è cambiato. */
    private final Map<DatabaseSession, ConnectionProfile> openedFrom =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    /** Le connessioni delle attività in corso: non sono di nessun editor e nessuno le conferma a mano. */
    private final java.util.Set<DatabaseSession> tasks = ConcurrentHashMap.newKeySet();
    private final List<Consumer<String>> listeners = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final List<BiConsumer<DatabaseSession, DatabaseSession.TransactionChange>> transactionListeners =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    /** I metadati letti, uno per profilo e condivisi da navigator e schede. */
    private final Map<String, MetadataCache> metadataCaches = new ConcurrentHashMap<>();

    SessionManager(AppContext app) {
        this.app = app;
    }

    /** Riceve l'id del profilo ogni volta che una connessione comincia ad aprirsi, si apre o si chiude. */
    public void addListener(Consumer<String> listener) {
        listeners.add(listener);
    }

    /**
     * I metadati letti del profilo, condivisi da navigator, schede, editor
     * delle celle e analisi: lo stesso catalogo e gli stessi nodi si leggono
     * una volta sola. Si svuotano quando una sessione del profilo esegue un
     * DDL ({@link DatabaseSession#onSchemaChange}) e quando la connessione
     * del profilo si chiude.
     *
     * <p>L'età massima viene dalle preferenze ({@link Settings.Connections#metadataMinutes()}) e si
     * legge a ogni richiesta: cambiarla vale subito anche per le cache già create.
     */
    public MetadataCache metadataCache(String profileId) {
        return metadataCaches.computeIfAbsent(profileId, id -> new MetadataCache(metadataMaxAge(app::settings)));
    }

    /**
     * L'età massima dei metadati letta dalle preferenze di adesso, per {@link MetadataCache}: il
     * motore non conosce le preferenze dell'applicazione.
     *
     * @param settings le preferenze correnti, lette a ogni chiamata
     */
    static java.util.function.Supplier<java.time.Duration> metadataMaxAge(
            java.util.function.Supplier<Settings> settings) {
        return () -> {
            Settings s = settings.get();
            return s == null || s.connections() == null ? MetadataCache.MAX_AGE
                    : s.connections().metadataMaxAge();
        };
    }

    /**
     * Toglie chi ascolta. Chi vive meno dell'applicazione, come una scheda,
     * lo chiama quando si chiude: altrimenti l'elenco la tiene viva.
     */
    public void removeListener(Consumer<String> listener) {
        listeners.remove(listener);
    }

    /** Quanti ascoltano, per le prove. */
    int listenerCount() {
        return listeners.size();
    }

    /**
     * Riceve, sul thread dell'interfaccia, la sessione aperta la cui transazione è cambiata e che
     * cosa è cambiato: chi mostra «transazione aperta» si aggiorna anche se il commit è partito
     * da un'altra scheda. Come per {@link #addListener}, chi si chiude deve togliersi.
     */
    public void addTransactionListener(BiConsumer<DatabaseSession, DatabaseSession.TransactionChange> listener) {
        transactionListeners.add(listener);
    }

    /** Toglie chi ascolta le transazioni. */
    public void removeTransactionListener(BiConsumer<DatabaseSession, DatabaseSession.TransactionChange> listener) {
        transactionListeners.remove(listener);
    }

    public Optional<DatabaseSession> session(String profileId) {
        return Optional.ofNullable(open.get(profileId));
    }

    public boolean isOpen(String profileId) {
        return open.containsKey(profileId);
    }

    /** Vero se una connessione del profilo (condivisa o di un editor) si sta aprendo. */
    public boolean isConnecting(String profileId) {
        return opening.containsKey(profileId)
                || editorOpening.values().stream().anyMatch(o -> o.profile.id().equals(profileId));
    }

    /** I profili con un'apertura in corso, senza ripetizioni. */
    public List<ConnectionProfile> connecting() {
        Map<String, ConnectionProfile> out = new java.util.LinkedHashMap<>();
        opening.values().forEach(o -> out.putIfAbsent(o.profile.id(), o.profile));
        editorOpening.values().forEach(o -> out.putIfAbsent(o.profile.id(), o.profile));
        return List.copyOf(out.values());
    }

    /**
     * Annulla le aperture in corso del profilo, condivisa e degli editor:
     * chi le aspetta riceve {@link ConnectCancelledException}, e ciò che si
     * era aperto a metà (tunnel, socket) si chiude.
     *
     * @return vero se c'era un'apertura da annullare
     */
    public boolean cancelConnect(String profileId) {
        boolean any = false;
        Opening shared = opening.get(profileId);
        if (shared != null) {
            shared.cancel();
            any = true;
        }
        for (Opening o : List.copyOf(editorOpening.values())) {
            if (o.profile.id().equals(profileId)) {
                o.cancel();
                any = true;
            }
        }
        return any;
    }

    /** Annulla ogni apertura in corso. */
    public void cancelAllConnects() {
        connecting().forEach(p -> cancelConnect(p.id()));
    }

    /**
     * Vero se l'errore è un annullamento chiesto dall'utente (alla password o
     * durante l'apertura): non va mostrato come un errore.
     */
    public static boolean cancelled(Throwable error) {
        return ConnectCancelledException.is(error);
    }

    /**
     * Vero se la connessione è stata modificata dopo che chi la chiede ne ha preso il profilo: aprirla
     * porterebbe al database di prima, o a scrivere in quello nuovo le righe lette dal vecchio.
     * Un profilo che non è nell'elenco, come quello di un file temporaneo, non è mai superato.
     */
    public boolean outdated(ConnectionProfile profile) {
        return app.connections().byId(profile.id()).filter(now -> !now.opensLike(profile)).isPresent();
    }

    /** Il rifiuto per un profilo superato. */
    private static CompletableFuture<DatabaseSession> refuseOutdated(ConnectionProfile profile) {
        return CompletableFuture.failedFuture(new DatabaseException(I18n.t("connect.outdated", profile.name())));
    }

    /** Vero se la sessione è stata aperta con le impostazioni di questo profilo. */
    private boolean openedLike(DatabaseSession session, ConnectionProfile profile) {
        ConnectionProfile from = openedFrom.get(session);
        return from == null || from.opensLike(profile);
    }

    /**
     * Apre la connessione o restituisce quella già aperta. Rifiuta un profilo superato ({@link #outdated});
     * una sessione aperta prima di una modifica, per esempio arrivata dalla sincronizzazione, si chiude
     * e si riapre. Va chiamato dal thread dell'interfaccia.
     */
    public CompletableFuture<DatabaseSession> connect(ConnectionProfile profile) {
        if (outdated(profile)) {
            return refuseOutdated(profile);
        }
        DatabaseSession existing = open.get(profile.id());
        if (existing != null) {
            if (openedLike(existing, profile)) {
                return CompletableFuture.completedFuture(existing);
            }
            if (!disconnect(profile.id())) {
                return refused();
            }
        }
        Opening pending = opening.get(profile.id());
        if (pending != null) {
            if (pending.requested.opensLike(profile)) {
                pending.requests++;
                return pending.future;
            }
            pending.cancel();
        }
        return start(profile, s -> open.put(profile.id(), s), o -> opening.put(profile.id(), o),
                o -> opening.remove(profile.id(), o));
    }

    /**
     * Apre una connessione nuova solo per chi la chiede, con una transazione
     * sua: non è quella condivisa né quella di un editor, e la chiude chi la
     * riceve. Va chiamato dal thread dell'interfaccia.
     *
     * @param profile il profilo da aprire
     * @param title a che cosa serve
     * @return la sessione aperta
     */
    public CompletableFuture<DatabaseSession> connectDedicated(ConnectionProfile profile, String title) {
        // Un oggetto nuovo a ogni richiesta: serve a poter annullare l'apertura con le altre.
        EditorOwner owner = new EditorOwner() {
            @Override
            public String editorTitle() {
                return title;
            }
        };
        return start(profile, s -> { }, o -> editorOpening.put(owner, o), o -> editorOpening.remove(owner, o));
    }

    /**
     * Chi ha chiamato {@link #connect} non aspetta più l'apertura: si annulla
     * solo se non l'ha chiesta nessun altro, come un editor sulla stessa
     * connessione condivisa. Le aperture degli editor non si toccano. Va
     * chiamato una volta per richiesta, dal thread dell'interfaccia.
     *
     * @param requested ciò che {@link #connect} ha restituito
     */
    public void leaveConnect(CompletableFuture<DatabaseSession> requested) {
        for (Opening o : List.copyOf(opening.values())) {
            if (o.future == requested && --o.requests == 0) {
                o.cancel();
            }
        }
    }

    // ------------------------------------------------------- connessioni per editor

    /**
     * Vero se gli editor del profilo aprono ognuno una connessione sua: lo
     * dice il profilo, o le preferenze se il profilo non sceglie.
     */
    public boolean perEditor(ConnectionProfile profile) {
        return switch (profile.options().editorConnection()) {
            case SHARED -> false;
            case PER_EDITOR -> true;
            case DEFAULT -> app.settings().connections().editorConnection();
        };
    }

    /**
     * La connessione che l'editor usa per il profilo: la sua, aperta se
     * serve, o quella condivisa del profilo. Va chiamato dal thread
     * dell'interfaccia.
     */
    public CompletableFuture<DatabaseSession> connectEditor(EditorOwner editor, ConnectionProfile profile) {
        if (!perEditor(profile)) {
            return connect(profile);
        }
        if (outdated(profile)) {
            return refuseOutdated(profile);
        }
        DatabaseSession existing = editors.get(editor);
        if (existing != null && existing.profile().id().equals(profile.id())) {
            if (openedLike(existing, profile)) {
                return CompletableFuture.completedFuture(existing);
            }
            if (!releaseEditor(editor)) {
                return refused();
            }
            existing = null;
        }
        Opening pending = editorOpening.get(editor);
        if (pending != null && pending.requested.opensLike(profile)) {
            return pending.future;
        }
        if (pending != null) {
            pending.cancel();
        }
        if (existing != null) {
            // Un altro profilo: l'editor ha già chiesto che cosa fare della transazione.
            editors.remove(editor, existing);
            app.background().execute(existing::close);
        }
        return start(profile, s -> editors.put(editor, s), o -> editorOpening.put(editor, o),
                o -> editorOpening.remove(editor, o));
    }

    /**
     * Una connessione nuova per un'attività: separata da quella condivisa
     * e da quelle degli editor, con la sua transazione. La chiude chi la chiede,
     * con {@link #releaseTask}. Va chiamato dal thread dell'interfaccia.
     */
    public CompletableFuture<DatabaseSession> connectTask(ConnectionProfile profile) {
        // Fra le aperture degli editor, così si vede e si annulla come le altre.
        EditorOwner owner = new EditorOwner() {
            @Override
            public String editorTitle() {
                return "";
            }
        };
        return start(profile, tasks::add, o -> editorOpening.put(owner, o), o -> editorOpening.remove(owner, o));
    }

    /** Chiude la connessione di un'attività finita, senza domande: aspetta il database, non il thread JavaFX. */
    public void releaseTask(DatabaseSession session) {
        if (tasks.remove(session)) {
            session.close();
        }
    }

    /** Quante connessioni di attività sono aperte, per le prove. */
    public int taskSessions() {
        return tasks.size();
    }

    /**
     * La connessione aperta che l'editor usa per il profilo, se c'è: la sua
     * o quella condivisa.
     */
    public Optional<DatabaseSession> editorSession(EditorOwner editor, ConnectionProfile profile) {
        if (!perEditor(profile)) {
            return session(profile.id());
        }
        return Optional.ofNullable(editors.get(editor)).filter(s -> s.profile().id().equals(profile.id()));
    }

    /** Vero se l'editor ha un'apertura in corso, sua o della connessione condivisa che usa. */
    public boolean isConnecting(EditorOwner editor, ConnectionProfile profile) {
        return perEditor(profile) ? editorOpening.containsKey(editor) : opening.containsKey(profile.id());
    }

    /**
     * Annulla l'apertura in corso per l'editor: la sua, o quella condivisa
     * del profilo.
     *
     * @return vero se c'era un'apertura da annullare
     */
    public boolean cancelConnect(EditorOwner editor, ConnectionProfile profile) {
        Opening o = perEditor(profile) ? editorOpening.get(editor) : opening.get(profile.id());
        if (o == null) {
            return false;
        }
        o.cancel();
        return true;
    }

    /**
     * Chiude la connessione propria dell'editor, se ne ha una; con modifiche
     * non confermate chiede che cosa farne. Annulla un'apertura in corso.
     *
     * @return falso se l'utente ha annullato: l'editor resta aperto
     */
    public boolean releaseEditor(EditorOwner editor) {
        Opening pending = editorOpening.get(editor);
        if (pending != null) {
            pending.cancel();
        }
        DatabaseSession s = editors.get(editor);
        if (s == null) {
            return true;
        }
        if (!resolvePending(s, nameOf(s))) {
            return false;
        }
        editors.remove(editor, s);
        app.background().execute(s::close);
        fire(s.profile().id());
        return true;
    }

    /** Il titolo dell'editor a cui appartiene la sessione, vuoto se è una connessione condivisa. */
    public Optional<String> editorTitle(DatabaseSession session) {
        return editors.entrySet().stream().filter(e -> e.getValue() == session).map(e -> e.getKey().editorTitle())
                .findFirst();
    }

    /** Il nome della connessione, con il titolo dell'editor se la sessione è solo sua. */
    public String nameOf(DatabaseSession session) {
        return session.profile().name() + editorTitle(session).map(t -> " · " + t).orElse("");
    }

    /** Tutte le sessioni aperte: prima quelle condivise, poi quelle degli editor. */
    public List<DatabaseSession> all() {
        List<DatabaseSession> out = new ArrayList<>(open.values());
        out.addAll(editors.values());
        return out;
    }

    // ------------------------------------------------------------- chiusura

    /**
     * Chiude le connessioni del profilo, condivisa e degli editor, e annulla
     * le aperture in corso; con modifiche non confermate chiede che cosa farne.
     */
    public boolean disconnect(String profileId) {
        cancelConnect(profileId);
        for (Map.Entry<EditorOwner, DatabaseSession> e : List.copyOf(editors.entrySet())) {
            if (e.getValue().profile().id().equals(profileId) && !releaseEditor(e.getKey())) {
                return false;
            }
        }
        DatabaseSession session = open.get(profileId);
        if (session == null) {
            metadataCaches.remove(profileId);
            return true;
        }
        if (!resolvePending(session, session.profile().name())) {
            return false;
        }
        open.remove(profileId);
        metadataCaches.remove(profileId);
        app.background().execute(session::close);
        fire(profileId);
        return true;
    }

    /**
     * La connessione è caduta e nessuno la riapre da sola: non è più aperta per nessuno, e la prossima richiesta
     * ne apre un'altra. Una transazione che c'era non esiste più: si dice, non si chiede.
     */
    private void lost(DatabaseSession session, boolean pending) {
        String id = session.profile().id();
        String name = nameOf(session);
        boolean shared = open.remove(id, session);
        if (!shared && !editors.values().remove(session)) {
            // Già chiusa, o di un'attività: la chiude chi l'ha chiesta.
            return;
        }
        if (shared) {
            metadataCaches.remove(id);
        }
        app.background().execute(session::close);
        LOG.info("Connessione caduta: {}", session.profile().name());
        fire(id);
        deer.client.app.editor.Toast.show(name, I18n.t(pending ? "connect.lostPending" : "connect.lost"));
    }

    /** Vero se si può chiudere: per ogni transazione aperta l'utente ha scelto commit o rollback. */
    public boolean closeAllInteractive() {
        cancelAllConnects();
        for (EditorOwner editor : List.copyOf(editors.keySet())) {
            if (!releaseEditor(editor)) {
                return false;
            }
        }
        for (String id : List.copyOf(open.keySet())) {
            if (!disconnect(id)) {
                return false;
            }
        }
        return true;
    }

    void closeAll() {
        cancelAllConnects();
        awaitStartups();
        for (DatabaseSession s : all()) {
            s.close();
        }
        List.copyOf(tasks).forEach(this::releaseTask);
        open.clear();
        editors.clear();
    }

    /**
     * Le aperture annullate che stanno fermando una query d'avvio: l'app non esce
     * prima, se no il server la finirebbe senza che nessuno lo sappia.
     */
    private void awaitStartups() {
        List<Opening> stopping = new ArrayList<>(opening.values());
        stopping.addAll(editorOpening.values());
        if (stopping.isEmpty()) {
            return;
        }
        try {
            CompletableFuture.allOf(stopping.stream().map(o -> o.future).toArray(CompletableFuture[]::new))
                    .get(STARTUP_STOP_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            // Annullate: è ciò che si aspettava.
        } catch (TimeoutException e) {
            LOG.warn("Aperture ancora in corso alla chiusura: {}", stopping.size());
        }
    }

    /** Dice una volta sola che la transazione non si è chiusa, anche se l'hanno aspettata in due. */
    private void failed(DatabaseSession session, CompletableFuture<Void> work, Throwable error) {
        if (settling.remove(session, work)) {
            Fx.error(I18n.t("tx.error"), Fx.unwrap(error));
        }
    }

    /**
     * Commit o rollback chiesti all'utente; falso se annulla. La risposta del database si aspetta senza
     * fermare la finestra: se un altro programma tiene un lock può volerci molto. Chi smette di
     * aspettare e riprova ritrova la stessa attesa, non un'altra domanda.
     */
    private boolean resolvePending(DatabaseSession session, String label) {
        // L'ultima query può aver scritto con una funzione: prima di chiudere si aspetta di saperlo.
        Stage asking = Fx.owner() instanceof Stage s ? s : null;
        if (!PatientWait.until(asking, session.pendingKnown(), I18n.t("tx.pending.title"),
                I18n.t("tx.pending.waiting", label))) {
            return false;
        }
        while (session.transactionPending()) {
            CompletableFuture<Void> work = settling.get(session);
            if (work == null) {
                Boolean commit = TransactionPrompt.ask(label);
                if (commit == null) {
                    return false;
                }
                work = commit ? session.commit() : session.rollback();
                settling.put(session, work);
            }
            Stage window = Fx.owner() instanceof Stage s ? s : null;
            if (!PatientWait.until(window, work, I18n.t("tx.pending.title"), I18n.t("tx.pending.waiting", label))) {
                CompletableFuture<Void> left = work;
                Fx.on(work, done -> settling.remove(session, left), e -> failed(session, left, e));
                return false;
            }
            if (work.isCompletedExceptionally()) {
                failed(session, work, work.exceptionNow());
                return false;
            }
            settling.remove(session, work);
        }
        return true;
    }

    // --------------------------------------------------------------- apertura

    /**
     * Trova ciò che serve ({@link #prepare}) e apre in background. Da quando
     * torna l'apertura è in corso, e si può annullare anche alle domande.
     *
     * @param opened registra la sessione aperta
     * @param started registra l'apertura in corso
     * @param finished toglie l'apertura in corso
     */
    private CompletableFuture<DatabaseSession> start(ConnectionProfile requested, Consumer<DatabaseSession> opened,
            Consumer<Opening> started, Consumer<Opening> finished) {
        if (outdated(requested)) {
            return refuseOutdated(requested);
        }
        if (app.noSql().handles(requested.driverId())) {
            // Nessuna funzione SQL apre una connessione non SQL (ADR 0026): si spiega, non «nessun driver».
            return CompletableFuture.failedFuture(new deer.client.db.DatabaseException(
                    I18n.t("nosql.sqlOnly", requested.name())));
        }
        // La policy dell'amministratore può chiedere la sola lettura; il profilo di rete dà SSH e proxy.
        ConnectionProfile policed = app.policy().apply(app.settings().connections().limited(requested));
        NetworkProfileStore.Resolved route;
        try {
            route = app.networkProfiles().resolve(policed);
        } catch (java.io.IOException e) {
            return CompletableFuture.failedFuture(new DatabaseException(Fx.message(e), e));
        }
        ConnectionProfile profile = route.profile();
        DatabasePlugin plugin;
        try {
            plugin = app.connectionFactory().plugin(profile);
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
        DriverSource source = plugin.driverSource(profile);
        Opening o = new Opening(requested, profile);
        started.accept(o);
        o.future.whenComplete((session, error) -> {
            finished.accept(o);
            if (error == null) {
                LOG.info("Connessione aperta: {}", profile.name());
                // La connessione dei metadati si apre subito, mentre l'utente scrive la prima query.
                // Un'attività li legge di rado: la sua si apre se serve.
                if (!tasks.contains(session)) {
                    try {
                        session.metadata().warmUp();
                    } catch (DatabaseException e) {
                        LOG.debug("Metadati di {} non preparati: {}", profile.name(), e.getMessage());
                    }
                }
                // Per le connessioni recenti della pagina iniziale.
                deer.client.app.shell.ShellSettings.current()
                        .update(sp -> sp.withUsed(profile.id(), System.currentTimeMillis()));
            } else if (cancelled(error)) {
                LOG.info("Connessione {} annullata", profile.name());
            } else {
                LOG.info("Connessione {} non riuscita: {}", profile.name(), Fx.message(error));
            }
            fire(profile.id());
        });
        prepare(o, route, plugin, source).whenComplete((needed, e) -> {
            if (e == null) {
                app.background().execute(() -> openIn(o, profile, plugin, needed.password(), needed.route(), session -> {
                    openedFrom.put(session, requested);
                    opened.accept(session);
                }));
            } else {
                o.future.completeExceptionally(Fx.unwrap(e));
            }
        });
        fire(profile.id());
        return o.future;
    }

    /** I segreti di un'apertura, da chiudere quando è finita. */
    private record Needed(Secret password, RouteSecrets route) {}

    /**
     * Il driver, i comandi da approvare, la password e i segreti della strada.
     * Il disco e l'archivio delle password del sistema, che può fermarsi, si
     * leggono in background; sul thread dell'interfaccia restano le
     * domande, che non si fanno più se l'apertura è annullata.
     */
    private CompletableFuture<Needed> prepare(Opening o, NetworkProfileStore.Resolved route, DatabasePlugin plugin,
            DriverSource source) {
        ConnectionProfile profile = route.profile();
        BooleanSupplier wanted = () -> !o.future.isDone();
        return DriverReady.ensure(app, plugin, source, wanted)
                // I comandi della shell si mostrano e si approvano prima di eseguirli, la prima volta e dopo ogni modifica.
                .thenCompose(ready -> ready ? CommandConfirm.approved(app, profile, wanted)
                        : CompletableFuture.failedFuture(new DatabaseException(I18n.t("driver.notReady",
                                PluginNames.of(plugin)))))
                .thenCompose(approved -> !approved ? refused() : needsPassword(profile, plugin)
                        ? PasswordPrompt.obtain(app, profile, wanted)
                        : CompletableFuture.completedFuture(Optional.of(Secret.of(""))))
                .thenCompose(password -> password.isPresent() ? withRoute(route, password.get(), wanted) : refused());
    }

    /** Aggiunge alla password i segreti della strada; se non ci sono la chiude. */
    private CompletableFuture<Needed> withRoute(NetworkProfileStore.Resolved route, Secret password,
            BooleanSupplier wanted) {
        return RouteSecretsPrompt.obtain(app, route, wanted)
                .thenCompose(secrets -> secrets.isPresent()
                        ? CompletableFuture.completedFuture(new Needed(password, secrets.get()))
                        : SessionManager.<Needed>refused())
                .whenComplete((needed, e) -> {
                    if (e != null) {
                        password.close();
                    }
                });
    }

    /** L'utente ha detto no a una domanda, o ha annullato l'apertura. */
    private static <T> CompletableFuture<T> refused() {
        return CompletableFuture.failedFuture(new ConnectCancelledException(I18n.t("connect.cancelled")));
    }

    /** Falso se il database non ne vuole una, o se la stampa il comando della password all'apertura. */
    private static boolean needsPassword(ConnectionProfile profile, DatabasePlugin plugin) {
        return plugin.usesCredentials(profile.customUrl()) && !profile.user().isEmpty()
                && !profile.options().hooks().credentialCommand().present()
                && !profile.options().signIn().token();
    }

    /**
     * Apre in background e consegna la sessione. Chiude password e segreti
     * alla fine, salvo quando la password è scaduta e il plugin sa cambiarla:
     * allora li passa a {@link #changeExpired}, che chiede la password nuova.
     */
    private void openIn(Opening o, ConnectionProfile profile, DatabasePlugin plugin, Secret password,
            RouteSecrets secrets, Consumer<DatabaseSession> opened) {
        boolean handedOff = false;
        try {
            if (o.attempt.isCancelled()) {
                return;
            }
            DatabaseSession session = app.connectionFactory().openRoute(profile, password, secrets, o.attempt);
            session.metadata().setShowSystemObjects(app.settings().showSystemObjects());
            session.restoreCopies(app.restore().recorder(profile.id()));
            // Un DDL eseguito dal client su questa sessione, da qualunque finestra parta (editor,
            // navigator, progettista, import, amministrazione), svuota i metadati condivisi del
            // profilo: navigator e completamento non leggono dati vecchi dalla cache.
            String cacheId = session.profile().id();
            session.onSchemaChange(() -> {
                MetadataCache cache = metadataCaches.get(cacheId);
                if (cache != null) {
                    cache.invalidate();
                }
                MetadataIndex.invalidate(app, cacheId);
                LocalCatalog.of(app).unverify(cacheId);
                LocalCatalog.of(app).refresh(session);
            });
            session.onTransactionChange(change -> Fx.later(() -> transactionListeners
                    .forEach(l -> l.accept(session, change))));
            session.onConnectionLost(pending -> Fx.later(() -> lost(session, pending)));
            if (plugin.usesCredentials(profile.customUrl()) && !password.isEmpty()) {
                remember(profile, password);
            }
            if (!o.deliver(session, opened)) {
                // «Annulla» è arrivato dopo la conferma delle query d'avvio: si chiude, ma si dice.
                session.close();
                o.attempt.startupWarning().ifPresent(warning -> tellStartup(profile, warning));
                o.finishCancelled();
            } else {
                LocalCatalog.of(app).refresh(session);
            }
        } catch (deer.client.engine.PasswordExpiredException e) {
            if (e.changeable() && !profile.options().hooks().credentialCommand().present()) {
                handedOff = true;
                Fx.later(() -> changeExpired(o, profile, plugin, password, secrets, e, opened));
            } else {
                o.future.completeExceptionally(e);
            }
        } catch (DatabaseException | RuntimeException e) {
            // Chi ha annullato non aspetta più il risultato: l'avviso sui dati si mostra lo stesso.
            ConnectCancelledException.warning(e).ifPresent(warning -> tellStartup(profile, warning));
            o.future.completeExceptionally(e);
        } finally {
            if (!handedOff) {
                password.close();
                secrets.close();
            }
        }
    }

    /** Dice che un'apertura annullata può avere cambiato dei dati; anche nel log, se l'app si sta chiudendo. */
    private static void tellStartup(ConnectionProfile profile, Explanation warning) {
        LOG.warn("Connessione {}: {}", profile.name(), warning.message());
        Fx.error(profile.name() + " · " + I18n.t("connect.cancelled"), ExplanationTexts.text(warning));
    }

    /** Ricorda la password che ha aperto: la connessione non aspetta l'archivio del sistema. */
    private void remember(ConnectionProfile profile, Secret password) {
        app.saveCredentials(app.credentials().remembering(profile, password)).whenComplete((done, e) -> {
            if (e != null) {
                LOG.warn("Password non salvata: {}", Fx.message(e));
            }
        });
    }

    /**
     * La password è scaduta: chiede la nuova (mostrando come il plugin la
     * cambia), la cambia, la ricorda come la password della connessione e
     * apre. Sul thread dell'interfaccia.
     */
    private void changeExpired(Opening o, ConnectionProfile profile, DatabasePlugin plugin, Secret old,
            RouteSecrets secrets, DatabaseException cause, Consumer<DatabaseSession> opened) {
        Optional<Secret> next = o.future.isDone() ? Optional.empty()
                : deer.client.app.network.ChangePasswordDialog.ask(plugin, profile);
        if (next.isEmpty()) {
            old.close();
            secrets.close();
            o.future.completeExceptionally(cause);
            return;
        }
        Secret fresh = next.get();
        app.background().execute(() -> {
            try {
                app.connectionFactory().changeExpiredPassword(profile, old, fresh, secrets);
                remember(profile, fresh);
                if (o.renew()) {
                    openIn(o, profile, plugin, fresh, secrets, opened);
                } else {
                    fresh.close();
                    secrets.close();
                    o.finishCancelled();
                }
            } catch (DatabaseException | RuntimeException e) {
                fresh.close();
                secrets.close();
                o.future.completeExceptionally(e);
            } finally {
                old.close();
            }
        });
    }

    private void fire(String profileId) {
        Fx.later(() -> listeners.forEach(l -> l.accept(profileId)));
    }

    /**
     * Il nome di una scelta della connessione degli editor, per l'interfaccia.
     *
     * @param choice la scelta
     * @return il nome tradotto
     */
    public static String label(ConnectionOptions.EditorConnection choice) {
        return switch (choice) {
            case DEFAULT -> I18n.t("conn.editorConnection.default");
            case SHARED -> I18n.t("conn.editorConnection.shared");
            case PER_EDITOR -> I18n.t("conn.editorConnection.perEditor");
        };
    }
}
