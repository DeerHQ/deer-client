package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.core.perf.PerfTrace;
import deer.client.core.perf.Phase;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.control.ToolBar;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;

/**
 * Il modo «perf-latenza» della prova dell'interfaccia: misura
 * nella finestra vera il tempo tra l'input e l'invio della query, al variare
 * dello stato lasciato dall'esecuzione precedente.
 *
 * <p>Ogni misura esegue prima una query che lascia nella griglia 0, 4, 199,
 * 200, 201, 500 o 5000 righe (con più righe di una pagina il cursore resta
 * aperto), poi la query misurata con un evento di tastiera sintetico
 * (Ctrl+Invio nell'editor) o con «Applica» nella scheda Dati. Lo stato
 * «vuota» è un editor appena aperto, senza risultato. Lo stesso per quattro
 * varianti della connessione: auto-commit acceso o spento, connessione
 * condivisa o una per editor. Gli scenari si ruotano a ogni giro, i primi
 * giri sono di riscaldamento.
 *
 * <p>Per ogni misura stampa una riga {@code LATENZA <scenario> <tratto> <ms>}
 * per ogni tratto (vedi {@link #SEGMENTS}). Fallisce se a
 * un'esecuzione misurata manca una fase del registro delle prestazioni.
 *
 * <p>Argomenti: {@code perf-latenza [motore] [misure] [riscaldamenti]}. Il
 * motore è l'identificatore del plugin della connessione da usare tra quelle
 * della cartella di prova ({@code scripts/latency-home.py}); se la
 * connessione vuole una password, la prende da
 * {@code DEER_CLIENT_TEST_ENGINE_PASSWORD} e la tiene solo in memoria.
 */
