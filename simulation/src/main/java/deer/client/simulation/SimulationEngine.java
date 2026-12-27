package deer.client.simulation;

import com.fasterxml.jackson.databind.JsonNode;
import deer.client.core.Explanation;
import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import deer.client.db.ForeignKeyDef;
import deer.client.db.TableInfo;
import deer.client.sql.SqlAnalysis;
import deer.client.sql.SqlAnalyzer;
import deer.client.sql.SqlClassifier;
import deer.client.sql.SqlFlavor;
import deer.client.sql.StatementKind;
import deer.client.sql.TableReference;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Il motore della simulazione di una connessione. Riceve le istruzioni
 * dell'editor al posto della sessione del database, e non ne ha una: non può
 * mandare nulla al server. Per ogni istruzione:
 * <ol>
 *   <li>controlla la sintassi con il parser del dialetto;</li>
 *   <li>trova le tabelle nominate e, per quelle che il mondo non ha ancora,
 *       legge lo schema dal catalogo ({@link SchemaSource}), con le tabelle
 *       riferite dalle chiavi esterne;</li>
 *   <li>chiede al modello le righe, le valida contro lo schema e, se la
 *       risposta non passa, riprova una volta;</li>
 *   <li>esegue l'istruzione nel mondo SQLite. Se il mondo non la sa eseguire
 *       (una funzione o una sintassi del solo motore vero) ed è una lettura,
 *       chiede la risposta al modello, con le righe del mondo nel contesto.</li>
 * </ol>
 * Le istruzioni passano una alla volta, nell'ordine in cui arrivano.
 */
