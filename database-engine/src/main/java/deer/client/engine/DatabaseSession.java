package deer.client.engine;

import deer.client.core.ConnectionProfile;
import deer.client.core.ExplainedSQLException;
import deer.client.core.Explanation;
import deer.client.core.perf.Phase;
import deer.client.core.perf.PerfTrace;
import deer.client.db.BulkInsert;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.TableInfo;
import deer.client.db.ColumnDef;
import deer.client.db.ColumnInfo;
import deer.client.db.ControlCharacters;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.FetchStrategy;
import deer.client.db.MetaNode;
import deer.client.db.RowSink;
import deer.client.db.ServerMessage;
import deer.client.engine.trace.TraceMasking;
import deer.client.sql.PlainRead;
import deer.client.sql.SqlClassifier;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.StatementKind;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.io.IOException;
import java.math.BigDecimal;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.NClob;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Savepoint;
import java.sql.Statement;
import java.sql.Types;
import java.time.Duration;
import java.time.temporal.Temporal;
import java.util.Optional;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Una connessione aperta. Ogni operazione gira su un thread dedicato della
 * sessione, mai su quello dell'interfaccia, e restituisce un
 * {@link CompletableFuture}. Le operazioni della stessa sessione vanno in fila,
 * perché una connessione JDBC non si usa da due thread insieme; i metadati
 * usano una seconda connessione, così il navigator non aspetta una query lunga.
 *
 * <p><strong>Transazione di lettura.</strong> Con l'auto-commit acceso, dove
 * il plugin lo permette ({@link DatabasePlugin#readsInOwnTransaction}), una
 * lettura semplice ({@link PlainRead}) si legge a blocchi dentro una
 * transazione di sola lettura della sessione. Per chi usa la sessione
 * l'auto-commit resta acceso. Succede solo se il server non è già in una
 * transazione aperta a mano ({@code BEGIN}), se il nome è una tabella vera e
 * se il piano non è parallelo e stima un risultato grande ({@link DatabasePlugin#readsInBlocks}). La
 * transazione finisce quando finisce o si chiude il cursore; prima di ogni
 * altra operazione, dopo {@link #READ_IDLE} senza pagine chieste e, per chi
 * continua a scorrere, dopo {@link #READ_LONGEST}, la sessione legge il resto
 * del risultato nel client, come fa il driver in auto-commit, e la conferma. Se
 * intanto arriva un'istruzione che lascia il risultato, quella lettura si
 * interrompe.
 */
public final class DatabaseSession implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(DatabaseSession.class);
    /** Righe massime di un piano di esecuzione. */
    private static final int EXPLAIN_MAX_ROWS = 100_000;
    /** Risultati massimi letti da un'istruzione del piano, per non girare all'infinito con un driver strano. */
    private static final int MAX_EXPLAIN_RESULTS = 64;

    /** Istruzioni massime tenute nel log della transazione aperta. */
    private static final int MAX_TRANSACTION_LOG = 10_000;

    /** Quanto un risultato letto a blocchi può restare fermo con la sua transazione aperta. */
    static final Duration READ_IDLE = Duration.ofSeconds(2);

    /** Quanto si aspetta, dopo una pagina consegnata, prima di chiedere al server se la query ha scritto. */
    static final Duration CHECK_IDLE = Duration.ofMillis(50);
    /** Quanto la transazione di un risultato letto a blocchi può restare aperta se si continua a scorrere. */
    static final Duration READ_LONGEST = Duration.ofMinutes(5);
    /** Ogni quanto si ripete la richiesta di interrompere la lettura del resto, finché non ha effetto. */
    private static final long INTERRUPT_EVERY_MILLIS = 100;
    /** Lo stato SQL di «la transazione è di sola lettura». */
    private static final String READ_ONLY_TRANSACTION = "25006";

    private final ConnectionProfile profile;
    private final DatabasePlugin plugin;
    /** Cambia solo sul thread della sessione, quando la connessione si riapre. */
    private volatile Connection connection;
    /** L'identificatore sul server della connessione dell'editor; vuoto se non si sa. */
    private volatile String serverSessionId;
    private final ConnectionFactory.Opener mainOpener;
    private final ConnectionFactory.Opener metadataOpener;
    /** Apre la connessione del {@link MetadataService}: quella dei metadati, con le proprietà del catalogo. */
    private final ConnectionFactory.Opener catalogOpener;
    private final AutoCloseable onClose;
    private final ExecutorService executor;
    private final TransactionLog transactionLog = new TransactionLog(MAX_TRANSACTION_LOG);
    private final java.util.concurrent.atomic.AtomicInteger queued = new java.util.concurrent.atomic.AtomicInteger();
    private final boolean smart;
    private volatile deer.client.core.IsolationLevel isolation;
    /** Il livello di prima di quello del profilo, letto a ogni apertura; {@code TRANSACTION_NONE} se non si sa. */
    private final java.util.function.IntSupplier driverIsolation;
    /** Il livello trovato prima di sceglierne uno dalla sessione. Solo sul thread della sessione. */
    private int openedIsolation = Connection.TRANSACTION_NONE;
    private volatile java.util.concurrent.ScheduledExecutorService keepAlive;
    private volatile java.time.Instant lastUse = java.time.Instant.now();
    /** L'ultima volta che il keep-alive ha avuto risposta dal server; null se mai. */
    private volatile java.time.Instant lastKeepAlive;
    /** Quante volte la connessione si è provata prima di un'istruzione; per i test. */
    private final java.util.concurrent.atomic.AtomicInteger validations = new java.util.concurrent.atomic.AtomicInteger();
    private volatile boolean closed;
    private final AtomicReference<Statement> running = new AtomicReference<>();
    /** Il caricamento in corso, che {@link #cancel()} può fermare; non è uno {@link Statement}. */
    private final AtomicReference<BulkInsert> loading = new AtomicReference<>();
    private volatile boolean cancelRequested;
    /** Quanto la prossima istruzione aspetta un annullamento ancora in viaggio verso il driver. */
    private static final long CANCEL_WAIT_MILLIS = 2_000;
    /** L'ultimo annullamento mandato al driver; finito quando il driver ha risposto. */
    private volatile CompletableFuture<Void> cancelling = CompletableFuture.completedFuture(null);
    /** Vero da {@link #forceClose()} finché il thread della sessione non se ne accorge: ciò che fallisce intanto è stato interrotto. */
    private volatile boolean forced;
    /** Vero se dopo una chiusura forzata la connessione è ancora da riaprire. */
    private volatile boolean reopenPending;
    /** Il database su cui lavora la connessione, se non è quello del profilo; {@code null} se lo è. */
    private volatile String database;
    /**
     * Una riapertura fallita può avere lasciato scritture delle query d'avvio: l'avviso da dare all'utente, se
     * nessuno glielo ha ancora dato. Solo sul thread della sessione.
     */
    private Explanation startupWarning;
    /** Vero dopo quella riapertura: il keep-alive non riprova da sé, ripeterebbe le query d'avvio. */
    private volatile boolean startupHeld;
    /**
     * Vero se la sessione ha buttato una connessione viva: la prossima
     * istruzione dell'utente non si esegue, perché {@code SET} e tabelle
     * temporanee non ci sono più. Solo sul thread della sessione.
     */
    private boolean sessionStateLost;
    /**
     * Lo schema in cui la sessione cerca i nomi senza schema, riletto dopo le istruzioni che lo cambiano;
     * {@code null} se nessuna lo ha cambiato o se non si sa quale sia, vuoto se la sessione non ne ha
     * più uno. Lo scrive solo il thread della sessione, lo legge chiunque.
     */
    private volatile String movedSchema;
    private volatile String sessionLabel;
    /** L'istruzione che rimette quello schema su una connessione riaperta. Solo sul thread della sessione. */
    private String restoreSchema;
    /** Il database a cui tornare dopo il lavoro di una scheda, {@code null} se non si è spostata. */
    private String borrowedFrom;
    /** Chi apre una connessione su un altro database, dove questa non ci può passare; {@code null} se non serve. */
    private java.util.function.Function<String, ConnectionFactory.Opener> databaseOpener;
    /** Le connessioni degli altri database, per nome. Solo sul thread della sessione. */
    private final java.util.Map<String, Connection> elsewhere = new java.util.HashMap<>();
    private boolean separateDatabases;
    /** Vero se lo schema è stato cambiato e non si sa rimetterlo. Solo sul thread della sessione. */
    private boolean schemaUnrestorable;
    /** Il catalogo all'apertura, per i motori che non salvano con il catalogo nel nome; anche {@code null}. */
    private final String homeCatalog;
    /** Vero se la connessione è riaperta senza lo schema scelto: la prossima istruzione non si esegue. */
    private boolean schemaLost;
    /** Le parole che, dopo {@code SET}, {@code RESET} o in {@code set_config}, riguardano lo schema. */
    private static final java.util.regex.Pattern SCHEMA_WORDS = java.util.regex.Pattern.compile(
            "(?i)search_path|schema|\\brole\\b|authorization|\\breset\\s+all\\b|\\bedition\\b");
    private volatile boolean transactionPending;
    /**
     * La query consegnata prima di chiedere al server se ha scritto, o {@code null} se si sa già: chi decide
     * qualcosa sulla transazione passa da {@link #pendingKnown()} o da un lavoro della sessione.
     */
    private volatile String uncheckedQuery;
    /** Quale attesa di {@link #checkWhenIdle} vale ancora: ogni pagina nuova ne comincia un'altra. */
    private volatile long checkTicket;
    private volatile Duration checkIdle = CHECK_IDLE;
    private volatile boolean autoCommitState;
    /** Un BEGIN scritto in auto-commit: alla fine si torna alla modalità iniziale. Solo sul thread della sessione. */
    private boolean explicitTransaction;
    private Statement openStatement;
    private ResultSet openCursor;
    /** La query del cursore, per riconoscere una scrittura durante una pagina successiva. */
    private String openQuery;
    /** Il controllo di {@link #openQuery} si fa dopo aver consegnato la pagina, come per la prima. */
    private boolean openCheckLater;
    private List<ColumnInfo> openColumns = List.of();
    /**
     * La riga dopo l'ultima pagina, già letta per sapere se ce ne sono altre:
     * la prossima pagina comincia da lei. Vuota se il cursore è chiuso.
     */
    private Ahead pendingRow = Ahead.NONE;
    /** Le pagine successive del cursore aperto leggono i LOB come la prima ({@link ExecutionOptions#lazyLobs()}). */
    private boolean openLazyLobs;
    /** L'ultimo numero dato a un cursore; solo sul thread della sessione. */
    private long cursorSequence;
    /** Il numero del cursore aperto ({@link ExecutionResult.Rows#cursor()}), o 0; solo sul thread della sessione. */
    private long openCursorId;
    /** Le righe per viaggio chieste al driver per il cursore aperto, la pagina e il tetto con cui crescono. */
    private int openFetchSize;
    private int openPageSize;
    private int openMaxFetchSize;
    /**
     * Il cursore che chi lo mostrava ha lasciato ({@link #releaseCursor}): una
     * lettura già in coda per lui non legge. Si scrive da qualunque thread.
     */
    private volatile long releasedCursor;
    /** Quante pagine successive sono state lette davvero dal driver; per i test. */
    private final java.util.concurrent.atomic.AtomicInteger pagesFetched =
            new java.util.concurrent.atomic.AtomicInteger();
    /**
     * Il numero della transazione di lettura aperta, o 0; solo sul thread della
     * sessione. Ogni lavoro messo in coda per una transazione porta il suo
     * numero: se nel frattempo ne è cominciata un'altra, non la tocca.
     */
    private long readTransaction;
    private long readTransactionSequence;
    /**
     * Le letture che il controllo ha rimandato al percorso di sempre, o che
     * stavano in una pagina: non si richiede al server. Ricordare un «no» non
     * fa danni, un «sì» invece si chiede ogni volta, perché un altro può
     * cambiare lo schema. Si svuota con le stime. Solo sul thread della sessione.
     */
    private final Set<String> plainReads = Collections.newSetFromMap(new LinkedHashMap<>(16, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
            return size() > REMEMBERED_PLAIN_READS;
        }
    });
    private static final int REMEMBERED_PLAIN_READS = 256;
    /** Vero se per quella transazione la connessione è stata messa in sola lettura. */
    private boolean readTransactionSetReadOnly;
    /** Le righe già lette dal driver quando la transazione si è chiusa prima della fine del risultato. */
    private final Queue<Ahead> buffered = new ArrayDeque<>();
    /** Il cursore che il driver sta leggendo a blocchi nella transazione della sessione, o 0. */
    private volatile long streamedCursor;
    /** L'ultimo cursore il cui resto è stato portato tutto nel client, o 0. */
    private volatile long loadedCursor;
    /** Il cursore il cui resto non si è riusciti a leggere; solo sul thread della sessione. */
    private long brokenCursor;
    /** Finisce quando il resto di {@link #streamedCursor} è nel client. */
    private volatile CompletableFuture<Void> loaded = new CompletableFuture<>();
    /** Cambia a ogni pagina e a ogni chiusura: un timer con il numero vecchio non fa niente. */
    private volatile long idleTicket;
    private volatile Duration readIdle = READ_IDLE;
    private volatile Duration readLongest = READ_LONGEST;
    /** Quando è cominciata la transazione di lettura, in {@link System#nanoTime()}; solo sul thread della sessione. */
    private long readTransactionStart;
    /** La connessione a cui il plugin ha già chiesto {@link DatabasePlugin#readsInOwnTransaction}. */
    private Connection checkedConnection;
    private boolean readTransactionAllowed;
    /** Vero dopo che una transazione di lettura ha perso la connessione (per esempio dietro un pooler). */
    private boolean readTransactionRefused;
    /** Le operazioni in coda che lasceranno il risultato aperto: leggerne il resto non serve. */
    private final java.util.concurrent.atomic.AtomicInteger discarding = new java.util.concurrent.atomic.AtomicInteger();
    /** Protegge {@link #restLoad} e {@link #readInterrupted} tra il thread della sessione e chi interrompe. */
    private final Object loadLock = new Object();
    /** La lettura del resto in corso, o {@code null}. */
    private volatile Loading restLoad;
    private volatile boolean readInterrupted;

    /** Di chi è la lettura del resto in corso, per poterla interrompere da un altro thread. */
    private record Loading(long cursor, Statement statement, Connection connection) {}
    /** Le istruzioni che il server ha rifiutato in sola lettura: una vista che scrive. */
    private final Set<String> writingReads = new HashSet<>();
    private MetadataService metadata;
    /** La connessione laterale delle letture fuori dalla transazione dell'editor, riusata. */
    private final SideConnection side;
    /** Le stime delle righe delle tabelle già chieste, per poco tempo. */
    private final EstimateCache estimateCache = new EstimateCache();
    /** Vero dopo un errore di connessione: la prossima istruzione prova prima la connessione. */
    private volatile boolean suspect;
    /** Dopo quanta inattività la connessione si prova prima di usarla. */
    private volatile Duration validateAfterIdle = ConnectionHealth.IDLE_BEFORE_VALIDATION;
    /** Chi vuole sapere che la struttura del database è cambiata; vedi {@link #onSchemaChange}. */
    private volatile Runnable schemaListener = () -> {};

    /** Che cosa è cambiato nella transazione, per {@link #onTransactionChange}. */
    public enum TransactionChange {
        /** Si è aperta o confermata, o l'auto-commit è cambiato. */
        STATE,
        /** Modifiche non confermate annullate, o perse con la connessione: le righe già lette possono non esserci più. */
        UNDONE
    }

    /** La transazione di questa sessione, per chi la mostra o la chiude; vedi {@link #transactionState()}. */
    public enum TransactionState {
        /** Nessuna transazione aperta, per quanto se ne sa. */
        NONE,
        /** Aperta sul server senza modifiche: può tenere dei lock, per esempio di un {@code FOR UPDATE}. */
        UNCHANGED,
        /** Aperta, con modifiche non confermate. */
        CHANGED,
        /** Fallita: il server rifiuta ogni istruzione, e anche il commit, fino al rollback. */
        FAILED
    }

    /** Vedi {@link #leftPartialChanges()}. */
    private volatile boolean partialChanges;
    private volatile java.util.function.Consumer<TransactionChange> transactionListener = c -> {};

    /** Vedi {@link #onConnectionLost}. */
    private volatile java.util.function.Consumer<Boolean> lostListener = pending -> {};

    /** La caduta è già stata detta; lo usa solo il thread della sessione. */
    private boolean lostTold;
    /** La transazione come la vede il server, senza sapere delle modifiche; vedi {@link #serverTransaction()}. */
    private volatile TransactionState serverTransaction = TransactionState.NONE;
    /** L'ultimo stato detto a {@link #transactionListener}; lo usa solo il thread della sessione. */
    private boolean toldPending;
    private boolean toldAutoCommit;
    /** Vero se il lavoro in corso ha annullato o perso modifiche non confermate. */
    private boolean changesUndone;
    /** Vero se il lavoro in corso ha perso modifiche perché il database ha chiuso la transazione da solo. */
    private boolean rolledBackByDatabase;
    /** Vero se l'istruzione fallita ha confermato le modifiche che erano in sospeso: l'errore lo dice. */
    private boolean committedByDatabase;
    /** Vero se un DDL è dentro la transazione aperta: alla sua fine si avvisa di nuovo. Solo sul thread. */
    private boolean schemaChangeInTransaction;

    DatabaseSession(ConnectionProfile profile, DatabasePlugin plugin, Connection connection,
            ConnectionFactory.Opener metadataOpener) {
        this(profile, plugin, connection, null, metadataOpener, null);
    }

    /**
     * @param mainOpener riapre la connessione principale, già preparata, per la
     *     riconnessione automatica; {@code null} se non si può
     * @param onClose da chiudere dopo le connessioni (il tunnel), o {@code null}
     */
    DatabaseSession(ConnectionProfile profile, DatabasePlugin plugin, Connection connection,
            ConnectionFactory.Opener mainOpener, ConnectionFactory.Opener metadataOpener, AutoCloseable onClose) {
        this(profile, plugin, connection, mainOpener, metadataOpener, metadataOpener, onClose);
    }

    /**
     * @param catalogOpener apre la connessione del {@link MetadataService}:
     *     come {@code metadataOpener}, con
     *     {@link DatabasePlugin#catalogConnectionProperties} in più
     */
    DatabaseSession(ConnectionProfile profile, DatabasePlugin plugin, Connection connection,
            ConnectionFactory.Opener mainOpener, ConnectionFactory.Opener metadataOpener,
            ConnectionFactory.Opener catalogOpener, AutoCloseable onClose) {
        this(profile, plugin, connection, mainOpener, metadataOpener, catalogOpener, onClose,
                () -> Connection.TRANSACTION_NONE);
    }

    /**
     * @param driverIsolation il livello di isolamento che il driver aveva prima di quello del profilo;
     *     {@code TRANSACTION_NONE} se non si sa o se il profilo non ne imposta uno
     */
    DatabaseSession(ConnectionProfile profile, DatabasePlugin plugin, Connection connection,
            ConnectionFactory.Opener mainOpener, ConnectionFactory.Opener metadataOpener,
            ConnectionFactory.Opener catalogOpener, AutoCloseable onClose,
            java.util.function.IntSupplier driverIsolation) {
        this.driverIsolation = driverIsolation;
        this.catalogOpener = catalogOpener;
        this.profile = profile;
        this.plugin = plugin;
        this.connection = connection;
        this.homeCatalog = catalogOf(connection);
        this.serverSessionId = readSessionId(plugin, connection);
        this.sessionLabel = readSessionLabel(plugin, connection);
        this.mainOpener = mainOpener;
        this.metadataOpener = metadataOpener;
        this.side = new SideConnection(metadataOpener,
                () -> ConnectionCounter.opened(profile.id(), ConnectionCounter.Role.SIDE),
                profile.options().keepAliveSeconds(), plugin.keepAliveQuery());
        ConnectionCounter.opened(profile.id(), ConnectionCounter.Role.EDITOR);
        this.onClose = onClose;
        this.smart = profile.options().smartCommit();
        this.autoCommitState = smart || profile.autoCommit();
        this.toldAutoCommit = autoCommitState;
        this.isolation = profile.options().isolation();
        this.executor = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon()
                .name("db-" + profile.name()).factory());
        if (opensElsewhere()) {
            executor.execute(this::readDatabase);
        }
        int every = profile.options().keepAliveSeconds();
        if (every > 0) {
            startKeepAlive(every);
        }
    }

    /** Si legge appena aperta la connessione: dopo, il controllo non la tocca più. Vuoto se non si può. */
    private static String readSessionId(DatabasePlugin plugin, Connection connection) {
        Optional<String> query = plugin.sessionIdQuery();
        if (query.isEmpty()) {
            return "";
        }
        try (Statement st = connection.createStatement(); java.sql.ResultSet rs = st.executeQuery(query.get())) {
            String id = rs.next() ? rs.getString(1) : null;
            if (!connection.getAutoCommit()) {
                connection.rollback();
            }
            return id == null ? "" : id;
        } catch (SQLException | RuntimeException e) {
            LOG.debug("Identificatore della sessione non letto: {}", e.getMessage());
            return "";
        }
    }

    /** Vero se il motore sa dire chi aspetta chi. */
    public boolean reportsWaits() {
        return plugin.waitsQuery().isPresent();
    }

    /**
     * Legge le attese, e se richiesto l'avanzamento, sulla connessione laterale: mai su quella dell'editor.
     * Un rifiuto del server non è un errore della chiamata, ma il motivo nel risultato.
     */
    public CompletableFuture<BlockingSnapshot> blocking(boolean progress) {
        String self = serverSessionId;
        CompletableFuture<BlockingSnapshot> result = new CompletableFuture<>();
        Thread.ofVirtual().name("attese").start(() -> {
            try (SideConnection.Lease lease = side.lease()) {
                Connection c = lease.connection();
                java.util.List<deer.client.db.LockWait> waits = new java.util.ArrayList<>();
                try (Statement st = c.createStatement()) {
                    st.setQueryTimeout(5);
                    try (java.sql.ResultSet rs = st.executeQuery(plugin.waitsQuery().orElseThrow())) {
                        while (rs.next()) {
                            long seconds = rs.getLong(6);
                            long open = rs.wasNull() ? -1 : seconds;
                            waits.add(new deer.client.db.LockWait(rs.getString(1), rs.getString(2), rs.getString(3),
                                    rs.getString(4), rs.getString(5), open));
                        }
                    }
                } catch (SQLException e) {
                    lease.failed(e);
                    result.complete(new BlockingSnapshot(String.valueOf(e.getMessage()), self,
                            new WaitGraph(java.util.List.of()), java.util.OptionalInt.empty()));
                    return;
                }
                result.complete(new BlockingSnapshot(self.isEmpty() ? "session id" : "", self, new WaitGraph(waits),
                        progress && !self.isEmpty() ? readProgress(c, self) : java.util.OptionalInt.empty()));
            } catch (DatabaseException | RuntimeException e) {
                result.completeExceptionally(e);
            }
        });
        return result;
    }

    private java.util.OptionalInt readProgress(Connection c, String self) {
        Optional<String> query = plugin.progressQuery(self);
        if (query.isEmpty()) {
            return java.util.OptionalInt.empty();
        }
        try (Statement st = c.createStatement()) {
            st.setQueryTimeout(5);
            try (java.sql.ResultSet rs = st.executeQuery(query.get())) {
                if (rs.next()) {
                    int percent = rs.getInt(1);
                    if (!rs.wasNull() && percent >= 0 && percent <= 100) {
                        return java.util.OptionalInt.of(percent);
                    }
                }
            }
        } catch (SQLException e) {
            // Senza permessi o su un server vecchio non si mostra alcuna stima.
            LOG.debug("Avanzamento non letto: {}", e.getMessage());
        }
        return java.util.OptionalInt.empty();
    }

    private static String catalogOf(Connection connection) {
        try {
            return connection.getCatalog();
        } catch (SQLException | RuntimeException e) {
            LOG.debug("Catalogo della connessione non letto: {}", e.getMessage());
            return null;
        }
    }

    /**
     * Registra chi va avvisato quando questa sessione cambia la struttura del
     * database: dopo ogni istruzione riuscita che {@link DataChange#changesSchema}
     * riconosce, dopo le istruzioni di {@link #admin()}, e di nuovo alla fine
     * della transazione (commit, rollback, chiusura) se il DDL era dentro una
     * transazione aperta, perché le altre connessioni lo vedono solo allora.
     * Serve a svuotare la {@link MetadataCache} del profilo. Chi ascolta è
     * chiamato dal thread che ha eseguito, prima che il risultato arrivi a
     * chi lo aspetta: deve fare poco e non lanciare eccezioni.
     *
     * @param listener chi avvisare; sostituisce il precedente
     */
    public void onSchemaChange(Runnable listener) {
        this.schemaListener = Objects.requireNonNull(listener, "listener");
    }

    /**
     * Registra chi va avvisato quando la transazione di questa sessione cambia, chiunque
     * l'abbia cambiata: una scheda, il menu, un'istruzione scritta, una connessione caduta.
     * Come per {@link #onSchemaChange}, chi ascolta è chiamato dal thread della sessione, prima
     * che il risultato arrivi a chi lo aspetta: deve fare poco e non lanciare eccezioni. La
     * chiusura della sessione non avvisa.
     *
     * @param listener chi avvisare; sostituisce il precedente
     */
    public void onTransactionChange(java.util.function.Consumer<TransactionChange> listener) {
        this.transactionListener = Objects.requireNonNull(listener, "listener");
    }

    /**
     * Registra chi va avvisato, una volta sola, quando un'istruzione scopre che la connessione è caduta e il
     * profilo non vuole che si riapra da sola: questa sessione non può più eseguire niente. Riceve vero
     * se c'era una transazione aperta, persa con lei. Come per {@link #onSchemaChange}, chi ascolta è chiamato
     * dal thread della sessione: deve fare poco e non lanciare eccezioni.
     *
     * @param listener chi avvisare; sostituisce il precedente
     */
    public void onConnectionLost(java.util.function.Consumer<Boolean> listener) {
        this.lostListener = Objects.requireNonNull(listener, "listener");
    }

    /** Dopo un'istruzione fallita, prima di {@link #tellTransaction}. */
    private void tellIfLost(SQLException error) {
        if (lostTold || closed || forced || reopenPending || reconnectEnabled()
                || !ConnectionHealth.seemsLost(error, connection)) {
            return;
        }
        lostTold = true;
        try {
            lostListener.accept(toldPending || transactionPending);
        } catch (RuntimeException e) {
            LOG.warn("Avviso di connessione caduta: {}", e.getMessage());
        }
    }

    /**
     * Che cosa dice il server della transazione manuale, quando il driver lo sa senza chiederlo in
     * rete; si legge alla fine di ogni lavoro della sessione.
     */
    private TransactionState serverTransaction() {
        if (closed || autoCommitState) {
            return TransactionState.NONE;
        }
        try {
            return plugin.transactionFailed(connection) ? TransactionState.FAILED
                    : explicitTransaction || plugin.insideTransaction(connection)
                            ? TransactionState.UNCHANGED : TransactionState.NONE;
        } catch (SQLException | RuntimeException e) {
            LOG.debug("Stato della transazione non letto: {}", e.getMessage());
            return TransactionState.NONE;
        }
    }

    /** Alla fine di ogni lavoro della sessione: avvisa se la transazione non è più come prima. */
    private void tellTransaction() {
        serverTransaction = serverTransaction();
        boolean undone = changesUndone;
        boolean changed = toldPending != transactionPending || toldAutoCommit != autoCommitState;
        changesUndone = false;
        toldPending = transactionPending;
        toldAutoCommit = autoCommitState;
        if (closed || !undone && !changed) {
            return;
        }
        try {
            transactionListener.accept(undone ? TransactionChange.UNDONE : TransactionChange.STATE);
        } catch (RuntimeException e) {
            LOG.warn("Avviso di transazione cambiata: {}", e.getMessage());
        }
    }

    private void fireSchemaChange() {
        try {
            schemaListener.run();
        } catch (RuntimeException e) {
            LOG.warn("Avviso di struttura cambiata: {}", e.getMessage());
        }
    }

    /** Un DDL appena riuscito: avvisa, e ricorda se è dentro una transazione aperta. */
    private void schemaChanged() {
        forgetEstimates();
        if (transactionPending) {
            schemaChangeInTransaction = true;
        }
        fireSchemaChange();
    }

    /** Ciò che la sessione ricorda del database e che una modifica può rendere falso. */
    private void forgetEstimates() {
        estimateCache.clear();
        plainReads.clear();
    }

    /** La transazione è finita, in un modo o nell'altro: se conteneva un DDL, avvisa di nuovo. */
    private void schemaSettled() {
        if (schemaChangeInTransaction) {
            schemaChangeInTransaction = false;
            fireSchemaChange();
        }
    }

    public ConnectionProfile profile() {
        return profile;
    }

    public DatabasePlugin plugin() {
        return plugin;
    }

    /**
     * Vero se in modalità manuale ci sono modifiche non ancora confermate. Subito dopo la prima pagina di una
     * query dell'editor può non contare ancora ciò che ha scritto una sua funzione: chi sta per chiudere o
     * confermare chiede {@link #pendingKnown()}.
     */
    public boolean transactionPending() {
        return transactionPending;
    }

    /**
     * Come {@link #transactionPending()}, dopo aver chiesto al server se l'ultima query ha scritto. Se si sa già
     * la risposta è pronta; altrimenti arriva nel turno della sessione.
     */
    public CompletableFuture<Boolean> pendingKnown() {
        if (uncheckedQuery == null) {
            return CompletableFuture.completedFuture(transactionPending);
        }
        return submitKeepingRead(0, () -> {
            checkQueryChange();
            return transactionPending;
        });
    }

    /**
     * Vero se c'è una transazione da chiudere, anche senza modifiche: ha preso
     * dei lock o è fallita. Per sapere se si perde qualcosa c'è
     * {@link #transactionPending()}.
     */
    public boolean hasOpenTransaction() {
        return transactionState() != TransactionState.NONE;
    }

    /**
     * La transazione aperta, com'era alla fine dell'ultimo lavoro della
     * sessione. Una transazione senza modifiche si vede se il driver ne conosce
     * lo stato ({@link DatabasePlugin#insideTransaction}) o se la sessione ha
     * preso in carico il BEGIN. Si legge da qualunque thread, senza aspettare.
     */
    public TransactionState transactionState() {
        TransactionState server = serverTransaction;
        return server == TransactionState.FAILED || !transactionPending ? server : TransactionState.CHANGED;
    }

    /**
     * Le istruzioni di modifica eseguite dall'inizio della transazione
     * aperta, in ordine; vuoto con l'auto-commit o dopo commit e rollback.
     * Le modifiche dell'editor dati compaiono con i valori al posto dei
     * segnaposto; un'importazione compare come una riga sola con il numero di
     * righe. Oltre un limite le ultime non ci sono: {@link #transactionLogOmitted()} dice
     * quante. Si legge da qualunque thread.
     */
    public List<String> transactionLog() {
        return transactionLog.statements();
    }

    /** Quante modifiche della transazione aperta, le ultime, mancano da {@link #transactionLog()}. */
    public int transactionLogOmitted() {
        return transactionLog.omitted();
    }

    /** Vero se la sessione è in modalità smart ({@link deer.client.core.ConnectionOptions#smartCommit()}). */
    public boolean isSmartCommit() {
        return smart;
    }

    /** Il livello di isolamento chiesto per la sessione; {@code DEFAULT} se vale quello del driver. */
    public deer.client.core.IsolationLevel isolation() {
        return isolation;
    }

    /**
     * Cambia il livello di isolamento della sessione. Con una transazione
     * aperta si rifiuta: molti driver non lo permettono e il risultato
     * sarebbe ambiguo. {@code DEFAULT} rimette il livello che il driver
     * aveva all'apertura, se lo si conosce, e altrimenti non tocca nulla.
     */
    public CompletableFuture<Void> setIsolation(deer.client.core.IsolationLevel level) {
        java.util.Objects.requireNonNull(level, "level");
        return submit(() -> {
            if (transactionPending || explicitTransaction
                    || !connection.getAutoCommit() && plugin.insideTransaction(connection)) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.ISOLATION_IN_TRANSACTION));
            }
            if (level != deer.client.core.IsolationLevel.DEFAULT) {
                if (isolation == deer.client.core.IsolationLevel.DEFAULT
                        && defaultIsolation() == Connection.TRANSACTION_NONE) {
                    openedIsolation = ConnectionFactory.isolationOf(connection);
                }
                connection.setTransactionIsolation(level.jdbcLevel());
            } else if (isolation != level) {
                restoreDefaultIsolation(connection);
            }
            isolation = level;
            return null;
        });
    }

    /** Il livello che vale con {@code DEFAULT}, o {@code TRANSACTION_NONE} se non si sa. */
    private int defaultIsolation() {
        int driver = driverIsolation.getAsInt();
        return driver != Connection.TRANSACTION_NONE ? driver : openedIsolation;
    }

    private void restoreDefaultIsolation(Connection c) throws SQLException {
        int level = defaultIsolation();
        if (level != Connection.TRANSACTION_NONE) {
            c.setTransactionIsolation(level);
        }
    }

    /**
     * Il livello di isolamento effettivo, letto dal driver.
     */
    public CompletableFuture<deer.client.core.IsolationLevel> currentIsolation() {
        return submit(() -> deer.client.core.IsolationLevel.ofJdbc(connection.getTransactionIsolation()));
    }

    /**
     * Vero se sul thread della sessione c'è un lavoro in corso o in coda, anche solo da chiedere al server se
     * l'ultima query ha scritto; letto senza aspettarlo.
     */
    public boolean busy() {
        return queued.get() > 0 || uncheckedQuery != null;
    }

    /** Lo stato dell'auto-commit, letto senza aspettare il thread della sessione. */
    public boolean isAutoCommit() {
        return autoCommitState;
    }

    public CompletableFuture<Void> setAutoCommit(boolean autoCommit) {
        return submit(() -> {
            if (explicitTransaction && !autoCommit) {
                return null;
            }
            boolean confirmed = true;
            boolean ends = autoCommit && !connection.getAutoCommit();
            if (ends) {
                // Riaccenderlo conferma la transazione aperta: se è fallita va detto.
                confirmed = !plugin.transactionFailed(connection);
                if (!confirmed) {
                    changesUndone |= transactionPending;
                    connection.rollback();
                } else if (transactionPending) {
                    sendCommit(false);
                }
            }
            connection.setAutoCommit(autoCommit);
            explicitTransaction = false;
            autoCommitState = autoCommit;
            transactionPending = false;
            transactionLog.clear();
            schemaSettled();
            if (ends) {
                realignSchema();
            }
            failIfRolledBack(confirmed);
            return null;
        });
    }

    /**
     * Riaccende l'auto-commit solo se non ci sono modifiche in sospeso, che
     * altrimenti confermerebbe. Il controllo si fa nel turno della sessione:
     * conta anche la modifica di un'istruzione che era ancora in corso quando
     * è arrivata la richiesta.
     *
     * @return falso se ci sono modifiche in sospeso: la sessione resta com'era
     */
    public CompletableFuture<Boolean> autoCommitUnlessPending() {
        return submit(() -> {
            if (transactionPending) {
                return false;
            }
            connection.setAutoCommit(true);
            explicitTransaction = false;
            autoCommitState = true;
            transactionLog.clear();
            schemaSettled();
            return true;
        });
    }

    /**
     * Conferma la transazione aperta. Se una sua istruzione era fallita e per
     * questo il server l'annulla ({@link DatabasePlugin#transactionFailed}), la
     * transazione finisce comunque e il future fallisce con
     * {@link EngineProblem#COMMIT_ROLLED_BACK}.
     */
    public CompletableFuture<Void> commit() {
        return submit(() -> {
            boolean confirmed = connection.getAutoCommit() || commitNow(false);
            transactionEnded();
            failIfRolledBack(confirmed);
            return null;
        });
    }

    /**
     * Il commit sul server. Alcuni server a una transazione fallita rispondono
     * annullandola, e il driver non dà errore: lo stato si chiede prima.
     *
     * @return falso se la transazione era fallita, e quindi è stata annullata
     */
    private boolean commitNow(boolean restoreAutoCommit) throws SQLException {
        if (plugin.transactionFailed(connection)) {
            changesUndone |= transactionPending;
            connection.rollback();
            return false;
        }
        sendCommit(restoreAutoCommit);
        return true;
    }

    private void sendCommit(boolean restoreAutoCommit) throws SQLException {
        try {
            connection.commit();
        } catch (SQLException failure) {
            settleRejectedCommit(failure, restoreAutoCommit);
            throw failure;
        }
    }

    /** Il server può rifiutare il commit e aver già chiuso la transazione, per esempio per un vincolo differito. */
    private void settleRejectedCommit(SQLException failure, boolean restoreAutoCommit) {
        if (autoCommitState || forced || ConnectionHealth.isConnectionError(failure)) {
            return;
        }
        try {
            if (connection.isClosed() || !plugin.outsideTransaction(connection)) {
                return;
            }
            changesUndone |= transactionPending;
            restoreAutoCommit |= held != null && held.wasAutoCommit();
            held = null;
            transactionEnded(restoreAutoCommit);
        } catch (SQLException | RuntimeException e) {
            failure.addSuppressed(e);
        }
    }

    /** Dopo aver chiuso la transazione: se non è stata confermata, l'errore lo dice. */
    private static void failIfRolledBack(boolean confirmed) throws SQLException {
        if (!confirmed) {
            throw new ExplainedSQLException(Explanation.of(EngineProblem.COMMIT_ROLLED_BACK));
        }
    }

    public CompletableFuture<Void> rollback() {
        return submit(() -> {
            if (!connection.getAutoCommit()) {
                connection.rollback();
            }
            changesUndone |= transactionPending;
            transactionEnded();
            return null;
        });
    }

    /**
     * Dopo un'istruzione fallita, con il commit manuale e nessuna modifica in
     * sospeso, chiude la transazione: alcuni database rifiutano tutto fino al
     * rollback, e l'istruzione corretta non partirebbe. Con modifiche in
     * sospeso non fa niente: decide l'utente.
     */
    public CompletableFuture<Void> clearFailure() {
        return submit(() -> {
            endUnchangedTransaction();
            return null;
        });
    }

    /**
     * Lascia i lock presi per leggere, che su un database in un file fermano
     * chi scrive da un'altra connessione: chiude la transazione manuale che ha
     * solo letto. Con modifiche in sospeso o un risultato ancora aperto, che
     * ha altre righe da leggere, non tocca niente: decide l'utente.
     *
     * @return falso se resta un risultato aperto
     */
    public CompletableFuture<Boolean> releaseReads() {
        return submitKeepingRead(0, () -> {
            if (openCursor != null) {
                return false;
            }
            checkQueryChange();
            endUnchangedTransaction();
            return true;
        });
    }

    /** Il rollback di una transazione manuale senza modifiche in sospeso. Solo sul thread della sessione. */
    private void endUnchangedTransaction() throws SQLException {
        if (transactionPending || explicitTransaction || connection.getAutoCommit()) {
            return;
        }
        try {
            connection.rollback();
        } catch (SQLException e) {
            // SQLite, fermata una modifica, chiude la transazione da sé e il driver non lo sa: senza
            // riaprirla le istruzioni dopo andrebbero in auto-commit.
            LOG.debug("Rollback dopo un errore: {}", e.getMessage());
            try {
                connection.setAutoCommit(true);
            } catch (SQLException again) {
                LOG.debug("Auto-commit dopo un errore: {}", again.getMessage());
            }
            connection.setAutoCommit(false);
        }
        realignSchema();
    }

    /**
     * Esegue un'istruzione. Se restituisce righe, legge la prima pagina e
     * tiene aperto il cursore per {@link #fetchMore(int)}.
     */
    public CompletableFuture<ExecutionResult> execute(String sql, ExecutionOptions options) {
        return execute(sql, options, null);
    }

    /** Se richiesta, la conferma del commit implicito si fa nello stesso turno dell'istruzione. */
    CompletableFuture<ExecutionResult> execute(String sql, ExecutionOptions options,
            BooleanSupplier confirmImplicitCommit) {
        return execute(sql, options, confirmImplicitCommit, null);
    }

    /** Come {@link #execute}, con i parametri di uno script legati all'istruzione. */
    public CompletableFuture<ExecutionResult> executeBound(String sql, ExecutionOptions options, ScriptBinds binds) {
        return execute(sql, options, null, binds);
    }

    private CompletableFuture<ExecutionResult> execute(String sql, ExecutionOptions options,
            BooleanSupplier confirmImplicitCommit, ScriptBinds binds) {
        StatementKind kind = SqlClassifier.classify(sql, plugin.flavor());
        try {
            ReadOnlyModeException.check(sql, plugin.flavor());
            guard(kind, options);
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
        long trace = options.trace();
        boolean retryableRead = kind == StatementKind.QUERY && !smartQuery(kind);
        return submitDiscarding(trace, () -> {
            failIfSessionStateLost();
            ensureConnected(retryableRead);
            align(options.database());
            failIfStrayed(options.database());
            failIfSchemaLost();
            PerfTrace.mark(trace, Phase.CONNECTED);
            if (confirmImplicitCommit != null && commitsPending(sql) && !confirmImplicitCommit.getAsBoolean()) {
                throw new CancellationException();
            }
            if (kind.modifies()) {
                // Il risultato di prima si lascia comunque: qui serve l'auto-commit vero.
                closeCursor();
            }
            boolean pendingBefore = transactionPending;
            boolean switched = smartBegin(kind);
            try {
                scriptBinds = binds;
                ExecutionResult result = runCopied(sql, kind, options);
                if (movesSchema(sql)) {
                    rememberSchema();
                }
                return result;
            } catch (SQLException e) {
                if (!realignTransaction() && settleImplicitCommit(kind, sql)) {
                    committedByDatabase = pendingBefore;
                }
                smartUndo(switched);
                // Anche una SELECT dell'editor può aver già scritto tramite una funzione o una vista: si ripete
                // solo se la connessione è caduta prima di mandarla.
                return afterFailure(e, pendingBefore, e instanceof LostBeforeSending
                        ? () -> runLocating(sql, kind, options) : null);
            } catch (RuntimeException e) {
                smartUndo(switched);
                throw e;
            } finally {
                scriptBinds = null;
            }
        });
    }

    /** I parametri dell'istruzione in corso, solo sul thread della sessione. */
    private ScriptBinds scriptBinds;

    /**
     * Esegue più istruzioni, tutte o nessuna: in auto-commit in una transazione sua, confermata alla
     * fine; in una transazione manuale dopo un savepoint, così a un errore resta il lavoro di prima, e
     * la conferma la decide l'utente. Le conferme sono quelle di {@link #execute}. Serve un motore con
     * il DDL nelle transazioni ({@link DatabasePlugin#transactionalDdl}), e fra le istruzioni non ci
     * dev'essere un {@code COMMIT}: chi chiama controlla.
     *
     * @param done quante istruzioni sono riuscite finora, dal thread della sessione; a un errore sono
     *     annullate anche quelle
     * @return quante istruzioni ha eseguito
     */
    public CompletableFuture<Integer> executeWhole(List<String> statements, ExecutionOptions options,
            java.util.function.IntConsumer done) {
        return executeWhole(statements, options, done, null);
    }

    CompletableFuture<Integer> executeSourceSwap(DatabasePlugin.SourceSwap swap, ExecutionOptions options,
            java.util.function.IntConsumer done) {
        return executeWhole(swap.statements(), options, done, swap);
    }

    private CompletableFuture<Integer> executeWhole(List<String> statements, ExecutionOptions options,
            java.util.function.IntConsumer done, DatabasePlugin.SourceSwap swap) {
        List<String> list = List.copyOf(statements);
        try {
            for (String sql : list) {
                ReadOnlyModeException.check(sql, plugin.flavor());
                guard(SqlClassifier.classify(sql, plugin.flavor()), options);
            }
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
        return submitDiscarding(options.trace(), () -> {
            failIfSessionStateLost();
            ensureConnected();
            align(options.database());
            failIfStrayed(options.database());
            failIfSchemaLost();
            if (held != null) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.CHANGE_PENDING));
            }
            closeCursor();
            boolean pendingBefore = transactionPending;
            int logged = transactionLog.total();
            boolean switched = smartBegin(StatementKind.DDL);
            boolean auto = connection.getAutoCommit();
            boolean ok = false;
            if (swap != null) {
                cancelRequested = false;
            }
            try {
                int total = inTransaction(() -> {
                    if (swap != null && !swap.restore().equals(plugin.definitionOf(connection, swap.checkedNode()))) {
                        throw new ExplainedSQLException(Explanation.of(EngineProblem.SOURCE_CHANGED,
                                swap.checkedNode().qualifiedName()));
                    }
                    for (int i = 0; i < list.size(); i++) {
                        if ((i > 0 || swap != null) && cancelRequested) {
                            throw new CancelledBeforeRun();
                        }
                        int at = i;
                        copying(list.get(i), () -> run(list.get(at),
                                SqlClassifier.classify(list.get(at), plugin.flavor()), options));
                        if (movesSchema(list.get(i))) {
                            rememberSchema();
                        }
                        done.accept(i + 1);
                    }
                    if (swap != null && !swap.complete().equals(plugin.definitionOf(connection,
                            swap.checkedNode()).complete())) {
                        throw new ExplainedSQLException(Explanation.of(EngineProblem.SOURCE_NOT_RECREATED,
                                swap.checkedNode().qualifiedName()));
                    }
                    if (swap != null && cancelRequested) {
                        throw new CancelledBeforeRun();
                    }
                    closeCursor();
                    return list.size();
                });
                ok = true;
                return total;
            } finally {
                if (auto || !ok) {
                    // Confermate o annullate qui: in sospeso resta solo ciò che c'era prima, se c'è ancora.
                    transactionPending &= pendingBefore;
                    transactionLog.keepFirst(logged);
                    schemaSettled();
                }
                smartUndo(switched && !ok);
                if (!ok) {
                    // Annullato anche un cambio di schema fatto qui.
                    realignSchema();
                }
            }
        });
    }

    /** Chi tiene le copie di ripristino di questa sessione. */
    private volatile RestoreCopies restoreCopies;

    /** Accende le copie di ripristino; {@code null} per spegnerle. */
    public void restoreCopies(RestoreCopies copies) {
        this.restoreCopies = copies;
    }

    /**
     * Confronta una copia con le righe di adesso. Legge soltanto.
     *
     * @param copy la copia
     * @return il confronto, da cui scrivere lo script
     */
    public CompletableFuture<RestorePreview> restorePreview(RestoreCopy copy) {
        return onConnection(c -> {
            var t = copy;
            deer.client.db.TableInfo info = MetadataService.tableToEdit(plugin, c, new MetaNode(
                    deer.client.db.MetaKind.TABLE, t.table(), t.catalog(), t.schema(), null, null, "", false));
            if (info.columns().isEmpty()) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.RESTORE_NOT_SIMPLE));
            }
            return RestorePreview.of(copy, info, RestoreCapture.current(plugin, c, info, copy));
        });
    }

    private static boolean rewritesRows(String sql) {
        String verb = DataChange.firstWord(sql);
        return verb.equals("UPDATE") || verb.equals("DELETE");
    }

    /** Come {@link #runLocating}, con la copia delle righe nella stessa transazione. */
    private ExecutionResult runCopied(String sql, StatementKind kind, ExecutionOptions options)
            throws SQLException {
        RestoreCopies copies = restoreCopies;
        if (copies == null || copies.limits().isEmpty() || !rewritesRows(sql)) {
            return runLocating(sql, kind, options);
        }
        boolean auto = connection.getAutoCommit() && supportsTransactions();
        boolean pendingBefore = transactionPending;
        int logged = transactionLog.total();
        if (auto) {
            connection.setAutoCommit(false);
        }
        boolean ok = false;
        try {
            ExecutionResult result = copying(sql, () -> runLocating(sql, kind, options));
            if (auto) {
                connection.commit();
            }
            ok = true;
            return result;
        } finally {
            if (auto) {
                try {
                    if (!ok) {
                        connection.rollback();
                    }
                } finally {
                    connection.setAutoCommit(true);
                    transactionPending = pendingBefore;
                    transactionLog.keepFirst(logged);
                }
            }
        }
    }

    private interface Work<T> {
        T run() throws SQLException;
    }

    /** Copia le righe, esegue e conserva la copia; se non si può copiare, prima chiede. */
    private <T> T copying(String sql, Work<T> work) throws SQLException {
        RestoreCopies copies = restoreCopies;
        var limits = copies == null ? Optional.<RestoreCopies.Limits>empty() : copies.limits();
        if (limits.isEmpty() || !rewritesRows(sql)) {
            return work.run();
        }
        RestoreCapture capture = null;
        Explanation why = null;
        Savepoint mark = mark();
        try {
            capture = RestoreCapture.before(plugin, connection, sql, List.of(), limits.get().maxRows());
            why = overLimit(capture, limits.get());
        } catch (RestoreCapture.Refused e) {
            why = e.why;
        } catch (SQLException | RuntimeException e) {
            why = Explanation.of(EngineProblem.RESTORE_READ_FAILED, Explanation.detail(e));
        }
        if (why != null) {
            // Si annulla la lettura, e con lei i blocchi sulle righe, prima di aspettare la risposta.
            if (mark != null) {
                connection.rollback(mark);
            }
            if (!copies.proceedWithout(why)) {
                throw new CancellationException();
            }
            return work.run();
        }
        T result = work.run();
        keep(capture, sql);
        return result;
    }

    private Savepoint mark() {
        try {
            return connection.getAutoCommit() ? null : connection.setSavepoint();
        } catch (SQLException e) {
            LOG.debug("Savepoint non disponibile: {}", e.getMessage());
            return null;
        }
    }

    private static Explanation overLimit(RestoreCapture capture, RestoreCopies.Limits limits) {
        if (capture.rows() > limits.maxRows()) {
            return Explanation.of(EngineProblem.RESTORE_TOO_MANY_ROWS, limits.maxRows());
        }
        return capture.bytes() > limits.maxBytes()
                ? Explanation.of(EngineProblem.RESTORE_TOO_BIG, limits.maxBytes() / (1024 * 1024)) : null;
    }

    /** Le righe di un salvataggio della griglia: la condizione di ogni istruzione con i suoi parametri. */
    private RestoreCapture captureGrid(List<BoundStatement> list) throws SQLException {
        RestoreCopies copies = restoreCopies;
        var limits = copies == null ? Optional.<RestoreCopies.Limits>empty() : copies.limits();
        List<BoundStatement> changing = list.stream().filter(s -> rewritesRows(s.sql())).toList();
        if (limits.isEmpty() || changing.isEmpty()) {
            return null;
        }
        Explanation why = changing.size() > limits.get().maxRows()
                ? Explanation.of(EngineProblem.RESTORE_TOO_MANY_ROWS, limits.get().maxRows()) : null;
        RestoreCapture all = null;
        Savepoint mark = mark();
        try {
            for (int i = 0; why == null && i < changing.size(); i++) {
                BoundStatement st = changing.get(i);
                var target = deer.client.sql.DmlTarget.parse(st.sql(), plugin.flavor()).orElse(null);
                int inWhere = target == null ? 0 : (int) new deer.client.sql.SqlLexer(plugin.flavor())
                        .tokenize(target.where()).stream().filter(t -> t.text().equals("?")).count();
                RestoreCapture one = RestoreCapture.before(plugin, connection, st.sql(),
                        st.params().subList(st.params().size() - inWhere, st.params().size()),
                        limits.get().maxRows());
                if (all == null) {
                    all = one;
                } else if (!all.merge(one)) {
                    why = Explanation.of(EngineProblem.RESTORE_NOT_SIMPLE);
                }
            }
            if (why == null) {
                why = overLimit(all, limits.get());
            }
        } catch (RestoreCapture.Refused e) {
            why = e.why;
        } catch (SQLException | RuntimeException e) {
            why = Explanation.of(EngineProblem.RESTORE_READ_FAILED, Explanation.detail(e));
        }
        if (why == null) {
            return all;
        }
        if (mark != null) {
            connection.rollback(mark);
        }
        if (!copies.proceedWithout(why)) {
            throw new CancellationException();
        }
        return null;
    }

    /** Una copia che non si riesce a scrivere non annulla la modifica già fatta: lo si registra. */
    private void keep(RestoreCapture capture, String sql) {
        RestoreCopies copies = restoreCopies;
        if (copies == null || capture.rows() == 0) {
            return;
        }
        try {
            copies.save(capture.after(profile.id(), sql));
        } catch (SQLException | RuntimeException e) {
            LOG.warn("Copia di ripristino non conservata: {}", e.getClass().getSimpleName());
        }
    }

    /**
     * {@link #run}, stabilendo prima, se richiesto, quale tabella legge la lettura: nello stesso lavoro,
     * così nessun'altra istruzione della sessione cambia lo schema in mezzo.
     */
    private ExecutionResult runLocating(String sql, StatementKind kind, ExecutionOptions options)
            throws SQLException {
        if (!options.locateTable() || kind != StatementKind.QUERY) {
            return run(sql, kind, options);
        }
        // Prima il risultato di prima: con un cursore che scorre alcuni driver non accettano altro.
        closeCursor();
        // La ricerca della tabella fa parte dell'istruzione: un annullamento che arriva da qui in poi la ferma.
        cancelRequested = false;
        deer.client.db.TableOrigin origin = locate(sql);
        ExecutionResult result = runNow(sql, kind, options);
        return origin != null && result instanceof ExecutionResult.Rows rows ? rows.withOrigin(origin) : result;
    }

    private deer.client.db.TableOrigin locate(String sql) throws LostBeforeSending {
        try {
            var source = plugin.singleTableSource(sql);
            // Dopo un «USE» altrove, il nome senza catalogo del salvataggio andrebbe nel database di prima.
            if (source.isEmpty() || !plugin.usesCatalogs()
                    && !Objects.equals(homeCatalog, connection.getCatalog())) {
                return null;
            }
            return plugin.locateTable(connection, source.get(), running::set).orElse(null);
        } catch (SQLException | RuntimeException | AbstractMethodError e) {
            if (e instanceof SQLException error && ConnectionHealth.seemsLost(error, connection)) {
                throw new LostBeforeSending(error);
            }
            // Non si sa, anche perché un driver vecchio non ha getSchema: il risultato resta in sola lettura.
            LOG.debug("Tabella d'origine non stabilita: {}", e.getMessage());
            return null;
        } finally {
            running.set(null);
        }
    }

    /** Lo schema della sessione, se un'istruzione lo ha cambiato; vuoto il testo se non ne ha più uno. */
    public Optional<String> movedSchema() {
        return Optional.ofNullable(movedSchema);
    }

    private boolean movesSchema(String sql) {
        List<Token> tokens = new SqlLexer(plugin.flavor()).tokenize(sql).stream().filter(Token::significant)
                .limit(2).toList();
        if (tokens.isEmpty()) {
            return false;
        }
        return switch (tokens.getFirst().text().toUpperCase(Locale.ROOT)) {
            case "USE", "DISCARD" -> true;
            case "SET", "RESET" -> SCHEMA_WORDS.matcher(sql).find();
            case "ALTER" -> tokens.size() > 1 && tokens.get(1).text().equalsIgnoreCase("SESSION")
                    && SCHEMA_WORDS.matcher(sql).find();
            default -> sql.toLowerCase(Locale.ROOT).contains("set_config");
        };
    }

    private static String readSessionLabel(DatabasePlugin plugin, Connection connection) {
        try {
            return plugin.sessionLabel(connection).orElse(null);
        } catch (SQLException | RuntimeException | AbstractMethodError e) {
            LOG.debug("Contesto della sessione non letto: {}", e.getMessage());
            return null;
        }
    }

    /** L'edizione, o ciò che il motore tiene in vista, com'era all'ultimo cambio; senza viaggi. */
    public Optional<String> sessionLabel() {
        return Optional.ofNullable(sessionLabel);
    }

    /** Se compilare {@code sql} crea una copia nell'edizione corrente: nome ed edizione di partenza. */
    public CompletableFuture<Optional<List<String>>> copyOnCompile(String sql) {
        if (!plugin.compiles(sql)) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        return submitKeepingRead(0, () -> {
            ensureConnected();
            return plugin.copyOnCompile(connection, sql);
        });
    }

    /** Rilegge lo schema della sessione e come rimetterlo. Solo sul thread della sessione; non lancia. */
    private void rememberSchema() {
        sessionLabel = readSessionLabel(plugin, connection);
        if (plugin.setSchemaSql("x").isEmpty()) {
            return;
        }
        if (plugin.usesCatalogs() && plugin.usesSchemas()) {
            // Qui «USE» può scegliere un catalogo o uno schema, e uno solo dei due non basta a rimetterli.
            schemaUnrestorable = true;
            // Il vuoto lasciato da una riconnessione non vale più: il selettore tiene la scelta nuova.
            movedSchema = null;
            return;
        }
        try {
            movedSchema = plugin.currentSchema(connection).orElse("");
            restoreSchema = plugin.restoreSchemaSql(connection).orElse(null);
        } catch (SQLException | RuntimeException | AbstractMethodError e) {
            LOG.debug("Schema della sessione non letto: {}", e.getMessage());
        }
    }

    /**
     * Dopo la fine di una transazione, comunque sia finita: annullarla annulla anche un {@code SET} fatto
     * lì dentro, e un {@code SET LOCAL} finisce con lei. Se l'auto-commit è spento, la transazione che
     * queste letture aprono si chiude subito: per l'utente non ce n'è nessuna, e il livello di isolamento
     * si cambia solo fuori. Solo sul thread della sessione; non lancia.
     */
    private void realignSchema() {
        if (movedSchema == null || plugin.usesCatalogs() && plugin.usesSchemas()) {
            return;
        }
        try {
            // Dopo un COMMIT AND CHAIN la transazione aperta è dell'utente, e non si tocca.
            boolean outside = !connection.getAutoCommit() && plugin.outsideTransaction(connection);
            rememberSchema();
            if (outside) {
                connection.rollback();
            }
        } catch (SQLException | RuntimeException e) {
            LOG.debug("Schema della sessione non riletto: {}", e.getMessage());
        }
    }

    /** Una volta sola, dopo una riconnessione che non ha rimesso lo schema scelto. */
    private void failIfSchemaLost() throws DatabaseException {
        if (schemaLost) {
            schemaLost = false;
            throw new ExplainedDatabaseException(Explanation.of(EngineProblem.SCHEMA_NOT_RESTORED));
        }
    }

    /**
     * Dopo un errore, prima di annullare: se il database ha chiuso la
     * transazione da solo ({@link DatabasePlugin#reopenClosedTransaction}) lo
     * stato della sessione torna quello vero, e i savepoint presi prima non ci
     * sono più. Solo sul thread della sessione; non lancia.
     *
     * @return vero se la transazione era chiusa
     */
    boolean realignTransaction() {
        if (forced) {
            return false;
        }
        try {
            if (!transactionClosedByDatabase()) {
                return false;
            }
            Held h = held;
            held = null;
            if (transactionPending) {
                changesUndone = true;
                rolledBackByDatabase = true;
            }
            if (transactionPending || explicitTransaction) {
                transactionEnded();
            }
            if (h != null && h.wasAutoCommit()) {
                connection.setAutoCommit(true);
                autoCommitState = true;
            }
            return true;
        } catch (SQLException | RuntimeException e) {
            LOG.warn("Connessione {}: stato della transazione non noto dopo un errore: {}", profile.name(),
                    e.getMessage());
            return false;
        }
    }

    private boolean transactionClosedByDatabase() throws SQLException {
        try {
            return plugin.reopenClosedTransaction(connection);
        } catch (SQLException e) {
            // Un annullamento vale finché resta un cursore aperto, ormai interrotto anche lui.
            awaitCancel();
            closeCursor();
            return plugin.reopenClosedTransaction(connection);
        }
    }

    /** L'errore da consegnare: se il database ha annullato le modifiche in sospeso, lo dice. */
    private DatabaseException afterRealign(DatabaseException error) {
        if (error instanceof SimulationBarrier.Refused) {
            // Il rifiuto arriva prima di chiedere il lavoro al driver.
            return error;
        }
        realignTransaction();
        if (committedByDatabase) {
            return new ExplainedDatabaseException(
                    Explanation.of(EngineProblem.COMMITTED_BY_DATABASE, Explanation.detail(error)),
                    error.sqlState(), error.vendorCode(), error);
        }
        return rolledBackByDatabase ? new ExplainedDatabaseException(
                Explanation.of(EngineProblem.ROLLED_BACK_BY_DATABASE, Explanation.detail(error)),
                error.sqlState(), error.vendorCode(), error) : error;
    }

    /** Fine di una transazione: registro vuoto e ritorno al commit automatico se era acceso. */
    private void transactionEnded() throws SQLException {
        transactionEnded(false);
    }

    private void transactionEnded(boolean restoreAutoCommit) throws SQLException {
        forgetEstimates();
        transactionPending = false;
        transactionLog.clear();
        schemaSettled();
        // COMMIT AND CHAIN ha già aperto la transazione successiva dell'utente.
        boolean resumeAuto = restoreAutoCommit || (explicitTransaction ? !plugin.insideTransaction(connection)
                : smart && !connection.getAutoCommit());
        if (resumeAuto) {
            connection.setAutoCommit(true);
            explicitTransaction = false;
            autoCommitState = true;
        }
        realignSchema();
    }

    /**
     * Vero se ci sono modifiche in sospeso e questa istruzione le confermerebbe da sola
     * ({@link DatabasePlugin#ddlCommits}): dopo, un rollback non le annulla più. La sessione non chiede niente: chi
     * esegue per conto di una persona lo dice prima.
     */
    public boolean commitsPending(String sql) {
        return transactionPending && DataChange.changesSchema(sql) && plugin.ddlCommits(withoutComments(sql));
    }

    /**
     * Dopo un'istruzione che può aver confermato la transazione da sola, un DDL o una procedura, anche se è fallita:
     * lo chiede al server, e se non c'è più niente in sospeso lo stato della sessione lo dice. Non lancia.
     *
     * @return vero se la transazione è finita così
     */
    private boolean settleImplicitCommit(StatementKind kind, String sql) {
        boolean may = kind == StatementKind.OTHER || DataChange.changesSchema(sql)
                || List.of("CALL", "BEGIN").contains(DataChange.firstWord(sql));
        if (!may || !transactionPending || forced) {
            return false;
        }
        try {
            if (connection.getAutoCommit() || plugin.uncommittedChanges(connection).orElse(true)) {
                return false;
            }
            transactionEnded();
            return true;
        } catch (SQLException | RuntimeException e) {
            LOG.debug("Modifiche in sospeso non note: {}", e.getMessage());
            return false;
        }
    }

    /**
     * In modalità smart, prima di una modifica con l'auto-commit acceso, lo
     * spegne: la modifica resta in una transazione fino a commit o rollback.
     */
    private boolean smartBegin(StatementKind kind) throws SQLException {
        if (smart && kind.modifies() && connection.getAutoCommit()) {
            connection.setAutoCommit(false);
            autoCommitState = false;
            return true;
        }
        return false;
    }

    /** Se la prima modifica della modalità smart fallisce, si torna all'auto-commit. */
    private void smartUndo(boolean switched) {
        if (!switched || transactionPending) {
            return;
        }
        try {
            connection.rollback();
            connection.setAutoCommit(true);
            autoCommitState = true;
        } catch (SQLException e) {
            LOG.debug("Ritorno all'auto-commit: {}", e.getMessage());
        }
    }

    /** Aggiunge un'istruzione al log se è una modifica dentro una transazione aperta. */
    private void logStatement(StatementKind kind, String sql) throws SQLException {
        if (kind.modifies() && !connection.getAutoCommit()) {
            transactionLog.add(sql.strip());
        }
    }

    /** Vero se il profilo chiede la riconnessione automatica e la sessione sa riaprire la connessione. */
    private boolean reconnectEnabled() {
        return profile.options().autoReconnect() && mainOpener != null;
    }

    /**
     * Cambia dopo quanta inattività la connessione si prova prima di usarla
     * (predefinito {@link ConnectionHealth#IDLE_BEFORE_VALIDATION}); per le prove.
     */
    void validateAfterIdle(Duration idle) {
        this.validateAfterIdle = java.util.Objects.requireNonNull(idle, "idle");
    }

    /**
     * Prima di eseguire, con la riconnessione automatica: se la connessione
     * non risponde la riapre. Se c'era una transazione aperta le sue modifiche
     * sono perse, e l'errore lo dice invece di eseguire l'istruzione.
     *
     * <p>La prova costa un viaggio al server, quindi si fa solo quando serve:
     * dopo un'inattività di almeno {@link #validateAfterIdle(Duration)} (15
     * secondi), o dopo un errore di connessione. Le istruzioni una dopo
     * l'altra controllano solo {@link Connection#isClosed()}, che non va in
     * rete. La prova dura al massimo {@link ConnectionHealth#VALIDATION_TIMEOUT}
     * anche se il driver ignora il tempo di {@link Connection#isValid(int)}:
     * una rete muta si riconosce in due secondi invece di restare appesi.
     */
    private void ensureConnected() throws SQLException, DatabaseException {
        ensureConnected(false);
    }

    /**
     * Come {@link #ensureConnected()}. Con {@code query} e il keep-alive acceso, la
     * connessione che il keep-alive ha trovato viva da meno di un suo giro più
     * {@link #KEEP_ALIVE_SLACK} non si prova di nuovo: la prima lettura dopo
     * una pausa non paga un viaggio in più. Una modifica, una
     * transazione aperta o un errore di connessione recente la provano sempre.
     */
    private void ensureConnected(boolean query) throws SQLException, DatabaseException {
        ensureOpen(query);
        // Ogni lavoro parte dal database del profilo: la scheda che ne vuole un altro lo dice ({@link #align}).
        align(null);
    }

    /**
     * Porta la connessione sul database chiesto per un solo lavoro; con {@code null} torna a quello di prima.
     * La connessione è condivisa: la {@code USE} di una scheda non deve valere per le altre né per la griglia,
     * quella di uno script senza scheda invece resta.
     */
    private void align(String wanted) throws SQLException {
        if (!plugin.listsDatabases() || wanted == null && borrowedFrom == null) {
            return;
        }
        String now = database != null ? database : connection.getCatalog();
        String target = wanted != null ? wanted : borrowedFrom;
        if (!target.equals(now)) {
            if (!separateDatabases) {
                try {
                    connection.setCatalog(target);
                } catch (SQLException e) {
                    if (databaseOpener == null) {
                        throw e;
                    }
                    separateDatabases = true;
                }
            }
            if (separateDatabases && !moveTo(now, target)) {
                return;
            }
        }
        database = target;
        borrowedFrom = wanted == null ? null : borrowedFrom != null ? borrowedFrom : now;
    }

    /**
     * Passa alla connessione di un altro database, aprendola se serve. Con una transazione aperta non si
     * passa: quello che non chiede un database, come Commit e Rollback, resta dov'è la transazione.
     */
    private boolean moveTo(String from, String target) throws SQLException {
        if (transactionPending || explicitTransaction) {
            return false;
        }
        Connection next = elsewhere.remove(target);
        if (next == null || next.isClosed()) {
            try {
                next = databaseOpener.apply(target).open();
            } catch (DatabaseException e) {
                throw new SQLException(e.getMessage(), e);
            }
            ConnectionCounter.opened(profile.id(), ConnectionCounter.Role.EDITOR);
        }
        next.setAutoCommit(connection.getAutoCommit());
        elsewhere.put(from, connection);
        connection = next;
        serverSessionId = readSessionId(plugin, next);
        return true;
    }

    /** Dopo {@link #align}: un'istruzione non va nel database di una transazione aperta altrove. */
    private void failIfStrayed(String wanted) throws DatabaseException {
        if (separateDatabases) {
            String target = wanted != null ? wanted : borrowedFrom;
            if (target != null && !target.equals(database)) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.DATABASE_PENDING));
            }
        }
    }

    void otherDatabases(java.util.function.Function<String, ConnectionFactory.Opener> opener) {
        this.databaseOpener = opener;
    }

    /** Il database di apertura della connessione, o {@code null} se il driver non lo dice. */
    public String homeDatabase() {
        return homeCatalog;
    }

    private void ensureOpen(boolean query) throws SQLException, DatabaseException {
        java.time.Instant now = java.time.Instant.now();
        boolean idle = Duration.between(lastUse, now).compareTo(validateAfterIdle) >= 0;
        lastUse = now;
        tellStartupWarning();
        if (reopenPending) {
            // Dopo una chiusura forzata non riaperta subito: l'utente sa già della transazione persa.
            reconnectForUser();
            return;
        }
        if (!reconnectEnabled()) {
            return;
        }
        if (idle && query && !suspect && !transactionPending && keptAlive(now)) {
            idle = false;
        }
        boolean valid;
        if (idle || suspect) {
            validations.incrementAndGet();
            valid = ConnectionHealth.isAlive(connection, ConnectionHealth.VALIDATION_TIMEOUT);
        } else {
            try {
                valid = !connection.isClosed();
            } catch (SQLException e) {
                valid = false;
            }
        }
        if (valid) {
            suspect = false;
            return;
        }
        // Anche subito dopo BEGIN non si può eseguire la prima modifica fuori dalla transazione.
        boolean lost = transactionPending || explicitTransaction;
        reconnectForUser();
        if (lost) {
            throw new ExplainedDatabaseException(Explanation.of(EngineProblem.LOST_BEFORE_STATEMENT));
        }
    }

    /** Una volta sola, dopo che la sessione ha buttato una connessione viva ({@link #sessionStateLost}). */
    private void failIfSessionStateLost() throws SQLException, DatabaseException {
        if (!sessionStateLost) {
            return;
        }
        tellStartupWarning();
        if (reopenPending) {
            reconnectForUser();
        }
        sessionStateLost = false;
        throw new ExplainedDatabaseException(Explanation.of(EngineProblem.SESSION_STATE_LOST));
    }

    /**
     * Se una riapertura che nessuno ha visto fallire, come quella del
     * keep-alive, può avere lasciato scritture delle query d'avvio, lo dice una
     * volta invece di riaprire: l'istruzione dopo riapre.
     */
    private void tellStartupWarning() throws DatabaseException {
        Explanation warning = startupWarning;
        if (warning != null) {
            startupWarning = null;
            throw new ExplainedDatabaseException(warning);
        }
    }

    /** Riapre per un'istruzione dell'utente: se non riesce l'errore arriva a lui, con il suo avviso. */
    private void reconnectForUser() throws SQLException, DatabaseException {
        try {
            reconnect();
        } catch (DatabaseException e) {
            startupWarning = null;
            throw e;
        }
    }

    /**
     * L'errore di un'istruzione dopo cui la connessione non si è riaperta: quello
     * dell'istruzione, con l'avviso se le query d'avvio possono avere scritto.
     */
    private SQLException withStartupWarning(SQLException error) throws DatabaseException {
        if (startupWarning != null) {
            startupWarning = null;
            throw new ExplainedDatabaseException(Explanation.of(EngineProblem.STARTUP_UNCERTAIN, error.getMessage()),
                    error.getSQLState(), error.getErrorCode(), error);
        }
        return error;
    }

    /** Il margine oltre il giro del keep-alive in cui la sua risposta vale ancora. */
    static final Duration KEEP_ALIVE_SLACK = Duration.ofSeconds(5);

    /** Vero se il keep-alive ha avuto risposta da meno di un suo giro più il margine. */
    private boolean keptAlive(java.time.Instant now) {
        java.time.Instant last = lastKeepAlive;
        int every = profile.options().keepAliveSeconds();
        return keepAlive != null && every > 0 && last != null
                && Duration.between(last, now).compareTo(Duration.ofSeconds(every).plus(KEEP_ALIVE_SLACK)) < 0;
    }

    /** Quante volte la connessione si è provata prima di un'istruzione; per i test. */
    int validations() {
        return validations.get();
    }

    /**
     * Dopo un errore di un'istruzione. Se la connessione è caduta e la
     * riconnessione automatica è accesa, la riapre, poi:
     * <ul>
     *   <li>con una transazione aperta prima dell'istruzione, dice che le sue
     *       modifiche sono perse e non ripete nulla;</li>
     *   <li>se il chiamante fornisce una lettura ripetibile in {@code retry},
     *       la ripete una volta sulla connessione nuova;</li>
     *   <li>altrimenti segnala l'esito incerto: l'istruzione potrebbe essere
     *       già arrivata al database.</li>
     * </ul>
     * Senza riconnessione automatica, o se la connessione è viva, rilancia
     * l'errore com'è.
     */
    private <T> T afterFailure(SQLException error, boolean pendingBefore, SqlCall<T> retry)
            throws SQLException, DatabaseException {
        if (TimeLimit.isExpired(error)) {
            // Non si ripete: ricomincerebbe da capo. La connessione si prova prima dell'istruzione dopo.
            suspect = true;
            throw error;
        }
        if (forced || !reconnectEnabled() || !ConnectionHealth.isLost(error, connection)) {
            // Dopo una chiusura forzata non si ripete nulla, nemmeno una lettura: la riapre submit().
            throw error;
        }
        suspect = true;
        if (startupWarning != null) {
            // Una riapertura è appena fallita: riprovare ripeterebbe le query d'avvio.
            throw withStartupWarning(error);
        }
        boolean lost = pendingBefore || explicitTransaction;
        try {
            reconnect();
        } catch (SQLException | DatabaseException e) {
            error.addSuppressed(e);
            if (!lost && retry == null && startupWarning == null) {
                throw uncertainStatement(error);
            }
            throw withStartupWarning(error);
        }
        if (!lost && retry != null) {
            // Senza lo schema di prima la lettura ripetuta leggerebbe un'altra tabella.
            failIfSchemaLost();
        }
        if (lost) {
            throw new ExplainedDatabaseException(Explanation.of(EngineProblem.LOST_PENDING, error.getMessage()), error);
        }
        if (retry == null) {
            throw uncertainStatement(error);
        }
        LOG.info("Connessione {} caduta durante una lettura: riaperta, la lettura si ripete una volta",
                profile.name());
        return retry.call();
    }

    private static DatabaseException uncertainStatement(SQLException error) {
        return new ExplainedDatabaseException(Explanation.of(EngineProblem.LOST_WRITE, error.getMessage()), error);
    }

    /** Riapre la connessione principale con le stesse impostazioni di sessione. */
    private void reconnect() throws SQLException, DatabaseException {
        // Il cursore e la connessione vecchi si chiudono senza aspettare una rete muta.
        Statement cursor = openStatement;
        openStatement = null;
        openCursor = null;
        openQuery = null;
        openCursorId = 0;
        openColumns = List.of();
        pendingRow = Ahead.NONE;
        forgetReadTransaction();
        ConnectionHealth.closeQuietly(cursor);
        ConnectionHealth.closeQuietly(connection);
        elsewhere.values().forEach(ConnectionHealth::closeQuietly);
        elsewhere.clear();
        Connection fresh;
        try {
            fresh = mainOpener.open();
        } catch (DatabaseException e) {
            ConnectionFactory.startupUncertain(e).ifPresent(warning -> {
                startupWarning = warning;
                startupHeld = true;
            });
            throw e;
        }
        ConnectionCounter.opened(profile.id(), ConnectionCounter.Role.EDITOR);
        boolean auto = smart || explicitTransaction || autoCommitState;
        if (schemaUnrestorable) {
            schemaUnrestorable = false;
            schemaLost = true;
            movedSchema = "";
        }
        String restored = null;
        if (restoreSchema != null) {
            // In auto-commit: un rollback dopo non lo deve annullare.
            try (Statement st = fresh.createStatement()) {
                fresh.setAutoCommit(true);
                st.execute(restoreSchema);
                // Come per una USE scritta dall'utente: il driver, e la conferma, lavorano sul database rimesso.
                restored = UsedDatabase.follow(plugin, fresh, restoreSchema).orElse(null);
                // In PostgreSQL «$user» dipende dal ruolo: perso un SET ROLE, lo stesso percorso porta altrove.
                String actual = plugin.currentSchema(fresh).orElse("");
                if (!actual.equals(movedSchema)) {
                    schemaLost = true;
                    movedSchema = actual;
                }
            } catch (SQLException e) {
                LOG.warn("Connessione {}: schema non ripristinato: {}", profile.name(), e.getMessage());
                schemaLost = true;
                movedSchema = "";
                restoreSchema = null;
                restored = null;
            }
        }
        fresh.setAutoCommit(auto);
        if (isolation != deer.client.core.IsolationLevel.DEFAULT) {
            fresh.setTransactionIsolation(isolation.jdbcLevel());
        } else if (profile.options().isolation() != isolation) {
            // Chi riapre ha rimesso il livello del profilo, ma nella sessione si era scelto quello del driver.
            restoreDefaultIsolation(fresh);
        }
        connection = fresh;
        serverSessionId = readSessionId(plugin, fresh);
        sessionLabel = readSessionLabel(plugin, fresh);
        borrowedFrom = null;
        explicitTransaction = false;
        autoCommitState = auto;
        changesUndone |= transactionPending;
        transactionPending = false;
        transactionLog.clear();
        suspect = false;
        startupWarning = null;
        startupHeld = false;
        reopenPending = false;
        // Una USE scritta prima della caduta vale ancora solo se si è rimessa: se no è quello dell'apertura.
        database = restored;
        if (restored == null && opensElsewhere()) {
            readDatabase();
        }
        LOG.info("Connessione {} riaperta", profile.name());
    }

    /**
     * Il database su cui lavora la connessione adesso: quello del profilo, o quello scelto dopo con
     * {@code USE}, dal catalogo predefinito o dall'URL scritto a mano. Vuoto se non si sa. Serve a nominare
     * la destinazione prima di un'operazione che distrugge. Non fa viaggi: si può chiedere dal thread
     * dell'interfaccia.
     */
    public String databaseName() {
        String now = database;
        return now == null ? profile.database() : now;
    }

    /** Dopo l'apertura: il database scelto dall'avvio, o quello che dice il driver. Sul thread della sessione. */
    private void readDatabase() {
        String now = profile.options().bootstrapQueries().stream().flatMap(q -> UsedDatabase.of(q).stream())
                .reduce((first, last) -> last).orElse(null);
        try {
            now = now == null ? connection.getCatalog() : now;
        } catch (SQLException | RuntimeException | AbstractMethodError e) {
            LOG.debug("Il driver non dice il database di {}: {}", profile.name(), e.getMessage());
        }
        database = now == null || now.isBlank() ? null : now;
    }

    /** @return l'identificatore sul server di questa sessione, se si conosce */
    public java.util.Optional<String> serverSessionId() {
        return java.util.Optional.of(serverSessionId).filter(id -> !id.isEmpty());
    }

    /**
     * Legge il piano della query in esecuzione in una sessione, sulla connessione
     * laterale: la query osservata non si ferma, nemmeno se è quella di questa sessione.
     *
     * @param sessionId la sessione del server da osservare
     * @return le operazioni, vuote se non esegue nulla che si misuri
     */
    public CompletableFuture<List<deer.client.db.LivePlanSource.Step>> liveSteps(String sessionId) {
        CompletableFuture<List<deer.client.db.LivePlanSource.Step>> result = new CompletableFuture<>();
        Thread.ofVirtual().start(() -> {
            try {
                deer.client.db.LivePlanSource source = plugin.livePlan().orElseThrow();
                result.complete(withSideConnection(c -> source.read(c, sessionId)));
            } catch (SQLException | DatabaseException | RuntimeException e) {
                result.completeExceptionally(e);
            }
        });
        return result;
    }

    /** Vero se il database su cui si lavora dopo l'apertura può non essere quello del profilo. */
    private boolean opensElsewhere() {
        return profile.database().isBlank() || !profile.options().defaultCatalog().isBlank()
                || !profile.options().bootstrapQueries().isEmpty();
    }

    /**
     * Ogni {@code seconds} secondi, se la sessione è ferma, esegue la query
     * leggera del plugin ({@link DatabasePlugin#keepAliveQuery()}). Se fallisce
     * e la riconnessione automatica è accesa, riapre la connessione (senza
     * transazione aperta, e non dopo una riapertura che può avere lasciato
     * scritture delle query d'avvio); altrimenti lo scrive nel log e la prossima
     * istruzione mostrerà l'errore.
     */
    private void startKeepAlive(int seconds) {
        var scheduler = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon()
                .name("keepalive-" + profile.name()).factory());
        keepAlive = scheduler;
        scheduler.scheduleWithFixedDelay(() -> {
            if (closed || startupHeld || queued.get() > 0 || running.get() != null
                    || java.time.Duration.between(lastUse, java.time.Instant.now()).getSeconds() < seconds) {
                return;
            }
            submit(() -> {
                keepAliveNow();
                return null;
            }).exceptionally(e -> {
                LOG.warn("Keep-alive di {} non riuscito: {}", profile.name(), e.getMessage());
                return null;
            });
        }, seconds, seconds, java.util.concurrent.TimeUnit.SECONDS);
    }

    /**
     * Una volta il keep-alive, sul thread della sessione. Con la riconnessione
     * automatica la query ha al massimo dieci secondi anche se il driver non
     * rispetta il suo tempo: una rete muta non ferma la sessione.
     */
    private void keepAliveNow() throws SQLException, DatabaseException {
        if (deer.client.core.SimulationMode.isOn(profile.id())) {
            // In simulazione la connessione dell'editor non riceve istruzioni, nemmeno quella del keep-alive.
            return;
        }
        // Con il commit manuale anche questa istruzione apre una transazione: se prima non c'era, si chiude.
        boolean outside = !connection.isClosed() && !connection.getAutoCommit()
                && plugin.outsideTransaction(connection);
        keepAliveQuery();
        if (outside && !connection.isClosed() && !connection.getAutoCommit()) {
            connection.rollback();
        }
    }

    private void keepAliveQuery() throws SQLException, DatabaseException {
        if (reconnectEnabled()) {
            if (ConnectionHealth.probe(connection, plugin.keepAliveQuery(), Duration.ofSeconds(10))) {
                lastKeepAlive = java.time.Instant.now();
                return;
            }
            if (transactionPending || explicitTransaction) {
                // La prossima istruzione riapre e dice che la transazione è persa.
                suspect = true;
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.KEEP_ALIVE_LOST));
            }
            if (startupHeld) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.KEEP_ALIVE_LOST));
            }
            reconnect();
            return;
        }
        try (Statement st = connection.createStatement()) {
            st.setQueryTimeout(10);
            if (st.execute(plugin.keepAliveQuery())) {
                st.getResultSet().close();
            }
            lastKeepAlive = java.time.Instant.now();
        }
    }

    /**
     * Esegue subito il keep-alive sul thread della sessione: la stessa
     * prova che il timer fa quando la sessione è ferma.
     */
    public CompletableFuture<Void> ping() {
        return submit(() -> {
            keepAliveNow();
            return null;
        });
    }

    /**
     * Le pagine per chiave di una tabella secondo questa sessione: come
     * {@link KeysetPaging#of}, con ciò che dipende dalla connessione che
     * eseguirà le query ({@link DatabasePlugin#sessionTableInfo}; Oracle e
     * {@code NLS_SORT}), non da quella dei metadati. Vuoto se si resta al
     * modo di prima.
     *
     * @param info la struttura della tabella, o {@code null} se non è ancora nota
     */
    public CompletableFuture<Optional<KeysetPaging>> keysetPaging(TableInfo info, String where, String orderBy) {
        if (info == null) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        SqlCall<Optional<KeysetPaging>> read = () -> {
            var paging = KeysetPaging.of(plugin, plugin.sessionTableInfo(connection, info), where, orderBy);
            return paging.isPresent() && !plugin.keysetNonNull(connection, paging.get().table(), paging.get().key())
                    ? Optional.empty() : paging;
        };
        return submit(() -> {
            ensureConnected();
            boolean pendingBefore = transactionPending;
            try {
                return read.call();
            } catch (SQLException e) {
                return afterFailure(e, pendingBefore, read);
            }
        });
    }

    /**
     * La struttura di una tabella come la vede questa sessione, per chi l'ha appena cambiata. Una tabella
     * nominata senza catalogo o schema prende quelli correnti della sessione, dove il suo DDL l'ha creata: nel
     * risultato ci sono. Un DDL non ancora confermato lo vede solo questa connessione, e allora si legge da qui;
     * altrimenti da quella dei metadati, che con certi motori sa di più ({@link
     * DatabasePlugin#catalogConnectionProperties}).
     *
     * @return la struttura, vuota se la tabella non c'è; qualche driver invece fallisce
     */
    public CompletableFuture<Optional<TableInfo>> tableInfo(MetaNode table) {
        return submit(() -> {
            ensureConnected();
            MetaNode here = located(table);
            return transactionPending ? CompletableFuture.completedFuture(MetadataService.tableToEdit(plugin,
                    connection, here)) : metadata().tableToEdit(here);
        }).thenCompose(read -> read).thenApply(info -> info.columns().isEmpty() ? Optional.empty()
                : Optional.of(info));
    }

    /**
     * La definizione da mostrare e verificare prima di sostituire un oggetto. Come per {@link #tableInfo},
     * un DDL non confermato, anche una rinomina che riscrive una vista, è visibile solo nella sessione.
     */
    public CompletableFuture<DatabasePlugin.SourceDefinition> sourceDefinition(MetaNode node) {
        return submitKeepingRead(0, () -> {
            checkQueryChange();
            if (!transactionPending) {
                return metadata().definition(node);
            }
            ensureConnected();
            failIfSchemaLost();
            return CompletableFuture.completedFuture(plugin.definitionOf(connection, node));
        }).thenCompose(read -> read);
    }

    /**
     * Le colonne di una tabella a cui il valore lo assegna il server, lette da dove la legge {@link #tableInfo}.
     * L'editor le chiede da sé dopo la prima pagina di un risultato: senza modifiche in sospeso vengono dalla
     * connessione dei metadati, e la transazione di lettura resta aperta, senza portare qui il resto.
     */
    public CompletableFuture<deer.client.db.AssignedColumns> assignedColumns(TableInfo table) {
        return submitKeepingRead(0, () -> {
            checkQueryChange();
            if (!transactionPending) {
                return metadata().assignedColumns(table);
            }
            // Con modifiche in sospeso l'auto-commit è spento: non c'è una transazione di lettura da chiudere.
            ensureConnected();
            return CompletableFuture.completedFuture(plugin.assignedColumns(connection, table));
        }).thenCompose(read -> read);
    }

    /**
     * La struttura della tabella che una query leggerebbe adesso in questa sessione, con {@link #tableInfo}.
     *
     * @return vuota se la query non legge una sola tabella, o se non si sa quale
     */
    public CompletableFuture<Optional<TableInfo>> sourceTable(String sql) {
        return submit(() -> {
            ensureConnected();
            deer.client.db.TableOrigin origin = locate(sql);
            return origin == null ? Optional.<MetaNode>empty() : node(origin);
        }).thenCompose(node -> node.map(this::tableInfo)
                .orElseGet(() -> CompletableFuture.completedFuture(Optional.empty())));
    }

    /** Il nodo di una tabella dal nome scritto nella query; vuoto se non si sa come il server lo tiene. */
    private Optional<MetaNode> node(deer.client.db.TableOrigin origin) throws SQLException {
        var names = plugin.identifierCase();
        if (names == deer.client.sql.IdentifierCase.UNKNOWN) {
            var md = connection.getMetaData();
            names = md.storesUpperCaseIdentifiers() ? deer.client.sql.IdentifierCase.UPPER
                    : md.storesLowerCaseIdentifiers() ? deer.client.sql.IdentifierCase.LOWER : names;
        }
        Optional<String> table = names.stored(origin.table(), origin.tableQuoted());
        Optional<String> schema = origin.schema() == null ? Optional.empty()
                : names.stored(origin.schema(), origin.schemaQuoted());
        if (table.isEmpty() || origin.schema() != null && schema.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new MetaNode(deer.client.db.MetaKind.TABLE, table.get(), origin.catalog(),
                schema.orElse(null), null, null, "", false));
    }

    /** La tabella con il catalogo e lo schema correnti, dove il motore li ha e il nodo non li dice. */
    private MetaNode located(MetaNode t) throws SQLException {
        String catalog = t.catalog() == null && plugin.usesCatalogs() ? connection.getCatalog() : t.catalog();
        String schema = t.schema() == null && plugin.usesSchemas() ? connection.getSchema() : t.schema();
        return new MetaNode(t.kind(), t.name(), catalog, schema, t.table(), t.folderOf(), t.detail(), t.leaf());
    }

    /**
     * Una lettura con parametri, una pagina sola, sulla connessione della
     * sessione (la stessa transazione dell'editor). Non tocca il cursore
     * aperto dall'ultima {@link #execute}: la scheda Dati la usa per le
     * pagine per chiave ({@link KeysetPaging}), che si chiedono una alla volta.
     *
     * @param statement la query e i suoi parametri; deve essere una lettura
     * @param pageSize le righe della pagina; se il risultato ne ha di più, {@code hasMore} è vero
     */
    public CompletableFuture<ExecutionResult.Rows> query(BoundStatement statement, int pageSize) {
        return query(statement, pageSize, 0);
    }

    /**
     * Come {@link #query(BoundStatement, int)}, scrivendo le fasi nel registro
     * delle prestazioni ({@link PerfTrace}) sotto {@code trace}: coda,
     * connessione, invio, esecuzione, metadati, prima riga, pagina letta e
     * conversione. Non c'è {@link Phase#CURSOR_CLOSED}, perché il cursore
     * aperto non si tocca.
     *
     * @param trace l'esecuzione nel registro, o 0 per nessuna
     */
    public CompletableFuture<ExecutionResult.Rows> query(BoundStatement statement, int pageSize, long trace) {
        return query(statement, pageSize, trace, false);
    }

    /**
     * Come {@link #query(BoundStatement, int, long)}, scegliendo come leggere i LOB.
     *
     * @param lazyLobs vero se i {@code BLOB} e i {@code CLOB} grandi non si leggono con le righe,
     *     come con {@link ExecutionOptions#lazyLobs()}
     */
    public CompletableFuture<ExecutionResult.Rows> query(BoundStatement statement, int pageSize, long trace,
            boolean lazyLobs) {
        return queryPage(null, statement, pageSize, trace, lazyLobs, KeysetPaging.Page::rows);
    }

    /** Legge una pagina per chiave e conserva la chiave intera per la pagina successiva. */
    public CompletableFuture<KeysetPaging.Page> queryKeyset(KeysetPaging paging, BoundStatement statement,
            int pageSize, long trace, boolean lazyLobs) {
        return queryPage(Objects.requireNonNull(paging), statement, pageSize, trace, lazyLobs, Function.identity());
    }

    private <T> CompletableFuture<T> queryPage(KeysetPaging paging, BoundStatement statement, int pageSize,
            long trace, boolean lazyLobs, Function<KeysetPaging.Page, T> result) {
        if (SqlClassifier.classify(statement.sql(), plugin.flavor()) != StatementKind.QUERY) {
            return CompletableFuture.failedFuture(new DatabaseException("Solo una lettura si esegue così"));
        }
        return submit(trace, () -> {
            ensureConnected();
            PerfTrace.mark(trace, Phase.CONNECTED);
            boolean pendingBefore = transactionPending;
            try {
                return result.apply(readOnce(paging, statement, pageSize, trace, lazyLobs));
            } catch (SQLException e) {
                // Anche una lettura con parametri può chiamare funzioni con effetti.
                return afterFailure(e, pendingBefore, null);
            }
        });
    }

    private KeysetPaging.Page readOnce(KeysetPaging paging, BoundStatement statement, int pageSize, long trace,
            boolean lazyLobs) throws SQLException {
        long start = System.nanoTime();
        try (java.sql.PreparedStatement ps = connection.prepareStatement(statement.sql())) {
            running.set(ps);
            try {
                hintFetchSize(ps, plugin.fetchStrategy().initialFetchSize(Math.max(1, pageSize)));
                for (int i = 0; i < statement.params().size(); i++) {
                    DataEditor.bind(ps, i + 1, statement.params().get(i), plugin);
                }
                PerfTrace.mark(trace, Phase.SENT);
                try (ResultSet rs = ps.executeQuery()) {
                    PerfTrace.mark(trace, Phase.EXECUTED);
                    List<ColumnInfo> columns = columns(rs.getMetaData(), plugin);
                    PerfTrace.mark(trace, Phase.RESULT_METADATA);
                    List<List<Object>> rows = new ArrayList<>();
                    KeysetBoundary boundary = paging == null ? null
                            : new KeysetBoundary(paging.keyIndexes(columns), new ArrayList<>(columns.size()));
                    boolean more = readPage(rs, columns, Ahead.NONE, null, Math.max(1, pageSize), rows, trace,
                            lazyLobs, boundary).present();
                    var result = new ExecutionResult.Rows(statement.sql(), StatementKind.QUERY,
                            Duration.ofNanos(System.nanoTime() - start), warnings(ps.getWarnings()), columns, rows,
                            more);
                    List<Object> last = more && boundary != null ? Collections.unmodifiableList(boundary.row()) : null;
                    return new KeysetPaging.Page(result, last);
                }
            } finally {
                running.set(null);
            }
        }
    }

    /** Le righe successive dell'ultimo risultato. */
    public CompletableFuture<ExecutionResult.Rows> fetchMore(int pageSize) {
        return fetchMore(pageSize, 0);
    }

    /**
     * Le righe successive dell'ultimo risultato, con le fasi scritte
     * nell'esecuzione {@code trace} del registro ({@link PerfTrace}). Legge dal
     * cursore aperto, di chiunque sia: una vista che mostra un risultato
     * preciso usa {@link #fetchMore(long, int, long)}.
     */
    public CompletableFuture<ExecutionResult.Rows> fetchMore(int pageSize, long trace) {
        return submitKeepingRead(trace, () -> {
            if (openCursor == null) {
                return new ExecutionResult.Rows("", StatementKind.QUERY, Duration.ZERO, List.of(), openColumns,
                        List.of(), false);
            }
            return nextPage(pageSize, trace);
        });
    }

    /**
     * Le righe successive del risultato che ha questo cursore
     * ({@link ExecutionResult.Rows#cursor()}), e solo di quello. Se nel
     * frattempo un'altra istruzione ha preso il posto del risultato, se chi
     * lo mostrava lo ha lasciato con {@link #releaseCursor} o se la
     * connessione si è riaperta, non legge niente e fallisce con
     * {@link CursorClosedException}: una richiesta rimasta in coda non
     * prende mai le righe di un altro risultato.
     *
     * <p>Prima di leggere chiede al driver più righe per viaggio, come dice
     * la {@link deer.client.db.FetchStrategy} del plugin: chi continua a
     * scorrere fa meno viaggi.
     *
     * @param cursor il cursore del risultato, diverso da 0
     * @param pageSize le righe da leggere, al più
     * @param trace l'esecuzione nel registro delle fasi, o 0 per nessuna
     */
    public CompletableFuture<ExecutionResult.Rows> fetchMore(long cursor, int pageSize, long trace) {
        if (cursor == 0 || cursor == releasedCursor) {
            return CompletableFuture.failedFuture(new CursorClosedException());
        }
        return submitKeepingRead(trace, () -> {
            if (openCursor == null || cursor != openCursorId) {
                throw new CursorClosedException();
            }
            if (cursor == releasedCursor) {
                closeCursor();
                throw new CursorClosedException();
            }
            return nextPage(pageSize, trace);
        });
    }

    /**
     * Lascia il cursore di un risultato che nessuno mostra più (scheda
     * chiusa, risultato sostituito): le letture ancora in coda per lui non
     * leggono, e il cursore si chiude appena il thread della sessione è
     * libero. Una lettura già cominciata finisce la sua pagina. Se il cursore
     * aperto è ormai di un altro risultato, non lo tocca. Si chiama da
     * qualunque thread e non fallisce.
     *
     * @param cursor il cursore del risultato; 0 non fa niente
     */
    public CompletableFuture<Void> releaseCursor(long cursor) {
        if (cursor == 0 || closed) {
            return CompletableFuture.completedFuture(null);
        }
        releasedCursor = cursor;
        interruptLoad(cursor);
        return submitKeepingRead(0, () -> {
            if (openCursor != null && openCursorId == cursor) {
                closeCursor();
            }
            return (Void) null;
        }).exceptionally(e -> null);
    }

    /**
     * Vero se, nello stato in cui la connessione è adesso, il driver legge i
     * risultati a blocchi dal server
     * ({@link deer.client.db.FetchStrategy.ServerCursors#active}). La sessione
     * non cambia l'auto-commit per renderlo vero: lo dice soltanto. Parla della
     * connessione; per un risultato preciso, letto magari nella transazione di
     * lettura della sessione, c'è {@link #driverHoldsWholeResult(long)}.
     */
    public boolean serverCursorsActive() {
        return plugin.fetchStrategy().serverCursors().active(autoCommitState);
    }

    /**
     * Vero se, nello stato in cui la connessione è adesso, il driver porta di
     * certo tutto il risultato in memoria alla prima riga, qualunque cosa
     * chieda la griglia: la sua memoria cresce con il risultato e il limite
     * di memoria dei risultati non la vede. Falso se il driver legge a
     * blocchi o se non si sa ({@link deer.client.db.FetchStrategy.ServerCursors#UNKNOWN}).
     */
    public boolean driverHoldsWholeResult() {
        return switch (plugin.fetchStrategy().serverCursors()) {
            case NEVER -> true;
            case WITHOUT_AUTOCOMMIT -> autoCommitState;
            case ALWAYS, UNKNOWN -> false;
        };
    }

    /**
     * Come {@link #driverHoldsWholeResult()}, per il risultato che ha questo
     * cursore: falso finché la sessione lo legge a blocchi nella sua
     * transazione di lettura, vero dopo che ne ha portato il resto nel client.
     * Si chiama da qualunque thread.
     */
    public boolean driverHoldsWholeResult(long cursor) {
        if (cursor != 0 && cursor == streamedCursor) {
            return false;
        }
        if (cursor != 0 && cursor == loadedCursor) {
            return true;
        }
        return driverHoldsWholeResult();
    }

    /**
     * Finisce quando il resto di un risultato letto a blocchi è stato portato
     * nel client; per un altro cursore non finisce mai.
     */
    public CompletableFuture<Void> wholeResultLoaded(long cursor) {
        if (cursor != 0 && cursor == streamedCursor) {
            return loaded.copy();
        }
        return cursor != 0 && cursor == loadedCursor
                ? CompletableFuture.completedFuture(null) : new CompletableFuture<>();
    }

    /**
     * Chi mostra questo risultato ne vuole tutte le righe: il resto passa nel
     * client con una richiesta sola, invece che un blocco per viaggio. Per un
     * risultato che non si legge a blocchi nella transazione della sessione
     * non fa niente. Si chiama da qualunque thread.
     */
    public void wantWholeResult(long cursor) {
        if (cursor != 0 && cursor == streamedCursor) {
            submitKeepingRead(0, () -> {
                loadRestOf(readTransaction, cursor);
                return (Void) null;
            }).exceptionally(e -> null);
        }
    }

    /** Cambia quanto un risultato letto a blocchi può restare fermo ({@link #READ_IDLE}); per le prove. */
    void readIdle(Duration idle) {
        this.readIdle = Objects.requireNonNull(idle, "idle");
    }

    /** Cambia dopo quanto si controlla se la query consegnata ha scritto ({@link #CHECK_IDLE}); per le prove. */
    void checkIdle(Duration idle) {
        this.checkIdle = Objects.requireNonNull(idle, "idle");
    }

    /** Cambia quanto può durare la transazione di chi continua a scorrere ({@link #READ_LONGEST}); per le prove. */
    void readLongest(Duration longest) {
        this.readLongest = Objects.requireNonNull(longest, "longest");
    }

    /** Quante pagine successive sono state lette dal driver da quando la sessione è aperta; per i test. */
    int pagesFetched() {
        return pagesFetched.get();
    }

    /** Le righe per viaggio chieste per il cursore aperto, o 0 se è chiuso; per i test, sul thread della sessione. */
    CompletableFuture<Integer> openFetchSize() {
        return submitKeepingRead(0, () -> openCursor == null ? 0 : openFetchSize);
    }

    /** La pagina successiva del cursore aperto. Solo sul thread della sessione. */
    private ExecutionResult.Rows nextPage(int pageSize, long trace) throws SQLException, SimulationBarrier.Refused {
        SimulationBarrier.check(profile.id());
        long start = System.nanoTime();
        long id = openCursorId;
        int wanted = plugin.fetchStrategy().nextFetchSize(openPageSize, openFetchSize, openMaxFetchSize);
        if (wanted != openFetchSize && id != loadedCursor) {
            try {
                openCursor.setFetchSize(wanted);
                openFetchSize = wanted;
            } catch (SQLException | RuntimeException e) {
                // È un suggerimento: un driver che non lo accetta continua con il valore di prima.
                LOG.debug("Righe per viaggio non cambiate: {}", e.getMessage());
            }
        }
        List<List<Object>> rows = new ArrayList<>();
        List<ColumnInfo> columns = openColumns;
        String query = openQuery;
        pagesFetched.incrementAndGet();
        Ahead next;
        try {
            next = readPage(openCursor, columns, pendingRow, buffered, Math.max(1, pageSize), rows, trace,
                    openLazyLobs);
        } catch (SQLException | RuntimeException e) {
            // Un errore a metà di una lettura a blocchi: il cursore è perso, e l'auto-commit torna subito.
            // Senza chiuderlo, la richiesta dopo potrebbe dare per finito un risultato che non lo è.
            if (readTransaction != 0 || id == brokenCursor) {
                closeCursor();
            }
            throw e;
        } finally {
            if (openCheckLater) {
                checkLater(query);
            } else {
                noteQueryChange(query);
            }
        }
        pendingRow = next;
        boolean more = next.present();
        if (!more) {
            closeCursor();
        } else if (readTransaction != 0) {
            if (System.nanoTime() - readTransactionStart >= readLongest.toNanos()) {
                loadRestSoon(readTransaction, id);
            } else {
                // Chi scorre continua a blocchi: portare qui tutto il resto farebbe aspettare la pagina dopo.
                loadRestWhenIdle(id);
            }
        }
        return new ExecutionResult.Rows("", StatementKind.QUERY, Duration.ofNanos(System.nanoTime() - start),
                List.of(), columns, rows, more, CompletableFuture.completedFuture(columns), more ? id : 0);
    }

    /** Dà al driver le righe per viaggio; è un suggerimento, e un driver che lo rifiuta non ferma l'istruzione. */
    private static void hintFetchSize(Statement statement, int rows) {
        try {
            statement.setFetchSize(rows);
        } catch (SQLException | RuntimeException e) {
            LOG.debug("Righe per viaggio non accettate ({}): {}", rows, e.getMessage());
        }
    }

    /**
     * Chiede al database di fermare l'istruzione in corso. Si chiama da
     * qualunque thread e non aspetta il driver: la richiesta parte su un
     * altro thread, perché chi chiama può essere l'interfaccia e un driver,
     * per annullare, può aprire una connessione al server.
     *
     * <p>L'annullamento vale solo per l'istruzione in corso adesso: se nel
     * frattempo è finita non parte, e la prossima aspetta che sia arrivato
     * ({@link #awaitCancel}).
     */
    public void cancel() {
        // La lettura del resto non è un'istruzione per il driver: Statement.cancel non la ferma.
        interruptLoad(0);
        Statement statement = requestCancel();
        if (statement != null) {
            CompletableFuture<Void> previous = cancelling;
            cancelling = CompletableFuture.allOf(previous, CompletableFuture.runAsync(() -> {
                if (running.get() == statement) {
                    cancelOnDriver(statement);
                }
            }));
        }
        BulkInsert bulk = loading.get();
        if (bulk != null) {
            CompletableFuture<Void> previous = cancelling;
            cancelling = CompletableFuture.allOf(previous, CompletableFuture.runAsync(() -> {
                if (loading.get() == bulk) {
                    try {
                        bulk.cancel();
                    } catch (SQLException e) {
                        LOG.warn("Annullamento non riuscito: {}", e.getMessage());
                    }
                }
            }));
        }
    }

    /**
     * Aspetta l'annullamento ancora in viaggio prima di una nuova istruzione.
     * Alcuni driver (SQLite) annullano ciò che gira sulla connessione, non lo
     * statement: arrivato tardi, fermerebbe l'istruzione dopo. L'attesa
     * ha un limite, perché un driver può restare fermo sulla rete.
     */
    private void awaitCancel() {
        CompletableFuture<Void> pending = cancelling;
        if (forced || pending.isDone()) {
            return;
        }
        try {
            pending.get(CANCEL_WAIT_MILLIS, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            LOG.debug("Annullamento ancora in corso: si prosegue ({})", e.toString());
        }
    }

    /** Annota la richiesta e rende l'istruzione in corso, o {@code null}. Non parla con il driver. */
    private Statement requestCancel() {
        cancelRequested = true;
        return running.get();
    }

    private static void cancelOnDriver(Statement statement) {
        try {
            statement.cancel();
        } catch (SQLException e) {
            LOG.warn("Annullamento non riuscito: {}", e.getMessage());
        }
    }

    /**
     * Chiude di forza la connessione dell'editor, per quando {@link #cancel()}
     * non basta: il driver ignora l'annullamento, o il server non lo ascolta
     * finché la chiamata non finisce. Si chiama da qualunque thread e non
     * aspetta il server: la connessione si interrompe con
     * {@link Connection#abort} (o si chiude, dove il driver non lo sa fare),
     * così l'istruzione in corso esce con un errore.
     *
     * <p>Poi il thread della sessione riapre la connessione, con le stesse
     * impostazioni, anche se la riconnessione automatica del profilo è
     * spenta: la chiusura l'ha chiesta l'utente. L'istruzione interrotta non
     * si ripete mai, nemmeno se è una lettura, e il suo errore lo dice; le
     * modifiche non confermate della transazione aperta sono perse. Se la
     * riapertura non riesce, la ritenta la prossima istruzione.
     *
     * <p>Chi chiama chiede prima conferma all'utente: qui non si chiede nulla.
     *
     * @return finisce quando il thread della sessione ha riaperto la
     *     connessione, o ha provato a farlo; non fallisce
     */
    public CompletableFuture<Void> forceClose() {
        if (closed) {
            return CompletableFuture.completedFuture(null);
        }
        forced = true;
        LOG.info("Connessione {}: chiusura forzata richiesta", profile.name());
        // Dove il driver non sa interrompere una connessione in uso, un annullamento in più può bastare.
        Statement statement = requestCancel();
        Connection victim = connection;
        // Su un altro thread: chi chiama può essere l'interfaccia, e un driver può metterci del tempo.
        CompletableFuture.runAsync(() -> {
            if (statement != null) {
                cancelOnDriver(statement);
            }
            ConnectionHealth.abort(victim);
        });
        return submit(() -> {
            reopenAfterForcedClose();
            return null;
        });
    }

    /**
     * Dopo {@link #forceClose()}, sul thread della sessione: toglie lo stato
     * della connessione chiusa (cursore, transazione) e la riapre. Non lancia:
     * se la riapertura non riesce resta da fare, e la ritenta
     * {@link #ensureConnected()} alla prossima istruzione.
     *
     * @return vero se c'era una transazione aperta, le cui modifiche sono perse
     */
    private boolean reopenAfterForcedClose() {
        if (!forced) {
            return false;
        }
        forced = false;
        // Nel dubbio la query può aver scritto: meglio dire che si è perso qualcosa.
        boolean lost = transactionPending || uncheckedQuery != null;
        uncheckedQuery = null;
        openStatement = null;
        openCursor = null;
        openQuery = null;
        openCursorId = 0;
        openColumns = List.of();
        pendingRow = Ahead.NONE;
        forgetReadTransaction();
        // La chiusura l'ha chiesta l'utente: sa già che la sessione ricomincia.
        sessionStateLost = false;
        changesUndone |= lost;
        transactionPending = false;
        transactionLog.clear();
        reopenPending = mainOpener != null;
        if (reopenPending) {
            try {
                reconnect();
            } catch (SQLException | DatabaseException | RuntimeException e) {
                LOG.warn("Connessione {}: non riaperta dopo la chiusura forzata: {}", profile.name(),
                        e.getMessage());
            }
        }
        // Un DDL nella transazione persa: chi ascolta rilegge la struttura.
        schemaSettled();
        return lost;
    }

    /** L'errore dell'istruzione interrotta da {@link #forceClose()}: dice che cosa è successo e che non si ripete. */
    private DatabaseException forcedCloseError(Exception error) {
        boolean lost = reopenAfterForcedClose();
        boolean reopened = mainOpener != null && !reopenPending;
        Explanation closed = Explanation.of(
                reopened ? EngineProblem.CLOSED_AND_REOPENED : EngineProblem.CLOSED_ON_REQUEST);
        return new ExplainedDatabaseException(
                lost ? Explanation.of(EngineProblem.AND_CHANGES_LOST, closed) : closed, error);
    }

    /** Un debug con due connessioni sue: quella che esegue la routine si apre come quella dell'editor. */
    public DebugRun debugRun(deer.client.db.debug.RoutineDebugger debugger) {
        return new DebugRun(debugger, metadataOpener, mainOpener);
    }

    /**
     * Chi esegue le istruzioni dell'amministrazione (utenti, privilegi,
     * manutenzione) su una connessione sua, fuori dalle transazioni
     * dell'editor. Ogni chiamata ne dà uno nuovo, con il suo annullamento.
     */
    public AdminExecutor admin() {
        return new AdminExecutor(profile, metadataOpener, this::fireSchemaChange);
    }

    public synchronized MetadataService metadata() throws DatabaseException {
        if (metadata == null) {
            metadata = new MetadataService(plugin, catalogOpener, profile.id());
            metadata.otherDatabases(databaseOpener);
        }
        return metadata;
    }

    /** @return i tipi in più della versione del server */
    public CompletableFuture<java.util.List<String>> versionTypes() {
        return submit(() -> plugin.versionTypes(connection.getMetaData().getDatabaseMajorVersion()));
    }

    /** @return nome e versione del server, per chi salva un piano */
    public CompletableFuture<String> serverDescription() {
        return submit(() -> connection.getMetaData().getDatabaseProductName() + " "
                + connection.getMetaData().getDatabaseProductVersion());
    }

    /**
     * Il piano di esecuzione di un'istruzione, con le istruzioni che il plugin
     * indica in {@link DatabasePlugin#explain(String, boolean)}: tutte le righe
     * del piano in un solo risultato, senza pagine.
     *
     * <p>Con {@code analyze} vero, e se il dialetto lo permette, il database
     * esegue davvero l'istruzione per misurarla. Se l'istruzione modifica
     * qualcosa (secondo {@link SqlClassifier}):
     * <ul>
     *   <li>su una connessione in sola lettura si rifiuta con {@link DatabaseException};</li>
     *   <li>chiede le stesse conferme di {@link #execute} (istruzioni distruttive, ambienti protetti);</li>
     *   <li>gira in una transazione che si annulla sempre alla fine: con l'auto-commit si
     *       spegne e si riaccende, in una transazione manuale si usa un savepoint, così il
     *       lavoro già fatto dall'utente resta. Se il driver non ha savepoint si rifiuta.</li>
     * </ul>
     * Ciò che non è transazionale (sequenze, effetti fuori dal database) non si annulla.
     */
    public CompletableFuture<ExecutionResult.Rows> explain(String sql, boolean analyze, ExecutionOptions options) {
        StatementKind kind = SqlClassifier.classify(sql, plugin.flavor());
        List<String> statements = plugin.explain(sql, analyze);
        boolean executes = analyze && !statements.equals(plugin.explain(sql, false));
        boolean undo = executes && kind.modifies();
        if (undo) {
            try {
                ReadOnlyModeException.check("sql", "il piano con ANALYZE (esegue davvero l'istruzione)");
                if (profile.readOnly()) {
                    throw new ExplainedDatabaseException(Explanation.of(EngineProblem.ANALYZE_READ_ONLY,
                            profile.name()));
                }
                guard(kind, options);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }
        return submit(() -> {
            failIfSchemaLost();
            long start = System.nanoTime();
            boolean auto = connection.getAutoCommit();
            Savepoint savepoint = null;
            if (undo) {
                if (auto) {
                    connection.setAutoCommit(false);
                } else {
                    savepoint = connection.setSavepoint();
                }
            }
            try {
                return analyze ? limited(kind, options, () -> explainRows(statements, start))
                        : explainRows(statements, start);
            } finally {
                explainCleanup(analyze);
                if (undo) {
                    if (auto) {
                        try {
                            connection.rollback();
                        } finally {
                            connection.setAutoCommit(true);
                        }
                    } else {
                        connection.rollback(savepoint);
                        releaseQuietly(savepoint);
                    }
                }
            }
        });
    }

    /**
     * Il piano misurato di una query che legge, per i motori che la eseguono con un comando a parte.
     * Gira in una transazione annullata alla fine, così ciò che una funzione scrivesse non resta due volte;
     * dove il driver non ha savepoint, in una transazione manuale gira e basta.
     */
    public CompletableFuture<ExecutionResult.Rows> measureQuery(String sql, ExecutionOptions options) {
        StatementKind kind = SqlClassifier.classify(sql, plugin.flavor());
        if (kind != StatementKind.QUERY) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("solo le query di lettura"));
        }
        List<String> statements = plugin.explain(sql, true);
        return submit(() -> {
            align(options.database());
            failIfStrayed(options.database());
            failIfSchemaLost();
            cancelRequested = false;
            long start = System.nanoTime();
            boolean auto = connection.getAutoCommit();
            Savepoint savepoint = null;
            if (auto) {
                connection.setAutoCommit(false);
            } else {
                try {
                    savepoint = connection.setSavepoint();
                } catch (java.sql.SQLFeatureNotSupportedException e) {
                    LOG.debug("Senza savepoint: {}", e.getMessage());
                }
            }
            try {
                return limited(kind, options, () -> explainRows(statements, start));
            } finally {
                explainCleanup(true);
                if (auto) {
                    try {
                        connection.rollback();
                    } finally {
                        connection.setAutoCommit(true);
                    }
                } else if (savepoint != null) {
                    connection.rollback(savepoint);
                    releaseQuietly(savepoint);
                }
            }
        });
    }

    private ExecutionResult.Rows explainRows(List<String> statements, long start) throws SQLException {
        List<String> warnings = new ArrayList<>();
        for (int i = 0; i < statements.size() - 1; i++) {
            try (Statement st = connection.createStatement()) {
                running.set(st);
                // Una query da misurare va letta tutta, o i conteggi restano parziali.
                if (st.execute(statements.get(i))) {
                    try (ResultSet rs = st.getResultSet()) {
                        while (rs.next()) {
                            // Le righe non servono.
                        }
                    }
                }
                warnings.addAll(warnings(st.getWarnings()));
            } finally {
                running.set(null);
            }
        }
        String last = statements.getLast();
        try (Statement st = connection.createStatement()) {
            running.set(st);
            // Il piano è l'ultimo risultato con righe: alcuni dialetti (SQL Server con
            // STATISTICS PROFILE) restituiscono prima le righe della query e poi il piano.
            boolean isResult = st.execute(last);
            List<ColumnInfo> columns = null;
            List<List<Object>> rows = null;
            boolean more = false;
            for (int guard = 0; guard < MAX_EXPLAIN_RESULTS; guard++) {
                if (isResult) {
                    try (ResultSet rs = st.getResultSet()) {
                        columns = columns(rs.getMetaData(), plugin);
                        rows = new ArrayList<>();
                        more = readPage(rs, columns, Ahead.NONE, null, EXPLAIN_MAX_ROWS, rows, 0, false).present();
                    }
                } else if (st.getUpdateCount() == -1) {
                    break;
                }
                isResult = st.getMoreResults();
                if (!isResult && st.getUpdateCount() == -1) {
                    break;
                }
            }
            if (rows == null) {
                throw new ExplainedSQLException(Explanation.of(EngineProblem.NO_PLAN_ROWS));
            }
            warnings.addAll(warnings(st.getWarnings()));
            return new ExecutionResult.Rows(String.join(";\n", statements), StatementKind.QUERY,
                    Duration.ofNanos(System.nanoTime() - start), warnings, columns, rows, more);
        } finally {
            running.set(null);
        }
    }

    /**
     * Rimette la sessione com'era dopo il piano, con le istruzioni di
     * {@link DatabasePlugin#explainCleanup(boolean)}. Un errore qui si scrive nel
     * log e non nasconde quello del piano.
     */
    private void explainCleanup(boolean analyze) {
        for (String sql : plugin.explainCleanup(analyze)) {
            try (Statement st = connection.createStatement()) {
                st.execute(sql);
            } catch (SQLException e) {
                LOG.warn("Ripristino dopo il piano di esecuzione non riuscito: {}", e.getMessage());
            }
        }
    }

    /**
     * Esegue le istruzioni dell'editor dati ({@link DataEditor}) tutte insieme,
     * in una transazione.
     *
     * <ul>
     *   <li>In sola lettura si rifiuta; negli ambienti protetti, e per le
     *       istruzioni distruttive, chiede conferma come {@link #execute}:
     *       {@link ConfirmationRequiredException} finché {@code options} non è confermato.</li>
     *   <li>Con l'auto-commit: commit alla fine, rollback al primo errore.</li>
     *   <li>In una transazione manuale la transazione resta aperta e
     *       {@link #transactionPending()} diventa vero; a un errore si torna al
     *       savepoint preso all'inizio, così il lavoro precedente dell'utente resta. Se il
     *       driver non ha savepoint si annulla la transazione intera, e il messaggio lo dice.</li>
     *   <li>Ogni {@code UPDATE} e {@code DELETE} deve toccare esattamente una riga:
     *       altrimenti si annulla tutto e l'errore mostra l'istruzione con i suoi valori.</li>
     * </ul>
     *
     * @return il numero di righe toccate
     */
    public CompletableFuture<Integer> apply(List<BoundStatement> statements, ExecutionOptions options) {
        return apply(statements, null, options);
    }

    /**
     * Come sopra, ma prima di scrivere controlla, nella stessa transazione, che le righe siano come le ha lette la
     * griglia; altrimenti non scrive niente e fallisce con {@link RowConflictException}.
     *
     * @param checks le righe da confrontare ({@link DataEditor#checks}); {@code null} per non controllare
     */
    public CompletableFuture<Integer> apply(List<BoundStatement> statements, RowChecks checks,
            ExecutionOptions options) {
        return apply(statements, checks, options, () -> false);
    }

    /** Come sopra, per un'importazione: annullata tra un'istruzione e l'altra, non resta niente di quelle fatte. */
    public CompletableFuture<Integer> apply(List<BoundStatement> statements, ExecutionOptions options,
            BooleanSupplier cancelled) {
        return apply(statements, null, options, cancelled);
    }

    private CompletableFuture<Integer> apply(List<BoundStatement> statements, RowChecks checks,
            ExecutionOptions options, BooleanSupplier cancelled) {
        List<BoundStatement> list = List.copyOf(statements);
        try {
            ReadOnlyModeException.check("data", "la modifica dei dati");
            SimulationBarrier.check(profile.id());
            for (BoundStatement st : list) {
                guardWrite(SqlClassifier.classify(st.sql(), plugin.flavor()), options);
            }
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
        if (list.isEmpty()) {
            return CompletableFuture.completedFuture(0);
        }
        return submit(() -> {
            failIfSessionStateLost();
            ensureConnected();
            boolean pendingBefore = transactionPending;
            boolean switched = smartBegin(StatementKind.DML);
            try {
                return applyNow(list, checks, cancelled);
            } catch (SQLException e) {
                smartUndo(switched);
                return afterFailure(e, pendingBefore, null);
            } catch (DatabaseException | RuntimeException e) {
                smartUndo(switched);
                throw e;
            }
        });
    }

    private int applyNow(List<BoundStatement> list, RowChecks checks, BooleanSupplier cancelled) throws SQLException, DatabaseException {
        forgetEstimates();
        // Prima di inTransaction: in auto-commit la transazione è sua, e a conferma fatta non resta da annotare.
        boolean manual = !connection.getAutoCommit();
        return writing(() -> {
            if (checks != null) {
                checks.run(connection, running::set);
            }
            RestoreCapture copy = captureGrid(list);
            int total = 0;
            for (int i = 0; i < list.size(); i++) {
                BoundStatement st = list.get(i);
                if (cancelled.getAsBoolean()) {
                    throw new ExplainedDatabaseException(Explanation.of(EngineProblem.IMPORT_CANCELLED));
                }
                try (PreparedStatement ps = connection.prepareStatement(st.sql())) {
                    running.set(ps);
                    for (int p = 0; p < st.params().size(); p++) {
                        DataEditor.bind(ps, p + 1, st.params().get(p), plugin);
                    }
                    int count = ps.executeUpdate();
                    String verb = st.sql().stripLeading().toUpperCase(Locale.ROOT);
                    if ((verb.startsWith("UPDATE") || verb.startsWith("DELETE")) && count != 1) {
                        // I valori di una colonna di password non si ripetono nel messaggio.
                        Explanation wrong = Explanation.of(EngineProblem.APPLY_COUNT, i + 1, count,
                                TraceMasking.sql(DataEditor.inline(st, plugin::valueLiteral), "•••"));
                        throw new ExplainedDatabaseException(
                                count == 0 ? Explanation.of(EngineProblem.MAYBE_CHANGED, wrong) : wrong);
                    }
                    total += Math.max(count, 0);
                } finally {
                    running.set(null);
                }
            }
            if (copy != null) {
                keep(copy, DataEditor.preview(list, plugin::valueLiteral));
            }
            if (manual) {
                for (BoundStatement st : list) {
                    logStatement(StatementKind.DML, ControlCharacters.statement(plugin,
                            literals -> DataEditor.inline(st, literals)));
                }
            }
            return total;
        });
    }

    /**
     * Esegue una query e passa le righe a {@code sink} una alla volta, senza
     * tenerle in memoria: serve a esportare un risultato intero. I valori sono
     * convertiti come nella griglia ({@link ValueFormatter}); il driver legge
     * {@link ExecutionOptions#fetchSize()} righe per viaggio, o quelle che la
     * strategia del plugin dice per la lettura intera
     * ({@link deer.client.db.FetchStrategy#streamFetchSize}). Alcuni driver
     * leggono davvero a blocchi solo fuori dall'auto-commit: per questo, con
     * l'auto-commit attivo, la lettura gira in una transazione che si conferma
     * alla fine. Con {@link ExecutionOptions#wholeValues()} testi e binari arrivano interi, i
     * binari come {@code byte[]}. {@link #cancel()} la ferma. Le conferme sono quelle di
     * {@link #execute}.
     *
     * @return il numero di righe passate a {@code sink}
     */
    public CompletableFuture<Long> stream(String sql, ExecutionOptions options, RowSink sink) {
        StatementKind kind = SqlClassifier.classify(sql, plugin.flavor());
        try {
            ReadOnlyModeException.check(sql, plugin.flavor());
            guard(kind, options);
            if (kind == StatementKind.DDL || kind == StatementKind.TRANSACTION) {
                // Righe non ne danno mai: meglio dirlo prima di aver cambiato lo schema o chiuso la transazione.
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.NOT_EXPORTABLE));
            }
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
        return submit(() -> {
            failIfSessionStateLost();
            ensureConnected();
            align(options.database());
            failIfStrayed(options.database());
            failIfSchemaLost();
            cancelRequested = false;
            if (kind.modifies()) {
                return streamChange(sql, kind, options, sink);
            }
            boolean auto = connection.getAutoCommit() && supportsTransactions();
            if (auto) {
                connection.setAutoCommit(false);
            }
            boolean ok = false;
            try {
                long count = streamRows(sql, options, sink);
                ok = true;
                return count;
            } finally {
                if (!ok) {
                    realignTransaction();
                }
                if (auto && ok && smartQuery(kind)) {
                    settleSmartQuery(sql);
                } else if (auto) {
                    try {
                        if (ok) {
                            connection.commit();
                        } else {
                            connection.rollback();
                        }
                    } finally {
                        connection.setAutoCommit(true);
                    }
                } else if (kind == StatementKind.QUERY) {
                    noteQueryChange(sql);
                }
            }
        });
    }

    /**
     * Una modifica che dà righe, come un {@code UPDATE … RETURNING}: segue le regole di {@link #execute}, cioè la
     * modalità smart apre la transazione e il registro la elenca. Se l'export non riesce la modifica si annulla,
     * e in una transazione manuale resta il lavoro di prima.
     */
    private long streamChange(String sql, StatementKind kind, ExecutionOptions options, RowSink sink)
            throws SQLException, DatabaseException {
        closeCursor();
        forgetEstimates();
        boolean switched = smartBegin(kind);
        boolean ok = false;
        try {
            long count = inTransaction(() -> streamRows(sql, options, sink));
            ok = true;
            logStatement(kind, sql);
            return count;
        } finally {
            smartUndo(switched && !ok);
        }
    }

    /** Esegue e passa le righe a {@code sink}; della transazione si occupa chi chiama. */
    private long streamRows(String sql, ExecutionOptions options, RowSink sink)
            throws SQLException, DatabaseException {
        try (Statement st = connection.createStatement()) {
            running.set(st);
            st.setFetchSize(plugin.fetchStrategy().streamFetchSize(options.fetchSize()));
            boolean several = SqlScriptSplitter.severalResults(sql, plugin.flavor());
            boolean isRows = st.execute(plugin.serverText(sql));
            while (several && !isRows && st.getUpdateCount() != -1) {
                isRows = st.getMoreResults();
            }
            if (!isRows) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.NOT_EXPORTABLE));
            }
            long count = 0;
            try (ResultSet rs = st.getResultSet()) {
                List<ColumnInfo> columns = columns(rs.getMetaData(), plugin);
                sink.start(columns);
                BitSet noLocalTime = new BitSet();
                while (rs.next()) {
                    if (cancelRequested) {
                        throw new ExplainedDatabaseException(Explanation.of(EngineProblem.EXPORT_CANCELLED));
                    }
                    List<Object> row = new ArrayList<>(columns.size());
                    for (int i = 0; i < columns.size(); i++) {
                        int type = ServerTemporal.readType(columns.get(i), plugin);
                        Object value = options.wholeValues() && ValueFormatter.isBinary(type)
                                ? ValueFormatter.wholeBinary(rs, i + 1, columns.get(i).label())
                                : ValueFormatter.read(rs, i + 1, type, false, noLocalTime,
                                        plugin, options.wholeValues());
                        if (options.wholeValues() && value instanceof ValueFormatter.Binary) {
                            // Un binario in una colonna di un altro tipo, come SQLite permette.
                            value = ValueFormatter.wholeBinary(rs, i + 1, columns.get(i).label());
                        }
                        row.add(value);
                    }
                    sink.row(row);
                    count++;
                }
                sink.end();
            }
            while (several && (st.getMoreResults() || st.getUpdateCount() != -1)) {
                // Il file ha il primo risultato, ma il resto del lotto gira lo stesso e può fallire.
            }
            return count;
        } catch (IOException e) {
            throw new ExplainedDatabaseException(Explanation.of(EngineProblem.WRITE_FAILED, Explanation.detail(e)),
                    e);
        } finally {
            running.set(null);
        }
    }

    /**
     * Inserisce righe in una tabella con il caricamento del motore
     * ({@link DatabasePlugin#bulkInsert}) o con un {@link PreparedStatement} in
     * batch, in una transazione, con le stesse regole di
     * {@link #apply(List, ExecutionOptions)}: sola lettura rifiutata, conferma
     * negli ambienti protetti, commit o rollback con l'auto-commit,
     * transazione lasciata aperta in modalità manuale. Le stringhe dirette a
     * colonne non testuali si convertono con
     * {@link DataEditor#coerce(String, ColumnDef)}, così un CSV si importa così
     * com'è. {@link #cancel()} ferma l'importazione e annulla tutto.
     *
     * @param table la tabella di destinazione
     * @param columns le colonne, nell'ordine dei valori di ogni riga
     * @param rows le righe; ognuna ha un valore per colonna
     * @param batchSize righe per batch degli {@code INSERT}; zero o meno vale 1000
     * @return il numero di righe inserite secondo il database: può essere minore di quelle inviate
     */
    public CompletableFuture<Long> insertBatch(MetaNode table, List<String> columns, Iterator<List<Object>> rows,
            int batchSize, ExecutionOptions options) {
        return insertBatch(table, columns, rows, batchSize, options, null);
    }

    /**
     * Come sopra, per chi vuole gli stessi valori: prima di scriverne uno che il database cambierebbe senza
     * dirlo ({@link DatabasePlugin#keepsValue}) chiede a {@code changes}. Con un sì le righe continuano
     * senza altre domande, con un no non se ne scrive nessuna.
     *
     * @param changes la risposta, sul thread della sessione, a un errore che dice riga, valore e colonna;
     *     {@code null} per non controllare
     */
    public CompletableFuture<Long> insertBatch(MetaNode table, List<String> columns, Iterator<List<Object>> rows,
            int batchSize, ExecutionOptions options, Predicate<DatabaseException> changes) {
        return insertRows(table, columns, rows, batchSize, options, changes).thenApply(InsertedRows::inserted);
    }

    /**
     * Inserisce valori già letti dal database. Dove il tipo è del valore, un testo resta testo anche se
     * la colonna dichiara un tipo diverso.
     */
    public CompletableFuture<Long> insertCopiedBatch(MetaNode table, List<String> columns, Iterator<List<Object>> rows,
            int batchSize, ExecutionOptions options, Predicate<DatabaseException> changes) {
        return insertRows(table, columns, rows, batchSize, options, changes, () -> false, plugin.typesValues())
                .thenApply(InsertedRows::inserted);
    }

    /**
     * Come {@link #insertBatch(MetaNode, List, Iterator, int, ExecutionOptions, Predicate)}, per chi deve dire
     * anche quante righe il database ha ignorato.
     */
    public CompletableFuture<InsertedRows> insertRows(MetaNode table, List<String> columns,
            Iterator<List<Object>> rows, int batchSize, ExecutionOptions options,
            Predicate<DatabaseException> changes) {
        return insertRows(table, columns, rows, batchSize, options, changes, () -> false);
    }

    /**
     * Come sopra, con una richiesta di annullamento che vale solo per questo inserimento,
     * anche se è ancora in coda. La richiesta si controlla tra le chiamate al driver.
     */
    public CompletableFuture<InsertedRows> insertRows(MetaNode table, List<String> columns, Iterator<List<Object>> rows,
            int batchSize, ExecutionOptions options, Predicate<DatabaseException> changes, BooleanSupplier cancelled) {
        return insertRows(table, columns, rows, batchSize, options, changes, cancelled, false);
    }

    private CompletableFuture<InsertedRows> insertRows(MetaNode table, List<String> columns, Iterator<List<Object>> rows,
            int batchSize, ExecutionOptions options, Predicate<DatabaseException> changes, BooleanSupplier cancelled,
            boolean preserveText) {
        List<String> names = List.copyOf(columns);
        try {
            ReadOnlyModeException.check("import", "l'inserimento delle righe");
            SimulationBarrier.check(profile.id());
            guardWrite(StatementKind.DML, options);
            if (names.isEmpty()) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.NO_IMPORT_COLUMNS));
            }
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
        int size = batchSize <= 0 ? 1000 : batchSize;
        return submit(() -> {
            if (cancelled.getAsBoolean()) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.IMPORT_CANCELLED));
            }
            failIfSessionStateLost();
            ensureConnected();
            boolean pendingBefore = transactionPending;
            try {
                return insertNow(table, names, rows, size, changes, cancelled, preserveText);
            } catch (SQLException e) {
                return afterFailure(e, pendingBefore, null);
            }
        });
    }

    /**
     * Inserisce una riga alla volta: quella che il database rifiuta si annulla da sola (savepoint) e il suo
     * errore va a {@code failed}, le altre restano.
     *
     * @param failed riceve il messaggio, sul thread della sessione, subito dopo la riga letta da {@code rows}
     */
    public CompletableFuture<InsertedRows> insertRowsSkippingFailures(MetaNode table, List<String> columns,
            Iterator<List<Object>> rows, ExecutionOptions options, BooleanSupplier cancelled,
            java.util.function.Consumer<String> failed) {
        List<String> names = List.copyOf(columns);
        try {
            ReadOnlyModeException.check("import", "l'inserimento delle righe");
            SimulationBarrier.check(profile.id());
            guardWrite(StatementKind.DML, options);
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
        return submit(() -> {
            failIfSessionStateLost();
            ensureConnected();
            boolean pendingBefore = transactionPending;
            try {
                cancelRequested = false;
                List<ColumnDef> all = plugin.tableInfo(connection, table).columns();
                List<ColumnDef> defs = new ArrayList<>();
                for (String name : names) {
                    defs.add(all.stream().filter(c -> c.name().equals(name)).findFirst()
                            .orElseThrow(() -> new ExplainedDatabaseException(
                                    Explanation.of(EngineProblem.NO_COLUMN_IN, name, table.qualifiedName()))));
                }
                String sql = "INSERT INTO " + plugin.qualified(table) + " ("
                        + String.join(", ", names.stream().map(plugin::quoteIdentifier).toList()) + ") VALUES ("
                        + String.join(", ", names.stream().map(n -> "?").toList()) + ")";
                ImportRows source = new ImportRows(rows, defs, null, cancelled, false);
                return inTransaction(() -> {
                    long written = 0;
                    try (PreparedStatement ps = connection.prepareStatement(sql)) {
                        running.set(ps);
                        while (source.hasNext()) {
                            source.checkCancelled();
                            Savepoint row = mark();
                            try {
                                List<Object> values = source.next();
                                for (int i = 0; i < values.size(); i++) {
                                    DataEditor.bind(ps, i + 1, values.get(i), plugin);
                                }
                                written += ps.executeUpdate();
                                releaseQuietly(row);
                            } catch (SQLException | DatabaseException e) {
                                source.checkCancelled();
                                if (e instanceof SQLException lost && ConnectionHealth.isLost(lost, connection)) {
                                    throw lost;
                                }
                                if (row != null) {
                                    connection.rollback(row);
                                }
                                failed.accept(e.getMessage());
                            }
                        }
                    } finally {
                        running.set(null);
                        source.free();
                    }
                    logStatement(StatementKind.DML, sql + " " + deer.client.db.SqlComment.of(ScriptNote.ROWS,
                            written));
                    return new InsertedRows(written, 0, true);
                });
            } catch (SQLException e) {
                return afterFailure(e, pendingBefore, null);
            }
        });
    }

    private InsertedRows insertNow(MetaNode table, List<String> names, Iterator<List<Object>> rows, int size,
            Predicate<DatabaseException> changes, BooleanSupplier cancelled, boolean preserveText)
            throws SQLException, DatabaseException {
        cancelRequested = false;
        List<ColumnDef> all = plugin.tableInfo(connection, table).columns();
        List<ColumnDef> defs = new ArrayList<>();
        for (String name : names) {
            defs.add(all.stream().filter(c -> c.name().equals(name)).findFirst()
                    .orElseThrow(() -> new ExplainedDatabaseException(
                            Explanation.of(EngineProblem.NO_COLUMN_IN, name, table.qualifiedName()))));
        }
        String sql = "INSERT INTO " + plugin.qualified(table) + " ("
                + String.join(", ", names.stream().map(plugin::quoteIdentifier).toList()) + ") VALUES ("
                + String.join(", ", names.stream().map(n -> "?").toList()) + ")";
        ImportRows source = new ImportRows(rows, defs, changes, cancelled, preserveText);
        return writing(() -> {
            try {
                loadInBulk(table, defs, source);
                if (source.hasNext()) {
                    insertInBatches(sql, source, size);
                }
                source.checkCancelled();
            } finally {
                source.free();
            }
            InsertedRows count = source.count();
            logStatement(StatementKind.DML, sql + " " + deer.client.db.SqlComment.of(ScriptNote.ROWS,
                    count.inserted()));
            return count;
        });
    }

    /**
     * Le righe da importare, con i valori pronti per il driver. Una riga che
     * il caricamento non sa scrivere si rimette in testa con {@link #back}.
     */
    private final class ImportRows {
        private final Iterator<List<Object>> rows;
        private final List<ColumnDef> columns;
        private final BooleanSupplier cancelled;
        private final boolean preserveText;
        /** Chi decide sui decimali; {@code null} per un'importazione, dove un valore che non ci sta è un errore. */
        private final Predicate<DatabaseException> decimals;
        /** Vero dopo il sì a {@link #decimals}. */
        private boolean cutDecimals;
        /** Chi decide su un valore che cambierebbe; {@code null} se non si controlla, o non più. */
        private Predicate<DatabaseException> changes;
        private Blob emptyBlob;
        private Clob emptyClob;
        private NClob emptyNClob;
        private final Deque<List<Object>> returned = new ArrayDeque<>();
        private long read;
        private long inserted;
        private boolean certain = true;

        ImportRows(Iterator<List<Object>> rows, List<ColumnDef> columns, Predicate<DatabaseException> changes,
                BooleanSupplier cancelled, boolean preserveText) {
            this.changes = changes;
            this.decimals = changes;
            this.rows = rows;
            this.columns = columns;
            this.cancelled = cancelled;
            this.preserveText = preserveText;
        }

        boolean hasNext() throws DatabaseException {
            checkCancelled();
            return !returned.isEmpty() || rows.hasNext();
        }

        void checkCancelled() throws DatabaseException {
            if (cancelRequested || cancelled.getAsBoolean()) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.IMPORT_CANCELLED));
            }
        }

        List<Object> next() throws SQLException, DatabaseException {
            checkCancelled();
            if (!returned.isEmpty()) {
                return returned.poll();
            }
            List<Object> row = rows.next();
            if (row.size() != columns.size()) {
                throw new DatabaseException("La riga " + (read + 1) + " ha " + row.size()
                        + " valori invece di " + columns.size());
            }
            List<Object> values = new ArrayList<>(columns.size());
            for (int i = 0; i < columns.size(); i++) {
                try {
                    values.add(value(row.get(i), columns.get(i)));
                } catch (DatabaseException e) {
                    throw new ExplainedDatabaseException(Explanation.of(EngineProblem.IMPORT_ROW, read + 1,
                            Explanation.detail(e)), e);
                }
            }
            read++;
            return values;
        }

        /** Il valore per il driver, controllato se la copia deve essere esatta. */
        private Object value(Object value, ColumnDef column) throws SQLException, DatabaseException {
            Object v = value;
            if (!(preserveText && value instanceof String)) {
                v = DataEditor.bindable(value instanceof String s ? shaped(s, column) : value, column, plugin);
            }
            if (v instanceof BigDecimal d) {
                v = plugin.importDecimal(d, column);
            }
            if (changes != null && !plugin.keepsValue(column, v)) {
                var problem = new ExplainedDatabaseException(Explanation.of(EngineProblem.VALUE_NOT_KEPT,
                        shown(value), column.name(),
                        plugin.shownType(column)));
                if (!changes.test(problem)) {
                    throw problem;
                }
                changes = null;
            }
            return plugin.emptyIsNull() ? emptyLob(v, column) : v;
        }

        /**
         * Un'ora o un istante con più decimali di {@code java.time}, nella forma della colonna. Dove non ci
         * stanno il server arrotonderebbe, anche al giorno dopo: si tronca, e solo con un sì.
         */
        private Object shaped(String s, ColumnDef column) throws DatabaseException {
            // Alcuni driver hanno un numero loro per gli istanti con il fuso: li dice il nome del tipo.
            if (plugin.storesTemporalAsText() || !ServerTemporal.beyondNanos(s) || DataEditor.isText(column.jdbcType())
                    || !ServerTemporal.isTemporal(column.jdbcType()) && !ServerTemporal.zoned(column.typeName())) {
                return s;
            }
            int digits = ServerTemporal.digits(column, plugin);
            if (!cutDecimals && !ServerTemporal.truncated(s, digits).equals(s)) {
                var problem = new ExplainedDatabaseException(Explanation.of(EngineProblem.DECIMALS_NOT_KEPT, s,
                        column.name(), plugin.shownType(column)));
                if (decimals == null || !decimals.test(problem)) {
                    throw problem;
                }
                cutDecimals = true;
            }
            return decimals != null ? ServerTemporal.fitted(s, column, digits) : s;
        }

        /** Il valore in un messaggio: una data come la mostra la griglia, un binario con le prime cifre. */
        private static String shown(Object value) {
            return switch (value) {
                case Temporal t -> ServerTemporal.iso(t);
                case String text when text.isEmpty() -> "''";
                case byte[] b -> "0x" + HexFormat.of().formatHex(b, 0, Math.min(b.length, 16))
                        + (b.length > 16 ? "…" : "");
                default -> String.valueOf(value);
            };
        }

        /**
         * Un LOB vuoto al posto di un testo o di un binario vuoto, che il motore scriverebbe come {@code NULL}
         * ({@link DatabasePlugin#emptyIsNull()}). È lo stesso per tutte le righe.
         */
        private Object emptyLob(Object value, ColumnDef column) throws SQLException {
            if (!(value instanceof String s && s.isEmpty() || value instanceof byte[] b && b.length == 0)) {
                return value;
            }
            return switch (column.jdbcType()) {
                case Types.BLOB -> emptyBlob = emptyBlob == null ? connection.createBlob() : emptyBlob;
                case Types.CLOB -> emptyClob = emptyClob == null ? connection.createClob() : emptyClob;
                case Types.NCLOB -> emptyNClob = emptyNClob == null ? connection.createNClob() : emptyNClob;
                default -> value;
            };
        }

        /** Libera i LOB vuoti, a righe scritte. */
        void free() {
            try {
                if (emptyBlob != null) {
                    emptyBlob.free();
                }
                if (emptyClob != null) {
                    emptyClob.free();
                }
                if (emptyNClob != null) {
                    emptyNClob.free();
                }
            } catch (SQLException e) {
                // Li libera la chiusura della connessione.
                LOG.debug("LOB vuoti non liberati: {}", e.getMessage());
            }
        }

        void back(List<Object> row) {
            returned.addFirst(row);
        }

        /** Rimette in testa più righe, nel loro ordine. */
        void backAll(List<List<Object>> batch) {
            batch.reversed().forEach(this::back);
        }

        /** Righe caricate con il comando del motore, che ne dice il numero o -1. */
        void loaded(long sent, long written) {
            certain &= written >= 0;
            inserted += written < 0 ? sent : Math.min(written, sent);
        }

        /**
         * Gli esiti di un {@code executeBatch}. Un trigger può far contare più righe di quelle inviate, e un
         * driver può mettere il totale in un esito solo: vale la somma, mai oltre le righe del batch.
         */
        void executed(int[] counts, int sent) {
            long sum = 0;
            for (int n : counts) {
                certain &= n >= 0;
                sum += n < 0 ? 1 : n;
            }
            inserted += Math.min(sum, sent);
        }

        InsertedRows count() {
            return new InsertedRows(inserted, read, certain);
        }
    }

    /**
     * Scrive le righe con il caricamento del motore, se il plugin lo dà per
     * questa tabella; si ferma alla prima che non sa scrivere.
     */
    private void loadInBulk(MetaNode table, List<ColumnDef> defs, ImportRows source)
            throws SQLException, DatabaseException {
        if (!source.hasNext()) {
            return;
        }
        Optional<BulkInsert> bulk = plugin.bulkInsert(connection, table, defs);
        if (bulk.isEmpty()) {
            return;
        }
        try (BulkInsert load = bulk.get()) {
            loading.set(load);
            long sent = 0;
            while (source.hasNext()) {
                List<Object> row = source.next();
                if (!load.row(unwrapped(row))) {
                    source.back(row);
                    break;
                }
                sent++;
            }
            source.checkCancelled();
            source.loaded(sent, load.finish());
        } catch (SQLException e) {
            if (cancelRequested) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.IMPORT_CANCELLED), e);
            }
            throw e;
        } finally {
            loading.set(null);
        }
    }

    /** I valori senza il tipo JDBC, che serve solo a un {@link PreparedStatement}. */
    private static List<Object> unwrapped(List<Object> row) {
        List<Object> out = new ArrayList<>(row.size());
        for (Object v : row) {
            out.add(switch (v) {
                case BoundStatement.Typed t -> t.value();
                case deer.client.db.ServerParameter p -> p.value();
                case null, default -> v;
            });
        }
        return out;
    }

    private void insertInBatches(String sql, ImportRows source, int size) throws SQLException, DatabaseException {
        List<List<Object>> batch = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            running.set(ps);
            while (source.hasNext()) {
                List<Object> row = source.next();
                for (int i = 0; i < row.size(); i++) {
                    DataEditor.bind(ps, i + 1, row.get(i), plugin);
                }
                ps.addBatch();
                batch.add(row);
                if (batch.size() >= size) {
                    source.checkCancelled();
                    source.executed(ps.executeBatch(), batch.size());
                    batch.clear();
                }
            }
            if (!batch.isEmpty()) {
                source.checkCancelled();
                source.executed(ps.executeBatch(), batch.size());
            }
        } catch (SQLException e) {
            if (plugin.writesOnlyInAutoCommit(e)) {
                // Il server non ne ha scritta nessuna: le stesse righe ripartono senza transazione (writing).
                source.backAll(batch);
            }
            throw e;
        } finally {
            running.set(null);
        }
    }

    /**
     * Falso per un motore senza transazioni (un motore a colonne, un motore di
     * sole query): il suo driver rifiuta {@code setAutoCommit(false)}. Lì
     * l'editor dati, l'importazione e l'esportazione lavorano in auto-commit:
     * ciò che è già scritto quando un'istruzione fallisce resta scritto.
     */
    private boolean supportsTransactions() {
        try {
            return connection.getMetaData().supportsTransactions();
        } catch (SQLException e) {
            return true;
        }
    }

    /** Il corpo di {@link #inTransaction}. */
    @FunctionalInterface
    private interface TxBody<T> {
        T run() throws SQLException, DatabaseException;
    }

    /**
     * Una scrittura in una transazione ({@link #inTransaction}). Se il server la rifiuta perché in quella tabella
     * scrive solo in auto-commit ({@link DatabasePlugin#writesOnlyInAutoCommit}) la ripete così: non aveva
     * scritto nulla. Lì un errore non annulla le righe già scritte, e il messaggio lo dice. In commit manuale
     * l'errore resta quello del server: la transazione è di chi usa l'editor.
     */
    private <T> T writing(TxBody<T> body) throws SQLException, DatabaseException {
        boolean auto = connection.getAutoCommit();
        try {
            return inTransaction(body);
        } catch (SQLException e) {
            if (!auto || !plugin.writesOnlyInAutoCommit(e)) {
                throw e;
            }
            LOG.debug("La scrittura si ripete in auto-commit: {}", e.getMessage());
        }
        try {
            return body.run();
        } catch (SQLException | DatabaseException e) {
            if (e instanceof SQLException sql && ConnectionHealth.isLost(sql, connection)) {
                throw e;
            }
            throw new ExplainedDatabaseException(cancelRequested || importCancelled(e)
                    ? Explanation.of(EngineProblem.CANCELLED_ROWS_KEPT)
                    : Explanation.of(EngineProblem.ROWS_KEPT, Explanation.detail(e)), e);
        }
    }

    private static boolean importCancelled(Throwable e) {
        return Explanation.find(e).map(Explanation::code).orElse(null) == EngineProblem.IMPORT_CANCELLED;
    }

    /**
     * Esegue {@code body} in una transazione: con l'auto-commit la apre e la
     * chiude (commit o rollback); in modalità manuale la lascia aperta, con un
     * savepoint per annullare solo questo lavoro in caso di errore.
     */
    private <T> T inTransaction(TxBody<T> body) throws SQLException, DatabaseException {
        boolean auto = connection.getAutoCommit();
        if (auto && !supportsTransactions()) {
            try {
                return body.run();
            } catch (DatabaseException e) {
                if (importCancelled(e)) {
                    throw new ExplainedDatabaseException(Explanation.of(EngineProblem.CANCELLED_ROWS_KEPT), e);
                }
                throw e;
            }
        }
        Savepoint savepoint = null;
        if (auto) {
            connection.setAutoCommit(false);
        } else {
            try {
                savepoint = connection.setSavepoint();
            } catch (SQLException e) {
                if (plugin.refusedInFailedTransaction(e)) {
                    // Il lavoro non può cominciare: la transazione la chiude l'utente, con un rollback.
                    throw e;
                }
                LOG.debug("Savepoint non disponibile: {}", e.getMessage());
            }
        }
        try {
            T result = body.run();
            if (auto) {
                connection.commit();
            } else {
                transactionPending = true;
                releaseQuietly(savepoint);
            }
            return result;
        } catch (SQLException | DatabaseException | RuntimeException e) {
            boolean closed = realignTransaction();
            if (auto) {
                connection.rollback();
            } else if (closed) {
                throw e;
            } else if (savepoint != null) {
                connection.rollback(savepoint);
                releaseQuietly(savepoint);
            } else {
                connection.rollback();
                changesUndone |= transactionPending;
                transactionPending = false;
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.NO_SAVEPOINT_ROLLBACK,
                        Explanation.detail(e)), e);
            }
            throw e;
        } finally {
            if (auto) {
                connection.setAutoCommit(true);
            }
        }
    }

    private void releaseQuietly(Savepoint savepoint) {
        if (savepoint == null) {
            return;
        }
        try {
            connection.releaseSavepoint(savepoint);
        } catch (SQLException e) {
            // Alcuni driver non rilasciano i savepoint: resta fino alla fine della transazione.
            LOG.debug("Rilascio del savepoint: {}", e.getMessage());
        }
    }

    /** Le guardie delle scritture fatte dall'editor dati e dall'importazione. */
    private void guardWrite(StatementKind kind, ExecutionOptions options) throws DatabaseException {
        guard(kind == StatementKind.QUERY ? StatementKind.DML : kind, options);
    }

    /** Una routine può scrivere qualunque cosa: si tratta come una modifica. */
    void checkRoutine(ExecutionOptions options) throws DatabaseException {
        guard(StatementKind.DML, options);
    }

    private void guard(StatementKind kind, ExecutionOptions options) throws DatabaseException {
        // Con la simulazione accesa nessuna istruzione parte, nemmeno una lettura.
        SimulationBarrier.check(profile.id());
        if (kind.modifies()) {
            ReadOnlyModeException.check("sql", "l'istruzione");
        }
        if (profile.readOnly() && kind.modifies()) {
            throw new ExplainedDatabaseException(Explanation.of(EngineProblem.CONNECTION_READ_ONLY, profile.name()));
        }
        if (options.confirmed()) {
            return;
        }
        if (kind == StatementKind.DESTRUCTIVE) {
            // Il testo dell'istruzione non dice dove finisce: la conferma sì.
            String where = options.database() != null ? options.database() : databaseName();
            throw new ConfirmationRequiredException(where.isBlank()
                    ? Explanation.of(EngineProblem.CONFIRM_DESTRUCTIVE, profile.name(), profile.environment())
                    : Explanation.of(EngineProblem.CONFIRM_DESTRUCTIVE_IN, profile.name(), profile.environment(),
                            where), kind);
        }
        if (profile.environment().isProtected() && kind.modifies()) {
            throw new ConfirmationRequiredException(
                    Explanation.of(EngineProblem.CONFIRM_PROTECTED, profile.name(), profile.environment()), kind);
        }
    }

    private ExecutionResult run(String sql, StatementKind kind, ExecutionOptions options) throws SQLException {
        closeCursor();
        // Prima di ogni viaggio: un annullamento che arriva da qui in poi vale per questa istruzione.
        cancelRequested = false;
        return runNow(sql, kind, options);
    }

    /** {@link #run} con il cursore di prima già chiuso, senza dimenticare un annullamento già arrivato. */
    private ExecutionResult runNow(String sql, StatementKind kind, ExecutionOptions options) throws SQLException {
        return limited(kind, options, () -> runUnlimited(sql, kind, options));
    }

    /** Vero se l'errore viene dalla durata massima della connessione e non dal database. */
    public static boolean isTimeLimit(Throwable error) {
        return TimeLimit.isExpired(error);
    }

    /**
     * Esegue entro la durata massima. Vale fino alla prima pagina: la lettura del resto non conta. Un
     * COMMIT o un ROLLBACK non si fermano mai: a metà l'esito sarebbe incerto.
     */
    private <T> T limited(StatementKind kind, ExecutionOptions options, LimitedWork<T> work)
            throws SQLException {
        int seconds = options.timeLimitSeconds() == ExecutionOptions.CONNECTION_LIMIT
                ? profile.options().statementTimeoutSeconds() : options.timeLimitSeconds();
        if (seconds <= 0 || kind == StatementKind.TRANSACTION) {
            return work.call();
        }
        try (TimeLimit limit = new TimeLimit(seconds, this::stopRunning)) {
            try {
                return work.call();
            } catch (SQLException e) {
                throw limit.expired() && !(e instanceof CancelledBeforeRun) ? timeLimit(seconds, e) : e;
            }
        }
    }

    /** Ferma l'istruzione in corso come {@link #cancel()}, senza contarla fra gli annullamenti dell'utente. */
    private boolean stopRunning() {
        Statement statement = running.get();
        if (statement == null) {
            return false;
        }
        CompletableFuture<Void> previous = cancelling;
        cancelling = CompletableFuture.allOf(previous, CompletableFuture.runAsync(() -> {
            if (running.get() == statement) {
                cancelOnDriver(statement);
            }
        }));
        return true;
    }

    /** L'errore della durata massima, con lo stato in cui resta la transazione. */
    private SQLException timeLimit(int seconds, SQLException cause) {
        EngineProblem problem;
        try {
            if (connection.isClosed()) {
                problem = EngineProblem.TIME_LIMIT_LOST;
            } else if (connection.getAutoCommit() && !explicitTransaction) {
                problem = EngineProblem.TIME_LIMIT;
            } else {
                problem = plugin.transactionFailed(connection) ? EngineProblem.TIME_LIMIT_FAILED
                        : EngineProblem.TIME_LIMIT_OPEN;
            }
        } catch (SQLException e) {
            cause.addSuppressed(e);
            problem = EngineProblem.TIME_LIMIT_LOST;
        }
        return new ExplainedSQLException(Explanation.of(problem, seconds), cause);
    }

    private void runSetting(String sql) throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.execute(sql);
        }
    }

    /** Vero se la sessione ha il permesso di leggere i piani del database in cui eseguirà. */
    public CompletableFuture<Boolean> mayCapturePlans(String database) {
        return submit(() -> {
            align(database);
            var capture = plugin.planCapture().orElseThrow();
            try (Statement st = connection.createStatement();
                    ResultSet rs = st.executeQuery(capture.permissionQuery())) {
                return rs.next() && rs.getInt(1) == 1;
            }
        });
    }

    /** {@link #runNow} senza guardare la durata massima. */
    private ExecutionResult runUnlimited(String sql, StatementKind kind, ExecutionOptions options)
            throws SQLException {
        if (kind != StatementKind.QUERY) {
            // Una modifica, un DDL o la fine di una transazione: le stime tenute non valgono più.
            forgetEstimates();
        }
        long trace = options.trace();
        if (changesReadTimeouts(sql)) {
            checkedConnection = null;
        }
        PerfTrace.mark(trace, Phase.CURSOR_CLOSED);
        long start = System.nanoTime();
        deer.client.db.plan.PlanCapture capture = options.measuredPlan() && kind != StatementKind.TRANSACTION
                ? plugin.planCapture().orElse(null) : null;
        deer.client.db.plan.PlanCapture.Reading plans = null;
        if (capture != null) {
            runSetting(capture.enable());
            plans = capture.start(connection);
        }
        Statement statement = scriptBinds == null ? connection.createStatement()
                : connection.prepareCall(plugin.serverText(scriptBinds.sql()));
        running.set(statement);
        // Un COMMIT scritto dall'utente su una transazione fallita: il server l'annulla senza dare errore.
        boolean confirming = kind == StatementKind.TRANSACTION && confirmsTransaction(sql);
        boolean rolledBack = confirming && plugin.transactionFailed(connection);
        boolean keepOpen = false;
        // Vero quando la transazione di lettura la chiude qualcun altro: il cursore, o il lavoro in coda.
        boolean handedOver = false;
        // Vero quando l'output del server si legge solo dopo le righe.
        boolean outputAfterRows = false;
        // Vero da quando il server può avere modificato qualcosa: per un lotto già da prima della risposta,
        // perché l'errore può venire da un'istruzione dopo quelle riuscite.
        boolean mayHaveRun = false;
        // Vero quando lo stato della transazione tiene conto di questa istruzione.
        boolean settled = false;
        // Vero se si è già chiesto al server se la query ha scritto.
        boolean checked = false;
        ResultPages several = null;
        java.util.OptionalLong changesBefore = kind.modifies() ? changeCount() : java.util.OptionalLong.empty();
        try {
            if (cancelRequested) {
                throw new CancelledBeforeRun();
            }
            // Il primo viaggio porta la prima pagina e la riga che dice se ce ne sono altre.
            deer.client.db.FetchStrategy strategy = plugin.fetchStrategy();
            int fetchSize = strategy.initialFetchSize(options.pageSize());
            hintFetchSize(statement, fetchSize);
            enableServerOutput(options);
            boolean own = beginReadTransaction(sql, kind, options, statement);
            boolean hasRows;
            boolean call = kind == StatementKind.DML && callsWithSeveralResults(sql);
            try {
                PerfTrace.mark(trace, Phase.SENT);
                mayHaveRun = call || SqlScriptSplitter.batch(sql, plugin.flavor());
                hasRows = own ? executeInReadTransaction(statement, sql) : executeStatement(statement, sql, kind);
                mayHaveRun = true;
                if (call || capture != null || options.discardRows()
                        || SqlScriptSplitter.severalResults(sql, plugin.flavor())) {
                    several = readAll(statement, hasRows, sql, kind, options, start, call);
                }
                if (plans != null) {
                    several = withPlans(several, plans, sql, kind, start);
                }
                PerfTrace.mark(trace, Phase.EXECUTED);
            } catch (SQLException e) {
                if (own && mainOpener != null && plugin.refusedReadTransaction(e)) {
                    // Il pooler non ammette transazioni: si riapre e si legge come sempre, qui e dopo.
                    LOG.info("Connessione {}: transazione di lettura rifiutata, non si usa più: {}",
                            profile.name(), e.getMessage());
                    readTransactionRefused = true;
                    try {
                        reconnect();
                        failIfSchemaLost();
                    } catch (DatabaseException failed) {
                        // Un avviso sulle query d'avvio lo dà chi riceve l'errore, o l'istruzione dopo.
                        e.addSuppressed(failed);
                        throw e;
                    }
                    return run(sql, kind, options);
                }
                collectServerOutput(statement, options);
                if (confirming) {
                    settleRejectedCommit(e, false);
                }
                throw e;
            }
            // Di un lotto i risultati sono già stati letti tutti: non c'è più un cursore da chiedere.
            ResultSet rs = hasRows && several == null ? statement.getResultSet() : null;
            outputAfterRows = rs != null && options.serverOutput() != null && streamsValues(rs);
            if (!outputAfterRows) {
                collectServerOutput(statement, options);
            }
            SQLWarning firstWarning = statement.getWarnings();
            List<String> warnings = warnings(firstWarning);
            warnings.addAll(warnings(connection.getWarnings()));
            connection.clearWarnings();
            if (kind == StatementKind.DDL && firstWarning != null) {
                List<ServerMessage> details = additionalWarnings(sql, firstWarning);
                details.forEach(message -> warnings.add(message.text()));
                deliverServerOutput(details, options);
            }
            changesUndone |= kind == StatementKind.TRANSACTION && transactionPending
                    && (rolledBack || undoesChanges(sql));
            if (autoCommitState && startsTransaction(kind, sql)) {
                // Il BEGIN è riuscito. In alcuni driver il flag JDBC è ancora quello di prima.
                if (connection.getAutoCommit()) {
                    plugin.adoptTransaction(connection);
                }
                if (!connection.getAutoCommit()) {
                    kind = StatementKind.TRANSACTION;
                    explicitTransaction = true;
                    autoCommitState = false;
                }
            } else if (kind == StatementKind.TRANSACTION) {
                // Un COMMIT o un ROLLBACK scritto a mano: il driver non sa che la transazione è finita.
                plugin.reopenClosedTransaction(connection);
            }
            updateTransactionState(kind, sql);
            logStatement(kind, sql);
            settled = true;
            if (kind == StatementKind.OTHER) {
                UsedDatabase.follow(plugin, connection, sql).ifPresent(name -> database = name);
            }
            if (DataChange.changesSchema(sql, plugin.flavor())) {
                schemaChanged();
            }
            if (kind == StatementKind.TRANSACTION) {
                if (endsTransaction(sql)) {
                    transactionEnded();
                } else if (movedSchema != null && withoutComments(sql).startsWith("ROLLBACK")) {
                    // Un ritorno a un savepoint annulla anche un SET fatto dopo; la transazione resta aperta.
                    rememberSchema();
                }
            }
            failIfRolledBack(!rolledBack);
            if (several != null || !hasRows) {
                settleImplicitCommit(kind, sql);
            }
            if (several != null) {
                long cursor = 0;
                if (several.first() != null) {
                    CursorPage first = several.first();
                    cursor = keepCursor(statement, first.resultSet(), first.columns(), first.next(), null,
                            options, fetchSize);
                    keepOpen = true;
                }
                return inOne(several.results(), sql, kind, start, warnings, cursor);
            }
            if (hasRows) {
                if (kind == StatementKind.QUERY && !options.deferOrigin() && fetchSize > options.pageSize()) {
                    // La prima pagina è già tutta qui: il controllo non conta nel tempo della query.
                    long before = System.nanoTime();
                    noteQueryChange(sql);
                    checked = true;
                    start += System.nanoTime() - before;
                }
                ResultSetMetaData md = rs.getMetaData();
                List<ColumnInfo> quick = options.deferOrigin() ? quickColumns(sql, rs, md) : null;
                List<ColumnInfo> columns = quick != null ? quick : columns(md, plugin);
                PerfTrace.mark(trace, Phase.RESULT_METADATA);
                List<List<Object>> rows = new ArrayList<>();
                Ahead next = readPage(rs, columns, Ahead.NONE, null, options.pageSize(), rows, trace,
                        options.lazyLobs());
                boolean more = next.present();
                long cursor = 0;
                if (more) {
                    // Il cursore resta aperto: i messaggi aspettano sul server l'istruzione dopo.
                    outputAfterRows = false;
                    cursor = keepCursor(statement, rs, columns, next, kind == StatementKind.QUERY ? sql : null,
                            options, fetchSize);
                    keepOpen = true;
                    if (readTransaction != 0) {
                        loaded = new CompletableFuture<>();
                        streamedCursor = cursor;
                        loadRestWhenIdle(cursor);
                        handedOver = true;
                    }
                } else if (readTransaction != 0) {
                    // Sta in una pagina: la prossima volta si legge come sempre, senza controllo né conferma.
                    plainReads.add(sql);
                    // La conferma parte subito dopo la consegna: la prima pagina non aspetta il viaggio.
                    // In coda può esserci già un'altra lettura: il numero dice quale transazione confermare.
                    long transaction = readTransaction;
                    executor.execute(() -> endReadTransaction(transaction, true));
                    handedOver = true;
                }
                Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
                CompletableFuture<List<ColumnInfo>> full = CompletableFuture.completedFuture(columns);
                if (quick != null) {
                    // Senza altre righe l'istruzione si chiuderebbe qui, e con lei i metadati di alcuni
                    // driver: la chiude chi legge le colonne complete, subito dopo.
                    full = fullColumnsLater(sql, md, quick, more ? null : statement);
                    keepOpen = true;
                }
                return new ExecutionResult.Rows(sql, kind, elapsed, warnings, columns, rows, more, full, cursor);
            }
            return new ExecutionResult.Update(sql, kind, Duration.ofNanos(System.nanoTime() - start), warnings,
                    plugin.statementUpdateCount(statement, sql));
        } finally {
            running.set(null);
            // Fallita, ma con righe scritte prima dell'errore: restano, come con INSERT OR FAIL.
            boolean partial = !settled && changesBefore.isPresent()
                    && changeCount().orElse(0) > changesBefore.getAsLong();
            partialChanges = partial;
            if ((mayHaveRun || partial) && !settled) {
                noteUnreadRun(kind, sql);
            }
            if (outputAfterRows) {
                collectServerOutput(statement, options);
            }
            if (!keepOpen) {
                closeResult(statement, several != null && several.first() != null ? several.first().resultSet() : null);
            }
            if (capture != null) {
                try {
                    runSetting(capture.disable());
                } catch (SQLException e) {
                    LOG.warn("Connessione {}: il piano misurato non si è spento: {}", profile.name(), e.getMessage());
                }
            }
            if (mayHaveRun && !checked && kind == StatementKind.QUERY) {
                if (settled && options.deferOrigin()) {
                    checkLater(sql);
                } else {
                    noteQueryChange(sql);
                }
            }
            if (!handedOver) {
                endReadTransaction(false);
            }
        }
    }

    /**
     * Rimanda {@link #noteQueryChange} a dopo la consegna della pagina, che così non aspetta i suoi viaggi
     *. Lo fa il primo lavoro della sessione che dipende dalla transazione, o l'attesa qui avviata.
     */
    private void checkLater(String sql) {
        if (sql == null || autoCommitState || transactionPending) {
            return;
        }
        if (uncheckedQuery == null) {
            uncheckedQuery = sql;
        }
        checkWhenIdle();
    }

    /** Se entro {@link #checkIdle} non si chiede altro, si controlla: chi scorre veloce non aspetta. */
    private void checkWhenIdle() {
        long ticket = ++checkTicket;
        CompletableFuture.delayedExecutor(checkIdle.toNanos(), TimeUnit.NANOSECONDS, Runnable::run).execute(() -> {
            if (!closed && ticket == checkTicket && uncheckedQuery != null) {
                pendingKnown().exceptionally(e -> null);
            }
        });
    }

    /** Il controllo rimandato da {@link #checkLater}, se c'è. Solo sul thread della sessione. */
    private void checkQueryChange() {
        String sql = uncheckedQuery;
        // Dopo una chiusura forzata non c'è più a chi chiedere: resta il dubbio, e lo dice chi riapre.
        if (sql == null || closed || forced) {
            return;
        }
        try {
            noteQueryChange(sql);
        } finally {
            // Dopo la risposta: chi chiede intanto l'aspetta.
            uncheckedQuery = null;
        }
    }

    private long keepCursor(Statement statement, ResultSet rs, List<ColumnInfo> columns, Ahead next, String query,
            ExecutionOptions options, int fetchSize) {
        openStatement = statement;
        openCursor = rs;
        openQuery = query;
        openColumns = columns;
        pendingRow = next;
        openLazyLobs = options.lazyLobs();
        openCheckLater = options.deferOrigin();
        openCursorId = ++cursorSequence;
        openFetchSize = fetchSize;
        openPageSize = options.pageSize();
        openMaxFetchSize = plugin.fetchStrategy().maxFetchSize(options.pageSize(), options.fetchSize(), columns.size());
        return openCursorId;
    }

    /** Una query può scrivere tramite una funzione, anche se il suo SQL restituisce righe. */
    private void noteQueryChange(String sql) {
        if (sql == null || autoCommitState || transactionPending) {
            return;
        }
        try {
            if (!plugin.queryMayHaveWritten(connection)) {
                return;
            }
        } catch (SQLException e) {
            // Nel dubbio si chiede prima di confermare o chiudere la sessione.
            LOG.debug("Modifiche della query non accertate: {}", e.getSQLState());
        }
        transactionPending = true;
        transactionLog.add(sql.strip());
    }

    /**
     * Vero se l'ultima istruzione è fallita ma le righe che aveva scritto prima dell'errore sono rimaste, nella
     * transazione aperta o, in auto-commit, già salvate ({@link DatabasePlugin#changeCount}).
     */
    public boolean leftPartialChanges() {
        return partialChanges;
    }

    /** Le righe scritte finora dalla connessione, se il motore le conta. Non lancia. */
    private java.util.OptionalLong changeCount() {
        try {
            return plugin.changeCount(connection);
        } catch (SQLException | RuntimeException e) {
            LOG.debug("Righe scritte dalla connessione non note: {}", e.getMessage());
            return java.util.OptionalLong.empty();
        }
    }

    /**
     * L'istruzione è andata al server ma un errore ha fermato la lettura della risposta: in commit manuale le
     * sue modifiche possono essere nella transazione, e resta in sospeso finché il server non dice il
     * contrario. Non lancia: l'errore da consegnare è quello di prima.
     */
    private void noteUnreadRun(StatementKind kind, String sql) {
        if (!kind.modifies()) {
            return;
        }
        boolean pending;
        try {
            pending = !connection.getAutoCommit() && plugin.uncommittedChanges(connection).orElse(true);
        } catch (SQLException | RuntimeException e) {
            LOG.debug("Modifiche in sospeso non note: {}", e.getMessage());
            pending = !autoCommitState;
        }
        if (pending) {
            transactionPending = true;
            transactionLog.add(sql.strip());
        }
        if (DataChange.changesSchema(sql, plugin.flavor())) {
            // Dopo lo stato: un DDL in sospeso avvisa di nuovo quando la transazione finisce.
            schemaChanged();
        }
    }

    /** In questo dialetto anche un'unica CALL può restituire più griglie. */
    private boolean callsWithSeveralResults(String sql) {
        if (plugin.flavor() != SqlFlavor.MYSQL) {
            return false;
        }
        SqlLexer.Cursor token = new SqlLexer(SqlFlavor.MYSQL).cursor(sql, 0);
        while (token.next()) {
            if (token.type() != TokenType.COMMENT && token.type() != TokenType.WHITESPACE) {
                return token.end() - token.start() == 4 && sql.regionMatches(true, token.start(), "CALL", 0, 4);
            }
        }
        return false;
    }

    private record CursorPage(ResultSet resultSet, List<ColumnInfo> columns, Ahead next) {}

    private record ResultPages(List<ExecutionResult> results, CursorPage first) {}

    /** Tutti i risultati del lotto o della chiamata, fino agli eventuali errori dopo il primo risultato. */
    private ResultPages readAll(Statement statement, boolean first, String sql, StatementKind kind,
            ExecutionOptions options, long start, boolean keepFirst) throws SQLException {
        List<ExecutionResult> results = new ArrayList<>();
        CursorPage cursor = null;
        boolean isRows = first;
        try {
            while (true) {
                if (cancelRequested) {
                    throw new CancelledBeforeRun();
                }
                boolean retain = false;
                if (isRows && options.discardRows()) {
                    long count = 0;
                    try (ResultSet rs = statement.getResultSet()) {
                        while (rs.next()) {
                            if (cancelRequested) {
                                throw new CancelledBeforeRun();
                            }
                            count++;
                        }
                    }
                    results.add(new ExecutionResult.Update(sql, kind, Duration.ofNanos(System.nanoTime() - start),
                            List.of(), count));
                } else if (isRows) {
                    ResultSet rs = statement.getResultSet();
                    List<ColumnInfo> columns = columns(rs.getMetaData(), plugin);
                    List<List<Object>> rows = new ArrayList<>();
                    Ahead next = readPage(rs, columns, Ahead.NONE, null, options.pageSize(), rows, options.trace(),
                            keepFirst && options.lazyLobs());
                    if (keepFirst && next.present()) {
                        cursor = new CursorPage(rs, columns, next);
                        retain = true;
                    }
                    keepFirst = false;
                    results.add(new ExecutionResult.Rows(sql, kind, Duration.ofNanos(System.nanoTime() - start),
                            List.of(), columns, rows, next.present()));
                } else {
                    long count = statement.getLargeUpdateCount();
                    if (count < 0) {
                        return new ResultPages(results, cursor);
                    }
                    results.add(new ExecutionResult.Update(sql, kind, Duration.ofNanos(System.nanoTime() - start),
                            List.of(), count));
                }
                isRows = retain ? statement.getMoreResults(Statement.KEEP_CURRENT_RESULT) : statement.getMoreResults();
            }
        } catch (SQLException | RuntimeException e) {
            if (cursor != null) {
                try {
                    cursor.resultSet().close();
                } catch (SQLException failed) {
                    e.addSuppressed(failed);
                }
            }
            throw e;
        }
    }

    /** Aggiunge ai risultati i piani letti a parte; se non si leggono, l'istruzione resta riuscita. */
    private static ResultPages withPlans(ResultPages pages, deer.client.db.plan.PlanCapture.Reading plans,
            String sql, StatementKind kind, long start) {
        List<ExecutionResult> results = new ArrayList<>(pages.results());
        try {
            for (var plan : plans.read()) {
                List<ColumnInfo> columns = plan.labels().stream()
                        .map(l -> new ColumnInfo(l, "VARCHAR", java.sql.Types.VARCHAR, "", 0, 0)).toList();
                results.add(new ExecutionResult.Rows(sql, kind, Duration.ofNanos(System.nanoTime() - start),
                        List.of(), columns, plan.rows(), false));
            }
        } catch (SQLException e) {
            LOG.warn("Piano misurato non letto: {}", e.getMessage());
        }
        return new ResultPages(results, pages.first());
    }

    /** Un risultato solo, il primo con righe se c'è, seguito dagli altri. */
    private static ExecutionResult inOne(List<ExecutionResult> results, String sql, StatementKind kind, long start,
            List<String> warnings, long cursor) {
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
        if (results.isEmpty()) {
            return new ExecutionResult.Update(sql, kind, elapsed, warnings, -1);
        }
        ExecutionResult main = results.stream().filter(ExecutionResult.Rows.class::isInstance).findFirst()
                .orElse(results.getFirst());
        List<ExecutionResult> others = results.stream().filter(r -> r != main).toList();
        return switch (main) {
            case ExecutionResult.Rows r -> new ExecutionResult.Rows(sql, kind, elapsed, warnings, r.columns(),
                    r.rows(), r.hasMore(), r.fullColumns(), cursor).withFollowing(others);
            case ExecutionResult.Update u -> new ExecutionResult.Update(sql, kind, elapsed, warnings, u.count(),
                    others);
        };
    }

    // ------------------------------------------------------------ transazione di lettura

    /**
     * Apre la transazione di lettura, se questa istruzione la può avere:
     * auto-commit acceso, motore che legge a blocchi solo senza auto-commit,
     * lettura semplice che può passare la pagina, nessuna transazione aperta
     * sul server, dietro il nome una tabella vera e un piano che a blocchi non
     * perde niente. Se una di queste domande non ha risposta l'istruzione si
     * esegue come sempre.
     */
    private boolean beginReadTransaction(String sql, StatementKind kind, ExecutionOptions options,
            Statement statement)
            throws SQLException {
        if (kind != StatementKind.QUERY || readTransactionRefused || held != null
                || plugin.fetchStrategy().serverCursors() != FetchStrategy.ServerCursors.WITHOUT_AUTOCOMMIT
                || !connection.getAutoCommit() || writingReads.contains(sql) || plainReads.contains(sql)) {
            return false;
        }
        PlainRead.Target target = PlainRead.target(sql, options.pageSize()).orElse(null);
        if (target == null || !mayReadInOwnTransaction(sql, target, options.pageSize(), statement)) {
            return false;
        }
        boolean setReadOnly = !connection.isReadOnly();
        connection.setAutoCommit(false);
        readTransaction = ++readTransactionSequence;
        readTransactionStart = System.nanoTime();
        readTransactionSetReadOnly = false;
        if (setReadOnly) {
            // Di sola lettura: se dietro il nome c'è qualcosa che scrive, il server lo rifiuta.
            try {
                connection.setReadOnly(true);
                readTransactionSetReadOnly = true;
            } catch (SQLException e) {
                LOG.debug("Transazione di sola lettura non disponibile: {}", e.getMessage());
                endReadTransaction(true);
                return false;
            }
        }
        return true;
    }

    /**
     * Le domande al driver e al server prima di toccare l'auto-commit.
     *
     * @param statement l'istruzione che si eseguirà, da rimettere come quella in corso
     * @throws SQLException se l'utente ha annullato mentre si chiedeva al server
     */
    private boolean mayReadInOwnTransaction(String sql, PlainRead.Target target, int pageSize, Statement statement)
            throws SQLException {
        boolean blocks = askReadTransaction(sql, target, pageSize, statement);
        // Un annullamento arrivato durante il controllo ferma l'istruzione: senza, partirebbe lo stesso.
        if (cancelRequested) {
            throw new CancelledBeforeRun();
        }
        return blocks;
    }

    private boolean askReadTransaction(String sql, PlainRead.Target target, int pageSize, Statement statement) {
        boolean blocks = false;
        try {
            // Per prima e senza viaggi: dentro un BEGIN scritto a mano non si chiede altro al server.
            if (!plugin.outsideTransaction(connection)) {
                return false;
            }
            if (checkedConnection != connection) {
                readTransactionAllowed = plugin.readsInOwnTransaction(connection);
                checkedConnection = connection;
            }
            if (!readTransactionAllowed) {
                return false;
            }
            blocks = plugin.readsInBlocks(connection, sql, target.table(), target.columns(), pageSize, running::set);
            if (!blocks) {
                plainReads.add(sql);
            }
        } catch (SQLException | RuntimeException e) {
            // È un controllo per andare più veloci: non deve far fallire l'istruzione.
            LOG.debug("Transazione di lettura non usata: {}", e.getMessage());
        } finally {
            running.set(statement);
        }
        return blocks;
    }

    /** Un'istruzione che cambia i tempi limite delle transazioni: il permesso si richiede al server. */
    private static boolean changesReadTimeouts(String sql) {
        String lower = sql.toLowerCase(Locale.ROOT);
        return lower.contains("idle_in_transaction") || lower.contains("transaction_timeout");
    }

    /** La connessione caduta mentre si cercava la tabella d'origine: l'istruzione non è mai partita. */
    private static final class LostBeforeSending extends SQLException {
        private static final long serialVersionUID = 1L;

        LostBeforeSending(SQLException cause) {
            super(cause.getMessage(), cause.getSQLState(), cause.getErrorCode(), cause);
        }
    }

    /** L'annullamento arrivato prima che l'istruzione partisse; diventa un errore tradotto in coda. */
    private static final class CancelledBeforeRun extends SQLException {
        private static final long serialVersionUID = 1L;

        CancelledBeforeRun() {
            super(EngineProblem.STATEMENT_CANCELLED.italian(), "57014");
        }
    }

    /**
     * Esegue nella transazione di lettura. Se il server rifiuta perché
     * l'istruzione scrive, l'annullamento non lascia niente di fatto e la si
     * esegue come sempre; ogni altro errore arriva a chi l'ha chiesta.
     */
    private boolean executeInReadTransaction(Statement statement, String sql) throws SQLException {
        try {
            return statement.execute(plugin.serverText(sql));
        } catch (SQLException e) {
            if (plugin.refusedReadTransaction(e)) {
                // La connessione è persa con la transazione: decide run().
                throw e;
            }
            endReadTransaction(false);
            if (READ_ONLY_TRANSACTION.equals(e.getSQLState())) {
                writingReads.add(sql);
                return executeStatement(statement, sql, StatementKind.QUERY);
            }
            throw e;
        }
    }

    private boolean smartQuery(StatementKind kind) {
        return smart && kind == StatementKind.QUERY && plugin.checksQueryChanges();
    }

    private boolean executeStatement(Statement statement, String sql, StatementKind kind) throws SQLException {
        if (scriptBinds != null && statement instanceof java.sql.CallableStatement call) {
            scriptBinds.set(call);
            boolean rows = call.execute();
            scriptBinds.read(call);
            return rows;
        }
        if (!smartQuery(kind) || !connection.getAutoCommit()) {
            return statement.execute(plugin.serverText(sql));
        }
        // Il server deve eseguire tutta la query prima del controllo, anche se la griglia mostra una pagina.
        statement.setFetchSize(0);
        connection.setAutoCommit(false);
        autoCommitState = false;
        boolean settled = false;
        try {
            boolean rows = statement.execute(plugin.serverText(sql));
            settleSmartQuery(sql);
            settled = true;
            return rows;
        } finally {
            smartUndo(!settled);
        }
    }

    /** Se il server non esclude una scrittura, lascia all'utente la scelta fra commit e rollback. */
    private void settleSmartQuery(String sql) throws SQLException {
        boolean changed = true;
        try {
            changed = plugin.uncommittedChanges(connection).orElse(true);
        } catch (SQLException | RuntimeException e) {
            LOG.debug("Modifiche della query non note: {}", e.getMessage());
        }
        if (changed) {
            autoCommitState = false;
            transactionPending = true;
            transactionLog.add(sql.strip());
            forgetEstimates();
        } else {
            connection.setAutoCommit(true);
            autoCommitState = true;
        }
    }

    /** Se entro {@link #readIdle} non si chiede un'altra pagina, il resto va nel client e la transazione si chiude. */
    private void loadRestWhenIdle(long cursor) {
        long ticket = ++idleTicket;
        long transaction = readTransaction;
        CompletableFuture.delayedExecutor(readIdle.toNanos(), TimeUnit.NANOSECONDS, Runnable::run).execute(() -> {
            if (closed || ticket != idleTicket) {
                return;
            }
            submitKeepingRead(0, () -> {
                // Una pagina chiesta mentre il timer scattava è già passata: si continua a blocchi.
                if (ticket == idleTicket) {
                    loadRestOf(transaction, cursor);
                }
                return (Void) null;
            }).exceptionally(e -> null);
        });
    }

    /** Mette in coda la lettura del resto, che vale solo per quella transazione e quel cursore. */
    private void loadRestSoon(long transaction, long cursor) {
        submitKeepingRead(0, () -> {
            loadRestOf(transaction, cursor);
            return (Void) null;
        }).exceptionally(e -> null);
    }

    /** Legge il resto di quel cursore, o lo chiude se nessuno lo mostra più. Solo sul thread della sessione. */
    private void loadRestOf(long transaction, long cursor) {
        if (transaction == readTransaction && cursor == openCursorId) {
            if (cursor == releasedCursor) {
                closeCursor();
            } else {
                loadRest();
            }
        }
    }

    /**
     * Porta nel client il resto del risultato letto a blocchi e chiude la
     * transazione di lettura; le pagine successive restano da leggere, come
     * in auto-commit. Con 0 righe per viaggio il driver chiede al server tutto
     * ciò che manca appena finisce le righe che ha: si leggono quelle (al più
     * un viaggio) più una. Un errore resta in coda, ed esce con la pagina che
     * ci arriva. Senza transazione non fa niente.
     */
    private void loadRest() {
        if (readTransaction == 0) {
            return;
        }
        if (deer.client.core.SimulationMode.isOn(profile.id())) {
            // La transazione automatica di lettura può finire senza consumare il cursore.
            closeCursor(false);
            return;
        }
        if (openCursor == null) {
            // Il risultato è finito e la conferma è ancora in coda: la si fa adesso.
            endReadTransaction(true);
            return;
        }
        boolean whole = false;
        long cursor = openCursorId;
        boolean unwanted;
        synchronized (loadLock) {
            unwanted = discarding.get() > 0 || cursor != 0 && cursor == releasedCursor;
            if (!unwanted) {
                readInterrupted = false;
                restLoad = new Loading(cursor, openStatement, connection);
            }
        }
        if (unwanted) {
            closeCursor();
            return;
        }
        running.set(openStatement);
        try {
            openCursor.setFetchSize(0);
            for (int i = 0; i <= openFetchSize && openCursor.next(); i++) {
                try {
                    buffered.add(new Ahead(readRow(openCursor, openColumns, openLazyLobs), null));
                } catch (SQLException e) {
                    buffered.add(new Ahead(null, e));
                }
            }
            whole = true;
        } catch (SQLException e) {
            buffered.add(new Ahead(null, e));
        } catch (RuntimeException e) {
            buffered.add(new Ahead(null, new SQLException(e.getMessage(), e)));
        } finally {
            running.set(null);
            synchronized (loadLock) {
                restLoad = null;
                loadLock.notifyAll();
            }
        }
        if (readInterrupted) {
            readInterrupted = false;
            // Una richiesta ancora in viaggio non deve fermare l'istruzione dopo.
            awaitCancel();
            if (!whole) {
                endReadTransaction(false);
                closeCursor();
                return;
            }
        }
        idleTicket++;
        CompletableFuture<Void> done = loaded;
        if (whole) {
            loadedCursor = cursor;
        } else {
            brokenCursor = cursor;
        }
        endReadTransaction(whole);
        // Dopo: chi aspetta il resto trova la transazione già chiusa.
        streamedCursor = 0;
        if (whole) {
            done.complete(null);
        }
    }

    /** Come {@link #endReadTransaction(boolean)}, solo se la transazione aperta è ancora quella. */
    private void endReadTransaction(long transaction, boolean commit) {
        if (transaction == readTransaction) {
            endReadTransaction(commit);
        }
    }

    /**
     * Chiude la transazione di lettura e riaccende l'auto-commit. Se la
     * connessione è caduta resta chiusa, e la riapre solo chi la riaprirebbe
     * comunque: la riconnessione automatica. Se è viva ma l'auto-commit non si
     * riaccende la si butta, perché le modifiche eseguite dopo resterebbero
     * senza conferma, e la prima istruzione dopo dice che lo stato della
     * sessione è perso invece di eseguirsi. Senza transazione non fa niente.
     */
    private void endReadTransaction(boolean commit) {
        if (readTransaction == 0) {
            return;
        }
        readTransaction = 0;
        try {
            if (commit) {
                connection.commit();
            } else {
                connection.rollback();
            }
        } catch (SQLException | RuntimeException e) {
            LOG.debug("Fine della transazione di lettura: {}", e.getMessage());
            try {
                connection.rollback();
            } catch (SQLException | RuntimeException again) {
                LOG.debug("Annullamento della transazione di lettura: {}", again.getMessage());
            }
        }
        try {
            if (readTransactionSetReadOnly) {
                connection.setReadOnly(false);
            }
            connection.setAutoCommit(true);
        } catch (SQLException | RuntimeException e) {
            LOG.warn("Connessione {}: auto-commit non riacceso, la connessione si chiude: {}", profile.name(),
                    e.getMessage());
            if (ConnectionHealth.isLost(e, connection)) {
                suspect = true;
            } else {
                reopenPending = mainOpener != null;
                sessionStateLost = mainOpener != null;
            }
            ConnectionHealth.closeQuietly(connection);
        }
    }

    /**
     * Interrompe la lettura del resto, se è in corso per questo cursore (0:
     * per qualunque). Si chiama da qualunque thread e non aspetta il driver.
     * La richiesta si ripete finché la lettura non finisce: una arrivata al
     * server prima che il driver abbia chiesto le righe non fa niente.
     */
    private void interruptLoad(long cursor) {
        synchronized (loadLock) {
            Loading current = restLoad;
            if (current == null || readInterrupted || cursor != 0 && cursor != current.cursor()) {
                return;
            }
            readInterrupted = true;
            cancelling = CompletableFuture.allOf(cancelling,
                    CompletableFuture.runAsync(() -> repeatInterrupt(current)));
        }
    }

    /** Chiede di interrompere finché la lettura non finisce, e torna appena è finita. */
    private void repeatInterrupt(Loading current) {
        try {
            while (restLoad == current) {
                // Fuori dal lock: per annullare il driver apre una connessione.
                plugin.interruptRead(current.connection(), current.statement());
                synchronized (loadLock) {
                    if (restLoad == current) {
                        loadLock.wait(INTERRUPT_EVERY_MILLIS);
                    }
                }
            }
        } catch (SQLException | RuntimeException e) {
            LOG.warn("Lettura del resto non interrotta: {}", e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** La connessione è persa o sostituita: di quella transazione non resta niente da chiudere. */
    private void forgetReadTransaction() {
        readTransaction = 0;
        buffered.clear();
        streamedCursor = 0;
        idleTicket++;
    }

    /** La connessione su cui l'output del server è già stato acceso, per accenderlo una volta sola. */
    private Connection serverOutputOn;

    /** Accende l'output del server sulla connessione, la prima volta che un'istruzione lo chiede. */
    private void enableServerOutput(ExecutionOptions options) {
        if (options.serverOutput() == null || serverOutputOn == connection) {
            return;
        }
        try {
            plugin.enableServerOutput(connection);
            serverOutputOn = connection;
        } catch (SQLException e) {
            LOG.debug("Output del server non acceso: {}", e.getMessage());
        }
    }

    /** Vero se un'altra istruzione sulla connessione toglierebbe al driver i valori ancora da leggere. */
    private boolean streamsValues(ResultSet rs) throws SQLException {
        ResultSetMetaData md = rs.getMetaData();
        for (int i = 1; i <= md.getColumnCount(); i++) {
            if (plugin.streamsColumn(md.getColumnType(i))) {
                return true;
            }
        }
        return false;
    }

    /** Passa l'output del server a chi lo chiede; un errore nella lettura non tocca l'istruzione. */
    private void collectServerOutput(Statement statement, ExecutionOptions options) {
        if (options.serverOutput() == null) {
            return;
        }
        try {
            deliverServerOutput(plugin.serverOutput(connection, statement), options);
        } catch (SQLException | RuntimeException e) {
            LOG.debug("Output del server non letto: {}", e.getMessage());
        }
    }

    private List<ServerMessage> additionalWarnings(String sql, SQLWarning first) {
        try {
            return plugin.additionalWarnings(connection, sql, first);
        } catch (SQLException | RuntimeException e) {
            LOG.debug("Dettagli degli avvisi non letti: {}",
                    e instanceof SQLException sqlError ? sqlError.getSQLState() : e.getClass().getSimpleName());
            return List.of();
        }
    }

    private static void deliverServerOutput(List<ServerMessage> messages, ExecutionOptions options) {
        if (options.serverOutput() != null && !messages.isEmpty()) {
            try {
                options.serverOutput().accept(List.copyOf(messages));
            } catch (RuntimeException e) {
                LOG.warn("Output del server non consegnato: {}", e.getMessage());
            }
        }
    }

    // ------------------------------------------------------------ rete di sicurezza

    /** Una modifica tenuta in sospeso da {@link #executeHeld}: com'era la sessione prima. */
    private record Held(boolean wasAutoCommit, Savepoint savepoint) {}

    private Held held;

    /**
     * Esegue un'istruzione che modifica dati dentro una transazione esplicita,
     * anche con l'auto-commit acceso, e la lascia in sospeso: chi chiama
     * mostra le righe toccate e poi chiude con {@link #endHeld(boolean)}.
     * L'auto-commit non la scavalca: si spegne per l'istruzione e si
     * riaccende alla fine. In una transazione manuale si prende un savepoint,
     * così il rollback annulla solo questa istruzione. Le conferme sono quelle
     * di {@link #execute}. Se l'istruzione fallisce, la sessione torna
     * com'era e non resta nulla in sospeso.
     */
    public CompletableFuture<ExecutionResult> executeHeld(String sql, ExecutionOptions options) {
        StatementKind kind = SqlClassifier.classify(sql, plugin.flavor());
        try {
            ReadOnlyModeException.check(sql, plugin.flavor());
            guard(kind, options);
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
        return submitDiscarding(options.trace(), () -> {
            failIfSessionStateLost();
            ensureConnected();
            failIfSchemaLost();
            PerfTrace.mark(options.trace(), Phase.CONNECTED);
            if (held != null) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.CHANGE_PENDING));
            }
            closeCursor();
            boolean auto = connection.getAutoCommit();
            Savepoint savepoint = null;
            if (auto) {
                connection.setAutoCommit(false);
                autoCommitState = false;
            } else {
                try {
                    savepoint = connection.setSavepoint();
                } catch (SQLException e) {
                    if (plugin.refusedInFailedTransaction(e)) {
                        throw e;
                    }
                    LOG.debug("Savepoint non disponibile: {}", e.getMessage());
                }
            }
            boolean pendingBefore = transactionPending;
            int logged = transactionLog.total();
            try {
                ExecutionResult result = run(sql, kind, options);
                held = new Held(auto, savepoint);
                transactionPending = true;
                return result;
            } catch (SQLException | RuntimeException e) {
                if (!realignTransaction()) {
                    // Si annulla qui: in sospeso resta solo ciò che c'era prima.
                    transactionPending = pendingBefore;
                    undoHeld(auto, savepoint, logged);
                } else if (auto) {
                    connection.setAutoCommit(true);
                    autoCommitState = true;
                }
                throw e;
            }
        });
    }

    /** Vero se una modifica di {@link #executeHeld} aspetta commit o rollback. */
    public boolean hasHeldChange() {
        return held != null;
    }

    /**
     * Chiude la modifica tenuta da {@link #executeHeld}: con {@code commit}
     * conferma la transazione (in modalità manuale anche le modifiche di
     * prima), altrimenti annulla la sola istruzione (o tutta la transazione,
     * se il driver non ha savepoint). Poi l'auto-commit torna com'era.
     */
    public CompletableFuture<Void> endHeld(boolean commit) {
        return submit(() -> {
            Held h = held;
            held = null;
            if (h == null) {
                return null;
            }
            closeCursor();
            boolean confirmed = true;
            if (commit) {
                confirmed = commitNow(h.wasAutoCommit());
                transactionPending = false;
                transactionLog.clear();
                if (h.wasAutoCommit()) {
                    connection.setAutoCommit(true);
                    autoCommitState = true;
                    realignSchema();
                } else if (smart || explicitTransaction) {
                    transactionEnded();
                } else {
                    realignSchema();
                }
            } else {
                undoHeld(h.wasAutoCommit(), h.savepoint(), transactionLog.total() - 1);
            }
            schemaSettled();
            failIfRolledBack(confirmed);
            return null;
        });
    }

    /** @param logged quante istruzioni del registro restano dopo un ritorno al savepoint */
    private void undoHeld(boolean wasAuto, Savepoint savepoint, int logged) throws SQLException {
        changesUndone |= transactionPending;
        if (wasAuto) {
            try {
                connection.rollback();
            } finally {
                connection.setAutoCommit(true);
                autoCommitState = true;
                transactionPending = false;
                transactionLog.clear();
            }
        } else if (savepoint != null) {
            connection.rollback(savepoint);
            releaseQuietly(savepoint);
            transactionLog.keepFirst(logged);
        } else {
            connection.rollback();
            transactionEnded();
        }
    }

    // ------------------------------------------------------------ lavoro sulla connessione

    /** Un lavoro sulla connessione principale, per le classi del motore. */
    @FunctionalInterface
    interface ConnectionWork<T> {
        T run(Connection connection) throws SQLException, DatabaseException;
    }

    /**
     * Esegue {@code work} sul thread della sessione con la connessione
     * principale, dopo la riconnessione automatica se serve. Chi lo usa
     * rimette la connessione com'era (auto-commit, transazione).
     */
    <T> CompletableFuture<T> onConnection(ConnectionWork<T> work) {
        return submitDiscarding(0, () -> {
            ensureConnected();
            failIfSchemaLost();
            cancelRequested = false;
            closeCursor();
            return work.run(connection);
        });
    }

    /** Lo statement in corso, che {@link #cancel()} può fermare; {@code null} quando finisce. */
    void running(Statement statement) {
        running.set(statement);
    }

    /** Vero se è stato chiesto di fermare il lavoro in corso. */
    boolean cancelRequested() {
        return cancelRequested;
    }

    /**
     * Un BEGIN con opzioni (per esempio BEGIN IMMEDIATE TRANSACTION) viene classificato
     * per prudenza come un blocco. Solo a esecuzione riuscita e se il driver prende in
     * carico la transazione lo si considera un'apertura anche nel registro.
     */
    private boolean startsTransaction(StatementKind kind, String sql) {
        if (kind != StatementKind.TRANSACTION) {
            return kind == StatementKind.OTHER && DataChange.firstWord(sql).equals("BEGIN");
        }
        String s = withoutComments(sql);
        return s.equals("BEGIN") || s.startsWith("BEGIN ") || s.startsWith("START TRANSACTION");
    }

    /** Vero per COMMIT, ROLLBACK (senza TO SAVEPOINT) ed END scritti dall'utente. */
    boolean endsTransaction(String sql) {
        String s = withoutComments(sql);
        if (s.startsWith("ROLLBACK")) {
            return !s.contains(" TO ");
        }
        return confirms(s);
    }

    /** Vero per COMMIT ed END scritti dall'utente, anche dopo un commento. */
    private boolean confirmsTransaction(String sql) {
        return confirms(withoutComments(sql));
    }

    private static boolean confirms(String s) {
        return s.startsWith("COMMIT") || s.equals("END") || s.startsWith("END ");
    }

    /** Le parole dell'istruzione in maiuscolo, separate da uno spazio. */
    private String withoutComments(String sql) {
        SqlFlavor flavor = plugin.flavor().hashComments() ? plugin.flavor() : SqlFlavor.POSTGRESQL;
        return new SqlLexer(flavor).tokenize(sql).stream().filter(Token::significant).map(Token::text)
                .collect(java.util.stream.Collectors.joining(" ")).toUpperCase(Locale.ROOT);
    }

    /** Vero per ROLLBACK, anche fino a un savepoint. */
    private static boolean undoesChanges(String sql) {
        return sql.strip().toUpperCase(Locale.ROOT).startsWith("ROLLBACK");
    }

    /**
     * Se dopo l'istruzione ci sono modifiche in sospeso. Un ROLLBACK TO scritto dall'utente
     * lascia quelle che c'erano al savepoint, senza chiudere la transazione.
     */
    private void updateTransactionState(StatementKind kind, String sql) throws SQLException {
        if (connection.getAutoCommit()) {
            transactionPending = false;
        } else if (kind == StatementKind.TRANSACTION) {
            transactionPending = !endsTransaction(sql)
                    && transactionLog.afterControl(sql, plugin.flavor(), plugin.identifierCase(), transactionPending);
        } else if (kind.modifies()) {
            transactionPending = true;
        }
    }

    /**
     * La riga letta in anticipo dopo una pagina piena: c'è se il risultato
     * continua. Se la sua conversione è fallita resta l'errore, che esce con
     * la pagina in cui la riga sarebbe comparsa, non con quella prima.
     */
    private record Ahead(List<Object> row, SQLException error) {
        static final Ahead NONE = new Ahead(null, null);

        boolean present() {
            return row != null || error != null;
        }
    }

    /** Tiene intere le colonne della chiave nell'ultima riga della pagina. */
    private record KeysetBoundary(BitSet keys, List<Object> row) {}

    /**
     * Legge una pagina di al più {@code pageSize} righe, cominciando dalla riga
     * già letta in anticipo, se c'è. Poi guarda se c'è una riga dopo: così una
     * pagina piena non dice «altre righe» quando il risultato è finito. Con
     * {@code trace} diverso da 0 scrive nel registro la prima riga, la pagina
     * letta e il tempo speso nella conversione dei tipi.
     *
     * @return la riga successiva, letta in anticipo, o {@link Ahead#NONE} se il risultato è finito
     */
    private Ahead readPage(ResultSet rs, List<ColumnInfo> columns, Ahead carried, Queue<Ahead> loadedRows,
            int pageSize, List<List<Object>> out, long trace, boolean lazyLobs) throws SQLException {
        return readPage(rs, columns, carried, loadedRows, pageSize, out, trace, lazyLobs, null);
    }

    private Ahead readPage(ResultSet rs, List<ColumnInfo> columns, Ahead carried, Queue<Ahead> loadedRows,
            int pageSize, List<List<Object>> out, long trace, boolean lazyLobs, KeysetBoundary boundary)
            throws SQLException {
        if (carried.error() != null) {
            throw carried.error();
        }
        boolean timed = trace != 0 && PerfTrace.enabled();
        long converting = 0;
        try {
            if (carried.row() != null) {
                if (timed) {
                    PerfTrace.mark(trace, Phase.FIRST_ROW);
                }
                out.add(carried.row());
            }
            while (out.size() < pageSize) {
                Ahead kept = loadedRows == null ? null : loadedRows.poll();
                if (kept != null) {
                    if (kept.error() != null) {
                        throw kept.error();
                    }
                    if (timed && out.isEmpty()) {
                        PerfTrace.mark(trace, Phase.FIRST_ROW);
                    }
                    out.add(kept.row());
                    continue;
                }
                if (!rs.next()) {
                    return Ahead.NONE;
                }
                if (timed && out.isEmpty()) {
                    PerfTrace.mark(trace, Phase.FIRST_ROW);
                }
                long before = timed ? System.nanoTime() : 0;
                List<Object> row = readRow(rs, columns, lazyLobs, out.size() == pageSize - 1 ? boundary : null);
                if (timed) {
                    converting += System.nanoTime() - before;
                }
                out.add(row);
            }
            Ahead kept = loadedRows == null ? null : loadedRows.poll();
            if (kept != null) {
                return kept;
            }
            if (!rs.next()) {
                return Ahead.NONE;
            }
            try {
                return new Ahead(readRow(rs, columns, lazyLobs), null);
            } catch (SQLException e) {
                return new Ahead(null, e);
            }
        } finally {
            if (timed) {
                PerfTrace.mark(trace, Phase.PAGE_READ);
                PerfTrace.mark(trace, Phase.CONVERSION, converting);
            }
        }
    }

    /** Quante istruzioni ricordano le colonne complete dell'ultima volta: vedi {@link #quickColumns}. */
    private static final int KNOWN_COLUMNS = 64;

    /** Le colonne complete dell'ultima esecuzione di un'istruzione. Solo sul thread della sessione. */
    private final Map<String, List<ColumnInfo>> knownColumns = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, List<ColumnInfo>> eldest) {
            return size() > KNOWN_COLUMNS;
        }
    };

    /**
     * Le colonne di un risultato senza i metadati che al driver costano un
     * viaggio al server: nomi e tipi JDBC dal driver, nomi dei tipi dal
     * plugin, tabella d'origine vuota. Se la stessa istruzione è già stata
     * eseguita su questa sessione e le colonne sono le stesse, valgono intanto
     * nome del tipo e tabella d'origine di allora: così, rieseguendo una
     * query, l'intestazione non cambia sotto gli occhi. Quelle vere le dà
     * {@link #fullColumnsLater}.
     *
     * @return {@code null} se il plugin non ha una strada più corta: allora si legge tutto subito
     */
    private List<ColumnInfo> quickColumns(String sql, ResultSet rs, ResultSetMetaData md) throws SQLException {
        List<String> types;
        try {
            types = plugin.quickTypeNames(rs).orElse(null);
        } catch (SQLException | RuntimeException | LinkageError e) {
            // Un driver diverso da quello che il plugin si aspetta: si legge nel modo di sempre.
            return null;
        }
        int count = md.getColumnCount();
        if (types == null || types.size() != count) {
            return null;
        }
        List<ColumnInfo> known = knownColumns.get(sql);
        List<ColumnInfo> columns = new ArrayList<>(count);
        boolean same = known != null && known.size() == count;
        for (int i = 1; i <= count; i++) {
            ColumnInfo c = column(md, i, types.get(i - 1), "", plugin);
            columns.add(c);
            same = same && known.get(i - 1).label().equals(c.label()) && known.get(i - 1).jdbcType() == c.jdbcType();
        }
        return same ? known : columns;
    }

    /**
     * Legge, dopo l'istruzione in corso, le colonne complete del risultato
     * (nome del tipo e tabella d'origine come li dice il driver). Gira sul
     * thread della sessione, subito dopo che la prima pagina è stata
     * consegnata; se non riesce restano le colonne di {@link #quickColumns}.
     *
     * @param finished l'istruzione da chiudere dopo la lettura, se il risultato non ha altre pagine; o {@code null}
     */
    private CompletableFuture<List<ColumnInfo>> fullColumnsLater(String sql, ResultSetMetaData md,
            List<ColumnInfo> quick, Statement finished) {
        CompletableFuture<List<ColumnInfo>> out = new CompletableFuture<>();
        try {
            executor.execute(() -> {
                List<ColumnInfo> full = quick;
                try {
                    List<ColumnInfo> read = columns(md, plugin);
                    if (read.size() == quick.size()) {
                        // La stessa lista se niente è cambiato: chi mostra non ha nulla da ridisegnare.
                        full = read.equals(quick) ? quick : List.copyOf(read);
                        knownColumns.put(sql, full);
                    }
                } catch (SQLException | RuntimeException e) {
                    if (e instanceof SQLException failure && ConnectionHealth.isConnectionError(failure)) {
                        suspect = true;
                    }
                } finally {
                    closeQuietly(finished);
                    out.complete(full);
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            closeQuietly(finished);
            out.complete(quick);
        }
        return out;
    }

    private static void closeQuietly(Statement statement) {
        if (statement != null) {
            try {
                statement.close();
            } catch (SQLException | RuntimeException e) {
                // Già chiusa con la connessione: non c'è altro da fare.
            }
        }
    }

    private List<Object> readRow(ResultSet rs, List<ColumnInfo> columns, boolean lazyLobs)
            throws SQLException {
        return readRow(rs, columns, lazyLobs, null);
    }

    private List<Object> readRow(ResultSet rs, List<ColumnInfo> columns, boolean lazyLobs, KeysetBoundary boundary)
            throws SQLException {
        List<Object> row = new ArrayList<>(columns.size());
        for (int i = 0; i < columns.size(); i++) {
            boolean whole = boundary != null && boundary.keys().get(i);
            int type = ServerTemporal.readType(columns.get(i), plugin);
            Object value = whole ? ValueFormatter.read(rs, i + 1, type, lazyLobs, null, plugin, true)
                    : ValueFormatter.readRowValue(rs, i + 1, type, lazyLobs, plugin);
            if (boundary != null) {
                boundary.row().add(value);
            }
            row.add(whole && value instanceof String text ? ValueFormatter.rowPreview(text) : value);
        }
        return row;
    }

    static List<ColumnInfo> columns(ResultSetMetaData md, DatabasePlugin plugin) throws SQLException {
        List<ColumnInfo> columns = new ArrayList<>();
        for (int i = 1; i <= md.getColumnCount(); i++) {
            columns.add(column(md, i, md.getColumnTypeName(i), sourceTable(md, i), plugin));
        }
        return columns;
    }

    /** Una colonna, con precisione e scala se è un numero esatto: chi la copia altrove non lo arrotonda. */
    private static ColumnInfo column(ResultSetMetaData md, int i, String typeName, String table, DatabasePlugin plugin)
            throws SQLException {
        int type = plugin.standardType(md.getColumnType(i));
        int precision = 0;
        int scale = 0;
        if (type == java.sql.Types.DECIMAL || type == java.sql.Types.NUMERIC) {
            try {
                precision = md.getPrecision(i);
                scale = md.getScale(i);
            } catch (SQLException | RuntimeException e) {
                // Un driver che non le sa: restano ignote.
                precision = 0;
            }
        }
        return new ColumnInfo(md.getColumnLabel(i), typeName, type, table, precision, scale);
    }

    /**
     * La tabella da cui viene la colonna, {@code schema.tabella} se il driver
     * dice anche lo schema. Alcuni driver non lo sanno o non lo implementano:
     * allora è vuota.
     */
    private static String sourceTable(ResultSetMetaData md, int i) {
        try {
            String table = md.getTableName(i);
            if (table == null || table.isBlank()) {
                return "";
            }
            String schema = md.getSchemaName(i);
            return schema == null || schema.isBlank() ? table.strip() : schema.strip() + "." + table.strip();
        } catch (SQLException | RuntimeException e) {
            return "";
        }
    }

    private static List<String> warnings(SQLWarning warning) {
        List<String> out = new ArrayList<>();
        for (SQLWarning w = warning; w != null && out.size() < 50; w = w.getNextWarning()) {
            out.add(w.getMessage());
        }
        return out;
    }

    private void closeCursor() {
        closeCursor(true);
    }

    private void closeCursor(boolean commitRead) {
        try {
            if (openStatement != null) {
                closeResult(openStatement, openCursor);
            }
        } catch (SQLException e) {
            LOG.debug("Chiusura del cursore: {}", e.getMessage());
        }
        openStatement = null;
        openCursor = null;
        openQuery = null;
        openCursorId = 0;
        openColumns = List.of();
        pendingRow = Ahead.NONE;
        openCursorId = 0;
        openFetchSize = 0;
        buffered.clear();
        streamedCursor = 0;
        idleTicket++;
        endReadTransaction(commitRead);
    }

    private static void closeResult(Statement statement, ResultSet rs) throws SQLException {
        try {
            if (rs != null) {
                rs.close();
            }
        } finally {
            statement.close();
        }
    }

    @FunctionalInterface
    private interface SqlCall<T> {
        T call() throws SQLException, DatabaseException;
    }

    /** Un lavoro con una durata massima ({@link #limited}). */
    private interface LimitedWork<T> {
        T call() throws SQLException;
    }

    private <T> CompletableFuture<T> submit(SqlCall<T> call) {
        return submit(0, call);
    }

    /**
     * Mette il lavoro nella coda della sessione. Con {@code trace} diverso da 0
     * scrive nel registro l'ingresso e l'uscita dalla coda e, se il lavoro
     * fallisce o viene annullato, {@link Phase#FAILED}.
     */
    private <T> CompletableFuture<T> submit(long trace, SqlCall<T> call) {
        return submitKeepingRead(trace, () -> {
            // Chi usa la connessione per altro la trova in auto-commit, e il risultato aperto resta leggibile.
            if (!forced) {
                loadRest();
            }
            checkQueryChange();
            return call.call();
        });
    }

    /** Per un'operazione che lascia il risultato aperto: la lettura del suo resto si interrompe o non parte. */
    private <T> CompletableFuture<T> submitDiscarding(long trace, SqlCall<T> call) {
        discarding.incrementAndGet();
        interruptLoad(0);
        return submitKeepingRead(trace, () -> {
            discarding.decrementAndGet();
            checkQueryChange();
            return call.call();
        });
    }

    /**
     * Come {@link #submit(long, SqlCall)}, senza toccare la transazione di
     * lettura: solo per chi legge o chiude il cursore aperto.
     */
    private <T> CompletableFuture<T> submitKeepingRead(long trace, SqlCall<T> call) {
        queued.incrementAndGet();
        PerfTrace.mark(trace, Phase.QUEUED);
        try {
            return CompletableFuture.supplyAsync(() -> {
                PerfTrace.mark(trace, Phase.DEQUEUED);
                boolean done = false;
                try {
                    awaitCancel();
                    T value = call.call();
                    done = true;
                    return value;
                } catch (SQLException e) {
                    if (forced) {
                        throw new CompletionException(forcedCloseError(e));
                    }
                    if (ConnectionHealth.isConnectionError(e)) {
                        suspect = true;
                    }
                    tellIfLost(e);
                    if (plugin.refusedInFailedTransaction(e)) {
                        throw new CompletionException(new ExplainedDatabaseException(Explanation.of(
                                EngineProblem.TRANSACTION_FAILED, e.getMessage()), e.getSQLState(), e.getErrorCode(), e));
                    }
                    throw new CompletionException(afterRealign(e instanceof CancelledBeforeRun
                            ? new ExplainedDatabaseException(Explanation.of(EngineProblem.STATEMENT_CANCELLED),
                                    e.getSQLState(), 0, e)
                            : DatabaseException.of(e)));
                } catch (DatabaseException e) {
                    throw new CompletionException(forced ? forcedCloseError(e) : afterRealign(e));
                } catch (RuntimeException e) {
                    // Un driver interrotto a metà può uscire con un errore non controllato.
                    if (forced) {
                        throw new CompletionException(forcedCloseError(e));
                    }
                    throw e;
                } finally {
                    if (!done) {
                        PerfTrace.mark(trace, Phase.FAILED);
                    }
                    rolledBackByDatabase = false;
                    committedByDatabase = false;
                    tellTransaction();
                    queued.decrementAndGet();
                    lastUse = java.time.Instant.now();
                }
            }, executor);
        } catch (java.util.concurrent.RejectedExecutionException e) {
            queued.decrementAndGet();
            return CompletableFuture.failedFuture(new ExplainedDatabaseException(
                    Explanation.of(EngineProblem.CONNECTION_CLOSED), e));
        }
    }

    /**
     * Prende in prestito la connessione laterale della sessione, per una
     * lettura che non deve fermare l'editor né entrare nella sua transazione:
     * la ricerca nei dati, il confronto, la lettura di una copia tra database.
     * È aperta con le impostazioni della sessione, come quella dei metadati, e
     * si riusa da un'operazione all'altra ({@link SideConnection}): chi la
     * riceve chiude il prestito, non la connessione.
     */
    SideConnection.Lease leaseSideConnection() throws DatabaseException {
        return side.lease();
    }

    /**
     * Una lettura che può durare, come una misura degli indici, un controllo
     * di integrità o l'avanzamento di un backup: su una connessione laterale e in un thread suo, senza
     * fermare il navigator né l'editor.
     */
    public <T> CompletableFuture<T> readAside(MetadataService.ConnectionRead<T> read) {
        CompletableFuture<T> result = new CompletableFuture<>();
        Thread.ofVirtual().name("lettura-" + profile.name()).start(() -> {
            try (SideConnection.Lease lease = leaseSideConnection()) {
                try {
                    result.complete(read.read(lease.connection()));
                } catch (SQLException e) {
                    lease.failed(e);
                    result.completeExceptionally(DatabaseException.of(e));
                }
            } catch (DatabaseException | RuntimeException e) {
                result.completeExceptionally(e);
            }
        });
        return result;
    }

    /**
     * Esegue una lettura breve, come una stima, sulla connessione laterale,
     * aperta alla prima e poi riusata: niente handshake nuovo prima di ogni
     * esecuzione. Non è mai la connessione dell'editor.
     */
    <T> T withSideConnection(SideConnection.Use<T> body) throws SQLException, DatabaseException {
        return side.use(body);
    }

    /** Le stime delle righe delle tabelle tenute per poco tempo. */
    EstimateCache estimateCache() {
        return estimateCache;
    }

    /** Quante connessioni laterali sono aperte adesso, ferme o in prestito; per i test. */
    int sideConnectionsOpen() {
        return side.openCount();
    }

    /** Quante connessioni laterali sono in prestito adesso; per i test. */
    int sideConnectionsLent() {
        return side.lentCount();
    }

    /**
     * Chiude la sessione. Con una transazione aperta fa rollback: confermare è
     * una scelta dell'utente, da fare prima di chiudere.
     */
    @Override
    public void close() {
        closed = true;
        var timer = keepAlive;
        if (timer != null) {
            timer.shutdownNow();
        }
        discarding.incrementAndGet();
        cancel();
        CompletableFuture<Void> closing = submitKeepingRead(0, () -> {
            closeCursor();
            if (!connection.getAutoCommit() && (transactionPending || uncheckedQuery != null)) {
                connection.rollback();
            }
            schemaSettled();
            connection.close();
            elsewhere.values().forEach(ConnectionHealth::closeQuietly);
            return null;
        });
        try {
            closing.get(10, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception e) {
            LOG.warn("Chiusura della connessione {}: {}", profile.name(), e.getMessage());
        } finally {
            executor.shutdownNow();
            side.close();
            if (metadata != null) {
                metadata.close();
            }
            if (onClose != null) {
                try {
                    onClose.close();
                } catch (Exception e) {
                    LOG.warn("Chiusura del tunnel di {}: {}", profile.name(), e.getMessage());
                }
            }
        }
    }
}