public final class LatenzaSmoke {
    /**
     * La soglia larga del tratto prima dell'invio dopo una griglia di 200 righe: 50 ms, o {@code
     * DEER_LATENCY_DISPATCH_MS}.
     */
    static final double DISPATCH_LIMIT_MS = Double.parseDouble(
            System.getenv().getOrDefault("DEER_LATENCY_DISPATCH_MS", "50"));
    /** Su macOS la scorciatoia di JavaFX (SHORTCUT) è Cmd, non Ctrl. */
    private static final boolean MAC = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT)
            .startsWith("mac");

    /** La tabella delle prove, creata dalla prova se manca. */
    static final String TABLE = "dc_latenza";
    static final int TABLE_ROWS = 6000;
    /** Lo stato precedente: le righe lasciate nella griglia; -1 è l'editor appena aperto. */
    static final int[] PRIOR = {-1, 0, 4, 199, 200, 201, 500, 5000};
    static final int MEASURED_ROWS = 200;

    /**
     * I tratti di una misura, in ms. «client», «driver», «database» e
     * «rendering» sono somme: ogni tratto finisce in uno
     * solo dei quattro.
     */
    static final List<String> SEGMENTS = List.of("ingresso", "preparazione", "coda", "cursore_precedente",
            "prima_dell_invio", "database", "metadati", "driver", "conversione", "ritorno_fx", "rendering", "interattiva",
            "totale", "gruppo_client", "gruppo_driver", "gruppo_database", "gruppo_rendering");

    private static final long SETTLE_MS = Long.getLong("latenza.pausa", 150);
    private static final long TIMEOUT_NS = TimeUnit.SECONDS.toNanos(60);

    /** Una variante della connessione. */
    record Variant(String label, ConnectionProfile profile) {
        boolean perEditor() {
            return profile.options().editorConnection() == ConnectionOptions.EditorConnection.PER_EDITOR;
        }
    }

    /** Uno scenario: azione, variante e stato precedente. */
    record Scenario(String action, Variant variant, int prior) {
        String name() {
            return action + "/" + variant.label() + "/" + (prior < 0 ? "vuota" : Integer.toString(prior));
        }
    }

    private final Stage stage;
    private final AppContext app;
    private final BiConsumer<ConnectionProfile, String> openEditor;
    private final BiConsumer<ConnectionProfile, MetaNode> openData;
    private final String engine;
    private final int runs;
    private final int warmup;
    private final Consumer<Boolean> finish;
    private final List<String> failures = new ArrayList<>();
    private final Map<String, SqlEditorTab> editors = new LinkedHashMap<>();
    private final Map<String, ObjectEditorTab> dataTabs = new LinkedHashMap<>();
    private final Map<String, Map<String, List<Double>>> samples = new LinkedHashMap<>();
    private final ScheduledExecutorService poller = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "latenza-attesa");
        t.setDaemon(true);
        return t;
    });
    /** La tabella con il nome com'è nel database: lo si sa dopo averla preparata. */
    private MetaNode table;
    private DatabasePlugin plugin;
    private List<Scenario> scenarios = List.of();
    private long started;

    public LatenzaSmoke(Stage stage, AppContext app, BiConsumer<ConnectionProfile, String> openEditor,
            BiConsumer<ConnectionProfile, MetaNode> openData, List<String> args, Consumer<Boolean> finish) {
        this.stage = stage;
        this.app = app;
        this.openEditor = openEditor;
        this.openData = openData;
        this.engine = args.size() > 1 ? args.get(1) : "sqlite";
        this.runs = args.size() > 2 ? Integer.parseInt(args.get(2)) : 30;
        this.warmup = args.size() > 3 ? Integer.parseInt(args.get(3)) : 5;
        this.finish = finish;
    }

    public void run() {
        started = System.nanoTime();
        ConnectionProfile base = app.connections().all().stream().filter(p -> p.driverId().equals(engine))
                .findFirst().orElse(null);
        if (base == null) {
            failures.add("nessuna connessione " + engine + " nella cartella di prova");
            end();
            return;
        }
        List<Variant> variants;
        try {
            variants = variants(base);
        } catch (Exception e) {
            failures.add("varianti della connessione: " + e);
            end();
            return;
        }
        PerfTrace.setMode(PerfTrace.Mode.ON);
        ConnectionProfile first = variants.getFirst().profile();
        prepareTable(first).thenCompose(node -> manualCommit(first).thenApply(manual -> Map.entry(node, manual)))
                .whenComplete((ready, e) -> Platform.runLater(() -> {
                    if (e != null) {
                        failures.add("preparazione della tabella " + TABLE + ": " + e);
                        end();
                        return;
                    }
                    table = ready.getKey();
                    try {
                        plugin = app.connectionFactory().plugin(first);
                    } catch (Exception x) {
                        failures.add("plugin della connessione: " + x);
                        end();
                        return;
                    }
                    List<Variant> usable = variants;
                    if (!ready.getValue()) {
                        usable = variants.stream().filter(v -> v.profile().autoCommit()).toList();
                        line("LATENZA-INFO varianti-manuali escluse: il motore non ha transazioni");
                    }
                    plan(usable);
                    round(0);
                }));
    }

    /** Gli scenari delle varianti date, e le informazioni sulla prova. */
    private void plan(List<Variant> variants) {
        List<Scenario> list = new ArrayList<>();
        for (Variant v : variants) {
            for (int prior : PRIOR) {
                list.add(new Scenario("editor", v, prior));
            }
        }
        for (Variant v : variants) {
            // La scheda Dati usa sempre la connessione condivisa: la variante per editor sarebbe un doppione.
            if (!v.perEditor()) {
                for (int prior : PRIOR) {
                    if (prior >= 0) {
                        list.add(new Scenario("dati", v, prior));
                    }
                }
            }
        }
        scenarios = List.copyOf(list);
        line("LATENZA-INFO motore %s", engine);
        line("LATENZA-INFO misure %d", runs);
        line("LATENZA-INFO riscaldamenti %d", warmup);
        line("LATENZA-INFO scenari %d", scenarios.size());
        line("LATENZA-INFO pagina %d", app.settings().pageSize());
        line("LATENZA-INFO righe-misurate %d", MEASURED_ROWS);
        line("LATENZA-INFO jdk %s", System.getProperty("java.runtime.version"));
        line("LATENZA-INFO javafx %s", System.getProperty("javafx.runtime.version", "?"));
    }

    /** Falso se il driver rifiuta di spegnere l'auto-commit: quelle varianti non si possono misurare. */
    private CompletableFuture<Boolean> manualCommit(ConnectionProfile profile) {
        return onFx(() -> app.sessions().connect(profile)).thenCompose(s -> s.setAutoCommit(false)
                .handle((v, e) -> e == null)
                .thenCompose(ok -> ok ? s.setAutoCommit(true).thenApply(v -> true)
                        : CompletableFuture.completedFuture(false)));
    }

    /** Le quattro varianti, salvate nella cartella di prova perché le sessioni le ritrovino. */
    private List<Variant> variants(ConnectionProfile base) throws Exception {
        String password = System.getenv("DEER_CLIENT_TEST_ENGINE_PASSWORD");
        List<Variant> out = new ArrayList<>();
        for (boolean auto : new boolean[] {true, false}) {
            for (ConnectionOptions.EditorConnection ec : List.of(ConnectionOptions.EditorConnection.SHARED,
                    ConnectionOptions.EditorConnection.PER_EDITOR)) {
                String label = (auto ? "auto" : "manuale") + "-"
                        + (ec == ConnectionOptions.EditorConnection.SHARED ? "condivisa" : "per-editor");
                ConnectionProfile p = new ConnectionProfile(base.id() + "-" + label, "Latenza " + label,
                        base.driverId(), base.host(), base.port(), base.database(), base.user(), base.customUrl(),
                        base.properties(), base.environment(), base.folder(), false, auto, false,
                        base.options().withEditorConnection(ec));
                app.connections().save(p);
                if (password != null && !password.isEmpty() && !base.user().isEmpty()) {
                    // Solo nella memoria di questa sessione: mai nell'archivio né su disco.
                    app.credentials().rememberSecret(p.id(), Secret.of(password), false);
                }
                out.add(new Variant(label, p));
            }
        }
        return out;
    }

    /** Crea la tabella delle prove se manca o se ha meno righe del previsto. */
    private CompletableFuture<MetaNode> prepareTable(ConnectionProfile profile) {
        return prepareTable(app, profile);
    }

    /** Crea la tabella delle prove se manca o se ha meno righe del previsto (anche per {@link FasiEsterneSmoke}). */
    static CompletableFuture<MetaNode> prepareTable(AppContext app, ConnectionProfile profile) {
        ExecutionOptions confirmed = ExecutionOptions.DEFAULT.confirm();
        return ensureDriver(app, profile).thenCompose(v -> onFx(() -> app.sessions().connect(profile))).thenCompose(s -> s.execute("SELECT COUNT(*) FROM " + TABLE,
                ExecutionOptions.DEFAULT).handle((r, e) -> {
                    long n = e == null && r instanceof ExecutionResult.Rows rows && !rows.rows().isEmpty()
                            ? ((Number) rows.rows().getFirst().getFirst()).longValue() : -1;
                    return n;
                }).thenCompose(n -> {
                    if (n == TABLE_ROWS) {
                        line("LATENZA-INFO tabella %s già pronta (%d righe)", TABLE, n);
                        return columns(s).thenApply(LatenzaSmoke::node);
                    }
                    return create(s, confirmed);
                }));
    }

    /**
     * Il driver che il plugin scarica su richiesta (MySQL, SQL Server): la
     * prova lo scarica da Maven Central senza la finestra del consenso, come
     * {@code drivers/live-tests}, con la verifica di dimensione e SHA-256 di
     * {@code DriverLibrary}. Chi lancia la prova su quel motore lo ha scelto.
     */
    static CompletableFuture<Void> ensureDriver(AppContext app, ConnectionProfile profile) {
        return CompletableFuture.runAsync(() -> {
            try {
                DatabasePlugin plugin = app.connectionFactory().plugin(profile);
                DriverSource source = plugin.driverSource(profile);
                if (source instanceof DriverSource.Download d && !app.drivers().isReady(source)) {
                    long t = System.nanoTime();
                    app.drivers().download(d.artifact(), n -> { });
                    line("LATENZA-INFO driver %s scaricato in %.0f ms", d.artifact().coordinates(),
                            (System.nanoTime() - t) / 1e6);
                }
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }, app.background());
    }

    /** Il futuro dato da {@code start}, avviato sul thread JavaFX. */
    private static <T> CompletableFuture<T> onFx(java.util.function.Supplier<CompletableFuture<T>> start) {
        CompletableFuture<T> out = new CompletableFuture<>();
        Platform.runLater(() -> start.get().whenComplete((r, e) -> {
            if (e != null) {
                out.completeExceptionally(e);
            } else {
                out.complete(r);
            }
        }));
        return out;
    }

    private static CompletableFuture<MetaNode> create(DatabaseSession s, ExecutionOptions confirmed) {
        long t = System.nanoTime();
        String head = "CREATE TABLE " + TABLE + " (id INTEGER";
        String tail = ", cliente VARCHAR(60), inizio VARCHAR(25), fine VARCHAR(25), stato VARCHAR(12), "
                + "importo DECIMAL(12,2), note VARCHAR(200))";
        return s.execute("DROP TABLE IF EXISTS " + TABLE, confirmed)
                .thenCompose(r -> s.execute(head + " PRIMARY KEY" + tail, confirmed)
                        // Un motore senza chiavi rifiuta la dichiarazione: la prova va avanti senza.
                        .exceptionallyCompose(e -> {
                            line("LATENZA-INFO tabella %s senza chiave primaria: rifiutata dal motore", TABLE);
                            return s.execute(head + tail, confirmed);
                        }))
                .thenCompose(r -> columns(s))
                .thenCompose(columns -> s.insertBatch(node(columns), columns,
                        IntStream.rangeClosed(1, TABLE_ROWS).mapToObj(LatenzaSmoke::row).iterator(), 1000, confirmed)
                        .thenApply(n -> {
                            line("LATENZA-INFO tabella %s creata: %d righe in %.0f ms", TABLE, n,
                                    (System.nanoTime() - t) / 1e6);
                            return node(columns);
                        }));
    }

    /** I nomi delle colonne com'è il database a scriverli. */
    private static CompletableFuture<List<String>> columns(DatabaseSession s) {
        return s.execute("SELECT * FROM " + TABLE + " WHERE 1 = 0", ExecutionOptions.DEFAULT)
                .thenApply(r -> ((ExecutionResult.Rows) r).columns().stream().map(c -> c.label()).toList());
    }

    /** La tabella scritta come le sue colonne: in maiuscolo se il motore ci porta i nomi senza virgolette. */
    private static MetaNode node(List<String> columns) {
        String name = columns.getFirst().equals("ID") ? TABLE.toUpperCase(Locale.ROOT) : TABLE;
        return new MetaNode(MetaKind.TABLE, name, null, null, null, null, "", false);
    }

    /** Una riga deterministica: gli stessi dati su ogni motore. */
    static List<Object> row(int i) {
        String[] stati = {"confermato", "in attesa", "annullato", "svolto"};
        return List.of(i, "Cliente " + (i % 97), String.format(Locale.ROOT, "2026-%02d-%02d %02d:00", 1 + i % 12,
                1 + i % 28, 8 + i % 10), String.format(Locale.ROOT, "2026-%02d-%02d %02d:30", 1 + i % 12,
                1 + i % 28, 8 + i % 10), stati[i % 4], new java.math.BigDecimal(i % 10_000).movePointLeft(2),
                "Nota della riga " + i);
    }

    // ------------------------------------------------------------- giri

    private void round(int r) {
        if (r >= warmup + runs) {
            report();
            return;
        }
        int offset = r % scenarios.size();
        List<Scenario> order = new ArrayList<>(scenarios.subList(offset, scenarios.size()));
        order.addAll(scenarios.subList(0, offset));
        step(order, 0, r >= warmup, () -> {
            line("LATENZA-GIRO %d di %d (%s) dopo %.0f s", r + 1, warmup + runs, r < warmup ? "riscaldamento"
                    : "misura", (System.nanoTime() - started) / 1e9);
            round(r + 1);
        });
    }

    private void step(List<Scenario> order, int i, boolean record, Runnable next) {
        if (!failures.isEmpty()) {
            end();
            return;
        }
        if (i >= order.size()) {
            next.run();
            return;
        }
        Scenario sc = order.get(i);
        Runnable after = () -> step(order, i + 1, record, next);
        if (sc.action().equals("editor")) {
            editorOnce(sc, record, after);
        } else {
            dataOnce(sc, record, after);
        }
    }

    // ------------------------------------------------------------- editor

    /**
     * Le prime {@code rows} righe della tabella in ordine di id, con il limite scritto nel dialetto del
     * motore. Su una riga sola: la prova mette il cursore sulla seconda istruzione contando le righe.
     */
    static String firstRows(DatabasePlugin plugin, MetaNode table, int rows, boolean descending) {
        return plugin.dataQuery(table, "", "id" + (descending ? " DESC" : ""), rows).replace('\n', ' ');
    }

    private String prior(int rows) {
        return firstRows(plugin, table, rows, false);
    }

    private String measured() {
        return firstRows(plugin, table, MEASURED_ROWS, false);
    }

    private void editorOnce(Scenario sc, boolean record, Runnable next) {
        if (sc.prior() < 0) {
            // L'editor appena aperto: nessun risultato prima, e con la connessione per editor nessuna sessione.
            openEditor.accept(sc.variant().profile(), measured() + ";");
            SqlEditorTab tab = selectedEditor();
            if (tab == null) {
                failures.add(sc.name() + ": editor non aperto");
                end();
                return;
            }
            tab.code().moveTo(0);
            later(SETTLE_MS * 2, () -> fireRun(sc, tab, record, () -> {
                close(tab);
                later(SETTLE_MS, next);
            }));
            return;
        }
        SqlEditorTab tab = editors.get(sc.variant().label());
        boolean fresh = tab == null;
        if (fresh) {
            openEditor.accept(sc.variant().profile(), "");
            tab = selectedEditor();
            if (tab == null) {
                failures.add(sc.name() + ": editor non aperto");
                end();
                return;
            }
            editors.put(sc.variant().label(), tab);
        }
        SqlEditorTab editor = tab;
        String text = prior(sc.prior()) + ";\n" + measured() + ";";
        boolean changed = !editor.code().getText().equals(text);
        boolean selected = editor.isSelected();
        if (changed) {
            editor.code().replaceText(text);
        }
        if (!selected) {
            editor.getTabPane().getSelectionModel().select(editor);
        }
        // Dopo un cambio di testo o di scheda: evidenziazione e analisi finiscono prima della misura.
        later(changed || !selected ? SETTLE_MS * 3 : 0, () -> {
            editor.code().moveTo(0);
            long before = lastId();
            editor.runCurrent();
            await(before, sc.name() + " (query precedente)", prior -> later(SETTLE_MS, () -> {
                editor.code().moveTo(text.indexOf('\n') + 1);
                fireRun(sc, editor, record, () -> later(SETTLE_MS, next));
            }));
        });
    }

    /**
     * Esegui (Ctrl+Invio, Cmd+Invio su macOS: la scorciatoia è SHORTCUT) sull'editor,
     * con un evento di tastiera che passa dalla scena come quello vero.
     */
    private void fireRun(Scenario sc, SqlEditorTab tab, boolean record, Runnable next) {
        String text = tab.code().getText();
        long before = lastId();
        long t0 = System.nanoTime();
        Event.fireEvent(tab.code(), new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ENTER, false, !MAC, false,
                MAC));
        Event.fireEvent(tab.code(), new KeyEvent(KeyEvent.KEY_RELEASED, "", "", KeyCode.ENTER, false, !MAC, false,
                MAC));
        if (!tab.code().getText().equals(text)) {
            failures.add(sc.name() + ": Ctrl+Invio ha cambiato il testo invece di eseguire");
            end();
            return;
        }
        await(before, sc.name(), e -> {
            if (record) {
                record(sc, e, t0, FasiSmoke.EDITOR);
            }
            next.run();
        });
    }

    private SqlEditorTab selectedEditor() {
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            for (Tab t : ((TabPane) n).getTabs()) {
                if (t instanceof SqlEditorTab e && e.isSelected()) {
                    return e;
                }
            }
        }
        return null;
    }

    /** Chiude la scheda come il pulsante ×: la sessione dell'editor si chiude con lei. */
    private void close(Tab tab) {
        if (tab.getTabPane() != null) {
            tab.getTabPane().getTabs().remove(tab);
        }
        if (tab.getOnClosed() != null) {
            tab.getOnClosed().handle(new Event(tab, tab, Tab.CLOSED_EVENT));
        }
    }

    // ------------------------------------------------------------- scheda Dati

    private void dataOnce(Scenario sc, boolean record, Runnable next) {
        ObjectEditorTab tab = dataTabs.get(sc.variant().label());
        if (tab == null) {
            long before = lastId();
            openData.accept(sc.variant().profile(), table);
            ObjectEditorTab opened = selectedData();
            if (opened == null) {
                failures.add(sc.name() + ": scheda Dati non aperta");
                end();
                return;
            }
            dataTabs.put(sc.variant().label(), opened);
            // La prima lettura parte da sola all'apertura.
            await(before, sc.name() + " (apertura)", e -> later(SETTLE_MS * 2, () -> dataOnce(sc, record, next)));
            return;
        }
        Controls c = controls(tab);
        if (c == null) {
            failures.add(sc.name() + ": filtro o «" + I18n.t("object.applyFilter") + "» non trovati");
            end();
            return;
        }
        boolean selected = tab.isSelected();
        if (!selected) {
            tab.getTabPane().getSelectionModel().select(tab);
        }
        later(selected ? 0 : SETTLE_MS * 3, () -> {
            c.where().setText("id <= " + sc.prior());
            long before = lastId();
            c.apply().fire();
            await(before, sc.name() + " (filtro precedente)", prior -> later(SETTLE_MS, () -> {
                c.where().setText("id <= " + MEASURED_ROWS);
                long before2 = lastId();
                long t0 = System.nanoTime();
                c.apply().fire();
                await(before2, sc.name(), e -> {
                    if (record) {
                        // Con la chiave primaria nota la scheda legge per chiave: il cursore aperto
                        // non si chiude e «cursore chiuso» non c'è.
                        record(sc, e, t0, e.has(Phase.CURSOR_CLOSED) ? FasiSmoke.DATA : FasiSmoke.DATA_BY_KEY);
                    }
                    later(SETTLE_MS, next);
                });
            }));
        });
    }

    record Controls(TextField where, Button apply) {}

    /** Il campo WHERE e il pulsante «Applica» della barra del filtro. */
    private static Controls controls(ObjectEditorTab tab) {
        String applyText = I18n.t("object.applyFilter");
        for (Node n : tab.getContent().lookupAll(".tool-bar")) {
            ToolBar bar = (ToolBar) n;
            Button apply = null;
            TextField where = null;
            for (Node item : bar.getItems()) {
                if (item instanceof Button b && applyText.equals(b.getText())) {
                    apply = b;
                }
                if (where == null && item instanceof TextField f) {
                    where = f;
                }
            }
            if (apply != null && where != null) {
                return new Controls(where, apply);
            }
        }
        return null;
    }

    private ObjectEditorTab selectedData() {
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            for (Tab t : ((TabPane) n).getTabs()) {
                if (t instanceof ObjectEditorTab o && o.isSelected()) {
                    return o;
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------- attese e tratti

    private static long lastId() {
        return PerfTrace.recent(Duration.ofMinutes(30)).stream().mapToLong(PerfTrace.Execution::id).max()
                .orElse(0);
    }

    /**
     * Aspetta, da un thread a parte che non tocca la scena, la prima
     * esecuzione cominciata dopo {@code before} che arriva a «disegnato»
     * (o che fallisce), poi torna sul thread JavaFX.
     */
    private void await(long before, String what, Consumer<PerfTrace.Execution> then) {
        long deadline = System.nanoTime() + TIMEOUT_NS;
        Runnable[] poll = new Runnable[1];
        poll[0] = () -> {
            PerfTrace.Execution found = null;
            for (PerfTrace.Execution e : PerfTrace.recent(Duration.ofMinutes(30))) {
                if (e.id() > before && (e.has(Phase.DRAWN) || e.has(Phase.FAILED))) {
                    found = e;
                    break;
                }
            }
            if (found != null) {
                PerfTrace.Execution done = found;
                Platform.runLater(() -> {
                    if (done.has(Phase.FAILED)) {
                        failures.add(what + ": l'esecuzione è fallita");
                        end();
                    } else {
                        then.accept(done);
                    }
                });
            } else if (System.nanoTime() > deadline) {
                Platform.runLater(() -> {
                    failures.add(what + ": nessuna esecuzione arrivata a «interattiva» in 60 s");
                    end();
                });
            } else {
                poller.schedule(poll[0], 2, TimeUnit.MILLISECONDS);
            }
        };
        poller.schedule(poll[0], 2, TimeUnit.MILLISECONDS);
    }

    /** Una pausa che non usa i temporizzatori di JavaFX: non aggiunge pulse alla scena. */
    private void later(long ms, Runnable r) {
        if (ms <= 0) {
            r.run();
            return;
        }
        poller.schedule(() -> Platform.runLater(r), ms, TimeUnit.MILLISECONDS);
    }

    /** I tratti di una misura; fallisce se manca una fase. */
    void record(Scenario sc, PerfTrace.Execution e, long t0, List<Phase> expected) {
        if (!e.phases().equals(expected)) {
            failures.add(sc.name() + ": fasi " + e.phases() + ", attese " + expected);
            return;
        }
        Map<String, Double> v = segments(e, t0);
        Map<String, List<Double>> mine = samples.computeIfAbsent(sc.name(), k -> new LinkedHashMap<>());
        for (var entry : v.entrySet()) {
            mine.computeIfAbsent(entry.getKey(), k -> new ArrayList<>()).add(entry.getValue());
            line("LATENZA %s %s %.4f", sc.name(), entry.getKey(), entry.getValue());
        }
    }

    /**
     * I tratti in ms. {@code t0} è il {@link System#nanoTime()} preso subito
     * prima dell'evento: «ingresso» è il tempo dall'evento alla fase input.
     */
    static Map<String, Double> segments(PerfTrace.Execution e, long t0) {
        long input = e.offset(Phase.INPUT);
        long queued = e.offset(Phase.QUEUED);
        long dequeued = e.offset(Phase.DEQUEUED);
        long connected = e.offset(Phase.CONNECTED);
        // La lettura per chiave della scheda Dati non chiude il cursore: il tratto vale 0.
        long closed = e.has(Phase.CURSOR_CLOSED) ? e.offset(Phase.CURSOR_CLOSED) : connected;
        long sent = e.offset(Phase.SENT);
        long executed = e.offset(Phase.EXECUTED);
        long metadata = e.has(Phase.RESULT_METADATA) ? e.offset(Phase.RESULT_METADATA) : executed;
        long pageRead = e.offset(Phase.PAGE_READ);
        long fx = e.offset(Phase.FX_RETURN);
        long frame = e.offset(Phase.FIRST_FRAME);
        long interactive = e.offset(Phase.INTERACTIVE);
        long conversion = e.steps().stream().filter(s -> s.phase() == Phase.CONVERSION)
                .mapToLong(PerfTrace.Execution.Step::value).sum();
        double ingresso = ms(e.originNanos() + input - t0);
        Map<String, Double> out = new LinkedHashMap<>();
        out.put("ingresso", ingresso);
        out.put("preparazione", ms(queued - input));
        out.put("coda", ms(dequeued - queued));
        out.put("cursore_precedente", ms(closed - connected));
        out.put("prima_dell_invio", ms(sent - input));
        out.put("database", ms(executed - sent));
        out.put("metadati", ms(metadata - executed));
        out.put("driver", ms(pageRead - metadata - conversion));
        out.put("conversione", ms(conversion));
        out.put("ritorno_fx", ms(fx - pageRead));
        out.put("rendering", ms(frame - fx));
        out.put("interattiva", ms(interactive - frame));
        out.put("totale", ingresso + ms(interactive - input));
        out.put("gruppo_client", ingresso + ms(sent - input) + ms(conversion) + ms(fx - pageRead));
        out.put("gruppo_driver", ms(pageRead - executed - conversion));
        out.put("gruppo_database", ms(executed - sent));
        out.put("gruppo_rendering", ms(interactive - fx));
        return out;
    }

    private static double ms(long nanos) {
        return nanos / 1e6;
    }

    // ------------------------------------------------------------- fine

    private void report() {
        line("LATENZA-INFO durata-s %.0f", (System.nanoTime() - started) / 1e9);
        for (var sc : samples.entrySet()) {
            List<Double> before = sc.getValue().get("prima_dell_invio");
            List<Double> total = sc.getValue().get("totale");
            line("LATENZA-RIEPILOGO %s n=%d mediana-prima-dell-invio=%.2f ms mediana-totale=%.2f ms", sc.getKey(),
                    before.size(), median(before), median(total));
            if (before.size() != runs) {
                failures.add(sc.getKey() + ": " + before.size() + " misure invece di " + runs);
            }
            // Con una griglia precedente di 200 righe (la pagina piena che lasciava il
            // cursore aperto) il tratto prima dell'invio resta sotto una soglia larga.
            if (sc.getKey().endsWith("/200") && !before.isEmpty() && median(before) > DISPATCH_LIMIT_MS) {
                failures.add(String.format(Locale.ROOT, "%s: mediana prima dell'invio %.1f ms, oltre %.0f ms",
                        sc.getKey(), median(before), DISPATCH_LIMIT_MS));
            }
        }
        if (samples.size() != scenarios.size()) {
            failures.add(samples.size() + " scenari misurati su " + scenarios.size());
        }
        // Le schede si chiudono prima della finestra: nessuna transazione resta aperta.
        editors.values().forEach(this::close);
        dataTabs.values().forEach(this::close);
        later(SETTLE_MS, this::end);
    }

    static double median(List<Double> values) {
        double[] v = values.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        if (v.length == 0) {
            return Double.NaN;
        }
        return v.length % 2 == 1 ? v[v.length / 2] : (v[v.length / 2 - 1] + v[v.length / 2]) / 2;
    }

    private static void line(String format, Object... args) {
        System.out.println(String.format(Locale.ROOT, format, args));
    }

    private boolean ended;

    private void end() {
        if (ended) {
            return;
        }
        ended = true;
        PerfTrace.setMode(PerfTrace.Mode.OFF);
        poller.shutdownNow();
        failures.forEach(f -> System.out.println("LATENZA fallito: " + f));
        finish.accept(failures.isEmpty());
    }
}