public final class SimulationEngine implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(SimulationEngine.class);
    /** L'avviso su ogni risultato. */
    public static final String WARNING = SimulationProblem.NOTHING_SENT.italian();
    /** L'avviso in più quando ha risposto il modello e non il mondo locale. */
    public static final String WARNING_MODEL = SimulationProblem.MODEL_ANSWERED.italian();
    /** Le tabelle che una richiesta di generazione porta al massimo, collegate comprese. */
    static final int MAX_TABLES = 12;
    /** Le righe lette al massimo da un risultato. */
    static final int MAX_RESULT_ROWS = 10_000;
    /** Le righe di una tabella date al modello per rispondere a una query. */
    static final int ANSWER_CONTEXT_ROWS = 200;
    /** Le chiavi esistenti date al modello per una tabella collegata. */
    static final int EXISTING_KEYS = 100;
    /** Come {@link #ANSWER_CONTEXT_ROWS} e {@link #EXISTING_KEYS}, per un modello con poco contesto. */
    static final int COMPACT_ROWS = 30;
    private static final Pattern SQLITE_DETAIL = Pattern.compile("\\(([^()]*(\\([^()]*\\)[^()]*)*)\\)\\s*$");
    private static final Pattern NO_SUCH = Pattern.compile("no such (table|column): (.+)");

    private final SchemaSource schema;
    private final SimulationModel model;
    private final Supplier<SimulationSettings> settings;
    private final SqlFlavor flavor;
    private final String dialect;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon()
            .name("simulation").factory());
    /** Il mondo, aperto sul thread del motore: mai sul thread di chi chiama, che può essere quello grafico. */
    private volatile SimulatedWorld world;
    private volatile SQLException worldError;
    private CompletableFuture<?> tail = CompletableFuture.completedFuture(null);
    private final List<CompletableFuture<?>> inFlight = Collections.synchronizedList(new ArrayList<>());
    /** Le stime del catalogo lette con lo schema, in attesa che la tabella entri nel mondo. */
    private final Map<TableKey, Long> catalogRows = new ConcurrentHashMap<>();

    /**
     * @param schema il catalogo della connessione
     * @param model il modello che inventa le righe
     * @param settings le impostazioni, lette a ogni generazione, mai sul thread che chiede
     * @param flavor il dialetto della connessione
     * @param dialect il nome del dialetto, per il modello
     */
    public SimulationEngine(SchemaSource schema, SimulationModel model, Supplier<SimulationSettings> settings,
            SqlFlavor flavor, String dialect) {
        this.schema = schema;
        this.model = model;
        this.settings = settings;
        this.flavor = flavor == null ? SqlFlavor.STANDARD : flavor;
        this.dialect = dialect == null ? "SQL" : dialect;
        executor.execute(() -> {
            try {
                world = new SimulatedWorld();
            } catch (SQLException e) {
                worldError = e;
            }
        });
    }

    /**
     * Esegue un'istruzione nel mondo simulato.
     *
     * @param sql l'istruzione, una sola
     * @return il risultato, con {@link #WARNING} tra gli avvisi; fallisce con {@link SimulationException}
     */
    public CompletableFuture<ExecutionResult> execute(String sql) {
        return simulate(sql).thenApply(SimulationResult::result);
    }

    /**
     * Esegue un'istruzione nel mondo simulato e dice come leggere i suoi
     * numeri. Se il catalogo dà la stima delle righe di una tabella,
     * un {@code count} su quella tabella e le righe toccate da un
     * {@code UPDATE} o da un {@code DELETE} si riportano alla scala del
     * database vero: il risultato porta il numero stimato, la scala porta
     * anche quello del campione. Dove la scala non si applica in modo sicuro
     * i numeri restano del campione e la scala lo dice.
     *
     * @param sql l'istruzione, una sola
     * @return il risultato con la sua scala; fallisce con {@link SimulationException}
     */
    public CompletableFuture<SimulationResult> simulate(String sql) {
        return simulate(sql, null);
    }

    /** Esegue l'istruzione con lo schema attivo della sua scheda, anche se resta in coda. */
    public synchronized CompletableFuture<SimulationResult> simulate(String sql, String activeSchema) {
        CompletableFuture<SimulationResult> result = tail.handle((v, e) -> null).thenCompose(v -> {
            long start = System.nanoTime();
            // Il tempo del risultato è tutto quello della simulazione, risposta del modello compresa.
            return run(sql, activeSchema).thenApply(r -> new SimulationResult(withElapsed(r.result(),
                    Duration.ofNanos(System.nanoTime() - start), activeSchema == null ? null : sql),
                    r.scale(), r.notes()));
        });
        tail = result;
        return result;
    }

    private static ExecutionResult withElapsed(ExecutionResult r, Duration elapsed, String original) {
        // Il testo dell'editor resta quello scritto, anche se il mondo deve qualificare le tabelle.
        String sql = original == null ? r.sql() : original.strip();
        return switch (r) {
            case ExecutionResult.Rows rows -> new ExecutionResult.Rows(sql, rows.kind(), elapsed,
                    rows.warnings(), rows.columns(), rows.rows(), rows.hasMore(), rows.fullColumns());
            case ExecutionResult.Update u -> new ExecutionResult.Update(sql, u.kind(), elapsed, u.warnings(),
                    u.count());
        };
    }

    private <T> CompletableFuture<T> track(CompletableFuture<T> call) {
        inFlight.add(call);
        return call.whenComplete((r, e) -> inFlight.remove(call));
    }

    /** Interrompe l'attesa del catalogo o la richiesta al modello per l'istruzione in corso. */
    public void cancel() {
        List<CompletableFuture<?>> running;
        synchronized (inFlight) {
            running = List.copyOf(inFlight);
        }
        running.forEach(f -> f.cancel(true));
    }

    /** Svuota il mondo: alla prossima query le tabelle si generano di nuovo. */
    public CompletableFuture<Void> reset() {
        cancel();
        return CompletableFuture.runAsync(() -> {
            try {
                if (world == null) {
                    return;
                }
                world.reset();
            } catch (SQLException e) {
                throw new CompletionException(new SimulationException(Explanation.of(SimulationProblem.WORLD_NOT_RESET,
                        Explanation.detail(e)), e));
            }
        }, executor);
    }

    /** Quante tabelle il modello ha generato finora. */
    public CompletableFuture<Integer> tableCount() {
        return CompletableFuture.supplyAsync(() -> world == null ? 0 : world.generatedCount(), executor);
    }

    @Override
    public void close() {
        cancel();
        executor.execute(() -> {
            try {
                if (world != null) {
                    world.close();
                }
            } catch (SQLException e) {
                LOG.debug("Chiusura del mondo simulato: {}", e.getMessage());
            }
        });
        executor.shutdown();
    }

    private CompletableFuture<SimulationResult> run(String sql, String activeSchema) {
        String text = sql == null ? "" : sql.strip();
        StatementKind kind = SqlClassifier.classify(text, flavor);
        if (kind == StatementKind.TRANSACTION) {
            // Il mondo non tiene transazioni aperte: ogni istruzione vale subito.
            return CompletableFuture.completedFuture(new SimulationResult(new ExecutionResult.Update(text, kind,
                    Duration.ZERO, List.of(WARNING, SimulationProblem.NO_TRANSACTIONS.italian()), -1), RowScale.NONE,
                    List.of(Explanation.of(SimulationProblem.NOTHING_SENT),
                            Explanation.of(SimulationProblem.NO_TRANSACTIONS))));
        }
        SqlAnalysis analysis;
        boolean grammar = false;
        try {
            SqlAnalyzer analyzer = SqlAnalyzer.forFlavor(flavor);
            grammar = analyzer.hasGrammar();
            analysis = analyzer.analyze(text, 0);
            if (analyzer.hasGrammar() && !analysis.errors().isEmpty()) {
                return CompletableFuture.failedFuture(new SimulationException(Explanation.of(
                        SimulationProblem.SYNTAX, analysis.errors().getFirst().message())));
            }
        } catch (RuntimeException e) {
            analysis = null;
        }
        List<TableReference> found = analysis == null ? List.of() : analysis.tables().stream()
                .filter(t -> t.kind() == TableReference.Kind.TABLE && !t.name().isBlank()).toList();
        // Senza grammatica (MySQL, SQL Server, H2, …) l'analizzatore non dà le tabelle: si leggono dal testo.
        List<TableReference> tables = grammar ? found : TableNames.scan(text, flavor);
        return supply(() -> {
            if (world == null) {
                SQLException e = worldError;
                throw new CompletionException(new SimulationException(Explanation.of(
                        SimulationProblem.WORLD_NOT_OPENED, e == null ? "" : Explanation.detail(e)), e));
            }
            return TableNames.inSchema(text, activeSchema, tables, world);
        }).thenCompose(statement -> prepare(statement.text(), kind, statement.tables()));
    }

    private CompletableFuture<SimulationResult> prepare(String text, StatementKind kind, List<TableReference> tables) {
        boolean dropping = startsWith(text, "DROP") || startsWith(text, "TRUNCATE");
        List<TableReference> missing = tables.stream().filter(t -> !world.known(new TableKey(t.schema(),
                t.name()))).toList();
        return load(missing, !dropping)
                .thenCompose(batch -> dropping ? createEmpty(batch) : generate(batch, List.of(), true))
                .thenCompose(v -> supply(() -> {
                    if (kind.modifies() && kind != StatementKind.DML) {
                        // Ciò che l'utente crea o toglie non si genera più.
                        tables.forEach(t -> world.markKnown(new TableKey(t.schema(), t.name())));
                    }
                    return null;
                }))
                .thenCompose(v -> local(text, kind, tables));
    }

    private static boolean startsWith(String sql, String word) {
        return sql.regionMatches(true, 0, word, 0, word.length()) && (sql.length() == word.length()
                || !Character.isLetterOrDigit(sql.charAt(word.length())));
    }

    /** Lo schema delle tabelle che mancano e, se serve, delle tabelle che riferiscono, fino a {@link #MAX_TABLES}. */
    private CompletableFuture<Map<String, TableInfo>> load(List<TableReference> missing, boolean withParents) {
        Map<String, TableInfo> batch = new LinkedHashMap<>();
        Set<TableKey> visited = new HashSet<>();
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (TableReference t : missing) {
            chain = chain.thenCompose(v -> add(batch, visited, t.schema(), t.name(), withParents));
        }
        return chain.thenApply(v -> batch);
    }

    private CompletableFuture<Void> add(Map<String, TableInfo> batch, Set<TableKey> visited, String schemaName,
            String name, boolean withParents) {
        if (visited.size() >= MAX_TABLES || visited.contains(new TableKey(schemaName, name))) {
            return CompletableFuture.completedFuture(null);
        }
        // Annullare la simulazione non deve annullare una lettura condivisa con il navigator.
        return track(schema.table(schemaName, name).copy()).thenCompose(info -> {
            if (info.isEmpty()) {
                // Non c'è nel catalogo: il mondo darà l'errore della tabella che non esiste.
                return CompletableFuture.completedFuture(null);
            }
            TableInfo t = info.get();
            TableKey key = TableKey.of(t);
            // Prima di seguire le chiavi esterne: due tabelle possono riferirsi a vicenda.
            if ((world.known(key) && world.find(key.schema(), key.name()).isPresent()) || !visited.add(key)) {
                return CompletableFuture.completedFuture(null);
            }
            CompletableFuture<Void> parents = CompletableFuture.completedFuture(null);
            if (withParents) {
                for (ForeignKeyDef fk : t.foreignKeys()) {
                    String refSchema = fk.refSchema() == null || fk.refSchema().isBlank() ? TableKey.schemaOf(t)
                            : fk.refSchema();
                    if (world.known(new TableKey(refSchema, fk.refTable()))) {
                        continue;
                    }
                    parents = parents.thenCompose(v -> add(batch, visited, refSchema.isEmpty() ? null : refSchema,
                            fk.refTable(), true));
                }
            }
            // Prima le tabelle riferite: nel mondo si creano in quest'ordine.
            return parents.thenCompose(v -> {
                batch.put(label(t), t);
                return track(estimate(t)).thenAccept(rows -> {
                    if (rows.isPresent() && rows.getAsLong() > 0) {
                        catalogRows.put(key, rows.getAsLong());
                    } else {
                        catalogRows.remove(key);
                    }
                });
            });
        }).exceptionallyCompose(e -> {
            // La connessione non si apre (password annullata, rete, driver): lo si dice, non «tabella che non c'è».
            Throwable cause = e instanceof CompletionException && e.getCause() != null ? e.getCause() : e;
            if (cause instanceof CancellationException || cause instanceof SimulationException) {
                return CompletableFuture.failedFuture(cause);
            }
            return CompletableFuture.failedFuture(new SimulationException(Explanation.of(
                    SimulationProblem.SCHEMA_UNREADABLE, name, Explanation.detail(cause)), cause));
        });
    }

    /**
     * La stima delle righe vere dal catalogo. Non ferma mai la simulazione:
     * se non si legge, la tabella resta senza scala.
     */
    private CompletableFuture<OptionalLong> estimate(TableInfo t) {
        CompletableFuture<OptionalLong> read;
        try {
            read = schema.estimatedRows(t);
        } catch (RuntimeException e) {
            read = CompletableFuture.failedFuture(e);
        }
        if (read == null) {
            return CompletableFuture.completedFuture(OptionalLong.empty());
        }
        return read.handle((rows, e) -> {
            if (e != null) {
                LOG.debug("Simulazione: stima delle righe di {} non disponibile: {}", t.table().name(), e
                        .getMessage());
            }
            return e != null || rows == null ? OptionalLong.empty() : rows;
        });
    }

    /** Il nome di una tabella nella richiesta al modello. */
    private static String label(TableInfo t) {
        String s = TableKey.schemaOf(t);
        return s.isEmpty() ? t.table().name() : s + "." + t.table().name();
    }

    private CompletableFuture<Void> createEmpty(Map<String, TableInfo> batch) {
        return supply(() -> {
            for (TableInfo t : batch.values()) {
                try {
                    world.addEmpty(t);
                } catch (SQLException e) {
                    throw new CompletionException(new SimulationException(e.getMessage(), e));
                }
            }
            return null;
        });
    }

    /** Chiede le righe al modello, le valida e le mette nel mondo; con una risposta non valida riprova una volta. */
    private CompletableFuture<Void> generate(Map<String, TableInfo> batch, List<String> problems, boolean retry) {
        if (batch.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        // Lo schema può arrivare sul thread dell'interfaccia: impostazioni e modello leggono file, mai lì.
        return supply(settings).thenCompose(s -> s.compact() ? tableByTable(batch, s)
                : generate(batch, problems, retry, s));
    }

    /**
     * Le tabelle una alla volta, prima quelle riferite, per un modello con
     * poco contesto: chiavi e riferimenti li assegna {@link TablePlan}.
     */
    private CompletableFuture<Void> tableByTable(Map<String, TableInfo> batch, SimulationSettings s) {
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (Map.Entry<String, TableInfo> t : batch.entrySet()) {
            chain = chain.thenCompose(v -> fill(t.getKey(), t.getValue(), s, List.of(), true));
        }
        return chain;
    }

    private CompletableFuture<Void> fill(String label, TableInfo info, SimulationSettings s, List<String> problems,
            boolean retry) {
        return supply(() -> TablePlan.of(label, info, s.rowsPerTable(), s.seed(), fk -> parentKeys(info, fk)))
                .thenCompose(plan -> {
                    CompletableFuture<String> reply = plan.needsModel()
                            ? supply(() -> SimulationPrompt.table(label, info, plan.invented(), plan.rows(), s.seed(),
                                    plan.schema(), problems)).thenComposeAsync(this::ask, executor)
                            : CompletableFuture.completedFuture(null);
                    return reply.thenCompose(r -> supply(() -> enter(Map.of(label, info), s, () -> plan.merge(
                            plan.needsModel() ? JsonReply.parse(r) : null))));
                }).thenCompose(problem -> {
                    if (problem.isEmpty()) {
                        return CompletableFuture.completedFuture(null);
                    }
                    if (retry) {
                        LOG.info("Simulazione: risposta del modello non valida, si riprova una volta");
                        return fill(label, info, s, List.of(problem.get().message().split("; ")), false);
                    }
                    return CompletableFuture.failedFuture(new SimulationException(Explanation.of(
                            SimulationProblem.TWO_INVALID, problem.get())));
                });
    }

    /** Le chiavi nel mondo della tabella che {@code fk} riferisce; vuoto se non c'è o se l'utente l'ha cambiata. */
    private Optional<List<List<Object>>> parentKeys(TableInfo info, ForeignKeyDef fk) {
        String refSchema = fk.refSchema() == null || fk.refSchema().isBlank() ? TableKey.schemaOf(info)
                : fk.refSchema();
        return world.find(refSchema, fk.refTable()).flatMap(parent -> {
            try {
                return Optional.of(world.rows(parent, fk.refColumns(), COMPACT_ROWS).rows());
            } catch (SQLException e) {
                return Optional.empty();
            }
        });
    }

    /** Le righe della risposta, già lette come JSON. */
    @FunctionalInterface
    private interface Reply {
        JsonNode read() throws JsonReply.Invalid;
    }

    /** Valida la risposta e mette le righe nel mondo; restituisce il problema, se c'è. */
    private Optional<Explanation> enter(Map<String, TableInfo> batch, SimulationSettings s, Reply reply) {
        try {
            world.add(RowsValidator.validate(reply.read(), batch, world::keys, Math.max(s.rowsPerTable() * 2,
                    s.rowsPerTable() + 10)));
            for (TableInfo t : batch.values()) {
                TableKey key = TableKey.of(t);
                Long estimated = catalogRows.remove(key);
                if (estimated != null) {
                    world.estimate(key, estimated);
                }
            }
            return Optional.empty();
        } catch (JsonReply.Invalid e) {
            return Optional.of(e.problem());
        } catch (SQLException e) {
            return Optional.of(Explanation.of(SimulationProblem.ROWS_NOT_ADDED, Explanation.detail(e)));
        }
    }

    private CompletableFuture<Void> generate(Map<String, TableInfo> batch, List<String> problems, boolean retry,
            SimulationSettings s) {
        return supply(() -> existingKeys(batch)).thenComposeAsync(keys -> {
            SimulationPrompt.Request request = SimulationPrompt.generate(batch, keys, s, problems);
            if (LOG.isDebugEnabled()) {
                LOG.debug("Simulazione, richiesta di generazione:\n{}", request.user());
            }
            return ask(request);
        }, executor).thenCompose(reply -> supply(() -> enter(batch, s, () -> JsonReply.parse(reply))))
                .thenCompose(problem -> retried(batch, problem, retry));
    }

    private CompletableFuture<Void> retried(Map<String, TableInfo> batch, Optional<Explanation> problem,
            boolean retry) {
        if (problem.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        if (retry) {
            LOG.info("Simulazione: risposta del modello non valida, si riprova una volta");
            // Al modello la correzione si chiede sempre con lo stesso testo, qualunque sia la lingua.
            return generate(batch, List.of(problem.get().message().split("; ")), false);
        }
        return CompletableFuture.failedFuture(new SimulationException(Explanation.of(
                SimulationProblem.TWO_INVALID, problem.get())));
    }

    /** Le chiavi già nel mondo per le tabelle che il gruppo riferisce. */
    private Map<String, List<List<Object>>> existingKeys(Map<String, TableInfo> batch) {
        Map<String, List<List<Object>>> out = new LinkedHashMap<>();
        for (TableInfo t : batch.values()) {
            for (ForeignKeyDef fk : t.foreignKeys()) {
                String refSchema = fk.refSchema() == null || fk.refSchema().isBlank() ? TableKey.schemaOf(t)
                        : fk.refSchema();
                Optional<TableKey> parent = world.find(refSchema, fk.refTable());
                if (parent.isEmpty()) {
                    continue;
                }
                try {
                    out.put(parent.get().qualified() + " " + fk.refColumns(), world.rows(parent.get(), fk
                            .refColumns(), EXISTING_KEYS).rows());
                } catch (SQLException e) {
                    // Tabella cambiata dall'utente: il modello non riceve le sue chiavi.
                }
            }
        }
        return out;
    }

    private CompletableFuture<String> ask(SimulationPrompt.Request request) {
        CompletableFuture<String> call;
        try {
            call = request.schema() == null ? model.ask(request.system(), request.user())
                    : model.ask(request.system(), request.user(), request.schema());
        } catch (RuntimeException e) {
            call = CompletableFuture.failedFuture(e);
        }
        return track(call).exceptionallyCompose(e -> {
            Throwable cause = e instanceof CompletionException && e.getCause() != null ? e.getCause() : e;
            if (cause instanceof CancellationException || cause instanceof SimulationException) {
                return CompletableFuture.failedFuture(cause);
            }
            return CompletableFuture.failedFuture(new SimulationException(Explanation.of(
                    SimulationProblem.NO_ANSWER, Explanation.detail(cause)), cause));
        });
    }

    /** Esegue nel mondo locale; se non sa eseguire una lettura, chiede la risposta al modello. */
    private CompletableFuture<SimulationResult> local(String sql, StatementKind kind, List<TableReference> tables) {
        String text = startsWith(sql, "TRUNCATE") ? truncateAsDelete(sql) : sql;
        return supply(() -> {
            try {
                return Outcome.ok(kind == StatementKind.QUERY ? read(text, kind, tables) : modify(text, kind,
                        tables));
            } catch (SQLException e) {
                return Outcome.failed(detail(e));
            }
        }).thenCompose(o -> {
            if (o.result() != null) {
                return CompletableFuture.completedFuture(o.result());
            }
            Matcher m = NO_SUCH.matcher(o.error());
            if (m.find()) {
                return CompletableFuture.failedFuture(new SimulationException(engineStyle(m.group(1), m.group(2)
                        .strip())));
            }
            if (kind == StatementKind.QUERY) {
                // Il modello conta sulle righe del mondo: i suoi numeri sono del campione.
                return answer(sql, tables, List.of(), true).thenCompose(r -> supply(() -> new SimulationResult(r,
                        unscaled(tables), List.of(Explanation.of(SimulationProblem.NOTHING_SENT),
                                Explanation.of(SimulationProblem.MODEL_ANSWERED)))));
            }
            return CompletableFuture.failedFuture(o.error().contains("syntax error")
                    ? new SimulationException(Explanation.of(SimulationProblem.SYNTAX, o.error()))
                    : new SimulationException(o.error()));
        });
    }

    /** Una lettura nel mondo: un conteggio su una tabella con la stima si riporta alla scala del database vero. */
    private SimulationResult read(String sql, StatementKind kind, List<TableReference> tables) throws SQLException {
        ExecutionResult result = world.execute(sql, kind, MAX_RESULT_ROWS, List.of(WARNING));
        Optional<TableKey> key = CountQuery.table(sql, flavor).flatMap(t -> world.find(t.schema(), t.name()));
        if (key.isEmpty() || !(result instanceof ExecutionResult.Rows rows) || rows.rows().size() != 1 || rows
                .rows().getFirst().isEmpty() || !rows.rows().getFirst().stream().allMatch(v -> v instanceof Long
                        || v instanceof Integer)) {
            return new SimulationResult(result, unscaled(tables));
        }
        Optional<SimulatedWorld.Stat> stat = world.stat(key.get());
        OptionalDouble factor = world.factor(key.get());
        if (stat.isEmpty() || factor.isEmpty()) {
            return new SimulationResult(result, unscaled(tables));
        }
        List<Object> sample = rows.rows().getFirst();
        List<Object> scaled = new ArrayList<>(sample.size());
        for (Object v : sample) {
            scaled.add(scale(((Number) v).longValue(), factor.getAsDouble()));
        }
        return new SimulationResult(new ExecutionResult.Rows(rows.sql(), rows.kind(), rows.elapsed(), rows
                .warnings(), rows.columns(), List.of(Collections.unmodifiableList(scaled)), rows.hasMore()),
                new RowScale(RowScale.Kind.ESTIMATED, key.get().qualified(), stat.get().catalogRows(),
                        ((Number) sample.getFirst()).longValue(), (Long) scaled.getFirst()));
    }

    /**
     * Una modifica nel mondo. Le righe toccate da un {@code UPDATE} o da un
     * {@code DELETE} su una tabella con la stima si riportano alla scala del
     * database vero; un {@code INSERT … VALUES} aggiunge proprio le righe
     * scritte, e il suo numero è esatto; un {@code INSERT … SELECT} resta sul
     * numero del campione. Dopo, la stima di ogni tabella segue il campione.
     */
    private SimulationResult modify(String sql, StatementKind kind, List<TableReference> tables) throws SQLException {
        Map<TableKey, Long> before = world.sampleCounts();
        Optional<TableKey> target = CountQuery.target(sql, flavor).flatMap(t -> world.find(t.schema(), t.name()));
        Optional<SimulatedWorld.Stat> stat = target.flatMap(world::stat);
        OptionalDouble factor = target.isPresent() ? world.factor(target.get()) : OptionalDouble.empty();
        ExecutionResult result;
        try {
            result = world.execute(sql, kind, MAX_RESULT_ROWS, List.of(WARNING));
        } finally {
            world.follow(before);
        }
        if (!(result instanceof ExecutionResult.Update u)) {
            return new SimulationResult(result, unscaled(tables));
        }
        if (u.count() < 0) {
            return new SimulationResult(result, RowScale.NONE);
        }
        if (CountQuery.startsWith(sql, flavor, "INSERT")) {
            return new SimulationResult(result, CountQuery.insertFromSelect(sql, flavor) ? unscaled(tables)
                    : RowScale.NONE);
        }
        if (stat.isEmpty() || factor.isEmpty()) {
            return new SimulationResult(result, unscaled(tables));
        }
        long estimated = scale(u.count(), factor.getAsDouble());
        return new SimulationResult(new ExecutionResult.Update(u.sql(), u.kind(), u.elapsed(), u.warnings(),
                estimated), new RowScale(RowScale.Kind.ESTIMATED, target.get().qualified(), stat.get()
                        .catalogRows(), u.count(), estimated));
    }

    /** Il numero del campione alla scala del database vero: almeno 1 se il campione ne ha. */
    static long scale(long sample, double factor) {
        return sample <= 0 ? sample : Math.max(1, Math.round(sample * factor));
    }

    /** La scala di un risultato che resta sui numeri del campione: con le statistiche, senza, o niente da dire. */
    private RowScale unscaled(List<TableReference> tables) {
        boolean generated = false;
        for (TableReference t : tables) {
            Optional<TableKey> key = world.find(t.schema(), t.name());
            if (key.isPresent() && world.stat(key.get()).isPresent()) {
                return RowScale.SAMPLE;
            }
            generated |= key.isPresent();
        }
        return generated ? RowScale.NO_STATISTICS : RowScale.NONE;
    }

    private record Outcome(SimulationResult result, String error) {
        static Outcome ok(SimulationResult r) {
            return new Outcome(r, null);
        }

        static Outcome failed(String e) {
            return new Outcome(null, e);
        }
    }

    private static String truncateAsDelete(String sql) {
        String rest = sql.substring("TRUNCATE".length()).strip();
        if (rest.regionMatches(true, 0, "TABLE", 0, 5)) {
            rest = rest.substring(5).strip();
        }
        return "DELETE FROM " + rest;
    }

    /** Il dettaglio dell'errore di SQLite, senza il codice tra parentesi quadre. */
    static String detail(SQLException e) {
        String m = e.getMessage() == null ? "" : e.getMessage();
        Matcher d = SQLITE_DETAIL.matcher(m);
        if (m.startsWith("[SQLITE_") && d.find()) {
            return d.group(1);
        }
        return m;
    }

    /** L'errore di una tabella o colonna che non c'è, come lo scrive il motore. */
    String engineStyle(String what, String name) {
        boolean table = what.equals("table");
        String n = name.contains(".") && table ? name.substring(name.lastIndexOf('.') + 1) : name;
        return switch (flavor.name()) {
            case "postgresql" -> table ? "ERROR: relation \"" + n + "\" does not exist"
                    : "ERROR: column \"" + n + "\" does not exist";
            case "oracle" -> table ? "ORA-00942: table or view does not exist"
                    : "ORA-00904: \"" + n.toUpperCase(Locale.ROOT) + "\": invalid identifier";
            case "mysql" -> table ? "Table '" + n + "' doesn't exist" : "Unknown column '" + n + "' in 'field list'";
            default -> (table ? "no such table: " : "no such column: ") + n;
        };
    }

    /** Chiede al modello il risultato di una lettura, con le righe del mondo; valida e riprova una volta. */
    private CompletableFuture<ExecutionResult> answer(String sql, List<TableReference> tables, List<String> problems,
            boolean retry) {
        long start = System.nanoTime();
        return supply(() -> {
            boolean compact = settings.get().compact();
            Map<String, SimulationPrompt.WorldTableRows> context = new LinkedHashMap<>();
            for (TableReference t : tables) {
                world.find(t.schema(), t.name()).ifPresent(k -> {
                    try {
                        SimulatedWorld.WorldRows rows = world.rows(k, List.of(), compact ? COMPACT_ROWS
                                : ANSWER_CONTEXT_ROWS);
                        context.put(k.qualified(), new SimulationPrompt.WorldTableRows(rows.columns(), rows.rows()));
                    } catch (SQLException e) {
                        // Tabella tolta dall'utente: il modello non la vede.
                    }
                });
            }
            return compact ? SimulationPrompt.answer(dialect, sql, context, problems, SimulationPrompt.answerSchema(
                    SelectColumns.of(sql, flavor))) : SimulationPrompt.answer(dialect, sql, context, problems);
        }).thenComposeAsync(this::ask, executor).thenCompose(reply -> {
            try {
                return CompletableFuture.completedFuture(answerRows(sql, reply, start));
            } catch (JsonReply.Invalid e) {
                if (retry) {
                    return answer(sql, tables, List.of(e.getMessage()), false);
                }
                return CompletableFuture.failedFuture(new SimulationException(Explanation.of(
                        SimulationProblem.TWO_INVALID, e.problem())));
            } catch (SimulationException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    private ExecutionResult answerRows(String sql, String reply, long start) throws JsonReply.Invalid,
            SimulationException {
        JsonNode root = JsonReply.parse(reply);
        Optional<String> declared = JsonReply.error(root);
        if (declared.isPresent()) {
            throw new SimulationException(declared.get());
        }
        JsonNode cols = root.get("columns");
        JsonNode rows = root.get("rows");
        if (cols == null || !cols.isArray() || cols.isEmpty() || rows == null || !rows.isArray()) {
            throw new JsonReply.Invalid(SimulationProblem.NO_COLUMNS);
        }
        List<String> names = new ArrayList<>();
        for (JsonNode c : cols) {
            if (!c.isTextual()) {
                throw new JsonReply.Invalid(SimulationProblem.COLUMN_NAMES);
            }
            names.add(c.asText());
        }
        Optional<List<String>> expected = SelectColumns.of(sql, flavor);
        if (expected.isPresent() && !sameNames(expected.get(), names)) {
            throw new JsonReply.Invalid(SimulationProblem.OTHER_COLUMNS, names, expected.get());
        }
        if (rows.size() > MAX_RESULT_ROWS) {
            throw new JsonReply.Invalid(SimulationProblem.TOO_MANY_ROWS, rows.size());
        }
        List<List<Object>> out = new ArrayList<>();
        boolean[] numeric = new boolean[names.size()];
        java.util.Arrays.fill(numeric, true);
        for (JsonNode row : rows) {
            if (!row.isArray() || row.size() != names.size()) {
                throw new JsonReply.Invalid(SimulationProblem.ROW_SIZE, names.size());
            }
            List<Object> r = new ArrayList<>(names.size());
            for (int i = 0; i < names.size(); i++) {
                JsonNode v = row.get(i);
                if (!v.isValueNode()) {
                    throw new JsonReply.Invalid(SimulationProblem.COMPLEX_VALUE, names.get(i));
                }
                Object value = v.isNull() ? null : v.isIntegralNumber() ? (Object) v.longValue()
                        : v.isNumber() ? (Object) v.doubleValue() : v.isBoolean() ? (Object) v.booleanValue()
                                : v.asText();
                numeric[i] &= value == null || value instanceof Number;
                r.add(value);
            }
            out.add(Collections.unmodifiableList(r));
        }
        List<ColumnInfo> columns = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            columns.add(new ColumnInfo(names.get(i), numeric[i] ? "NUMERIC" : "TEXT", numeric[i] ? Types.NUMERIC
                    : Types.VARCHAR));
        }
        return new ExecutionResult.Rows(sql, StatementKind.QUERY, Duration.ofNanos(System.nanoTime() - start),
                List.of(WARNING, WARNING_MODEL), columns, out, false);
    }

    private static boolean sameNames(List<String> expected, List<String> given) {
        if (expected.size() != given.size()) {
            return false;
        }
        for (int i = 0; i < expected.size(); i++) {
            if (!expected.get(i).equalsIgnoreCase(given.get(i))) {
                return false;
            }
        }
        return true;
    }

    private <T> CompletableFuture<T> supply(Supplier<T> work) {
        return CompletableFuture.supplyAsync(work, executor);
    }
}
