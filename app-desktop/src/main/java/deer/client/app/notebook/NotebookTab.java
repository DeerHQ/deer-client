package deer.client.app.notebook;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.UnsavedTabs;
import deer.client.app.SessionManager;
import deer.client.app.features.QueryLogEntry;
import deer.client.app.grid.SqlLiterals;
import deer.client.app.save.DocumentSaving;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.core.ConnectionProfile;
import deer.client.core.ExplainedArgumentException;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.ScriptRunner;
import deer.client.sql.SqlClassifier;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import java.io.File;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.SpinnerValueFactory;
import javafx.scene.control.Tab;
import javafx.scene.control.TextField;
import javafx.scene.control.ToolBar;
import javafx.scene.control.Tooltip;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import org.slf4j.LoggerFactory;

/**
 * Un notebook SQL in una scheda: celle SQL, di testo Markdown e di
 * grafico, una sotto l'altra. Ogni cella SQL sceglie la sua connessione;
 * «Esegui tutto» e «Esegui da qui» le eseguono in ordine e si fermano al
 * primo errore, salvo «Continua dopo un errore». Le celle si leggono a
 * vicenda con le variabili {@code ${cella.colonna}} ({@link NotebookVariables}).
 *
 * <p>Aprire un notebook non esegue niente: si vedono i risultati salvati
 * nel file, con la loro data. Un'istruzione che modifica il database si
 * mostra e si esegue solo dopo la conferma. Ogni connessione del notebook è
 * quella che avrebbe un editor SQL ({@link SessionManager#connectEditor}):
 * condivisa o propria, come dicono le preferenze.
 */
public final class NotebookTab extends Tab implements UnsavedTabs.Item, CellView.Host {
    /** Righe lette al più da una cella, per contarle: quelle salvate sono di meno. */
    static final int READ_LIMIT = 1_000;
    /** Righe per viaggio al server. */
    private static final int PAGE = 500;

    private final AppContext app;
    private final Consumer<Path> onSaved;
    private final ConnectionProfile defaultProfile;
    private final TextField title = new TextField();
    private final VBox cells = new VBox(14);
    private final ScrollPane scroll = new ScrollPane(cells);
    private final Label status = new Label();
    private final CheckBox continueOnError = new CheckBox(I18n.t("notebook.continueOnError"));
    private final Spinner<Integer> savedRows = new Spinner<>(new SpinnerValueFactory.IntegerSpinnerValueFactory(0,
            Notebook.MAX_SAVED_ROWS, Notebook.DEFAULT_SAVED_ROWS, 50));
    private final Button runAll = Icons.with(new Button(I18n.t("notebook.runAll")), Icon.RUN_SCRIPT);
    private final Button runFrom = Icons.with(new Button(I18n.t("notebook.runFrom")), Icon.RUN);
    private final Button stop = Icons.only(new Button(), Icon.STOP, I18n.t("notebook.stop"));
    private final Map<String, SessionManager.EditorOwner> owners = new HashMap<>();
    /** La prima riga vera dell'ultima esecuzione di ogni cella, per identificativo: in memoria, mai su disco. */
    private final Map<String, NotebookVariables.FirstRow> live = new HashMap<>();
    private Path file;
    private Runnable onEdited = () -> {};
    private boolean dirty;
    /** Cresce a ogni modifica: una scrittura finita dice «salvato» solo se non ce ne sono state dopo. */
    private long version;
    /** L'ultimo salvataggio chiesto e la versione che porta. */
    private CompletableFuture<Boolean> lastSave;
    private long lastSaveVersion;
    private final NotebookSaving writer = new NotebookSaving();
    private final DocumentSaving<NotebookSaving.Snapshot> saving;

    private final DocumentSaving<NotebookExport.Job> exporting;
    private boolean loading;
    private boolean running;
    private boolean stopRequested;
    private DatabaseSession current;
    private CellView selected;
    private int executions;

    /**
     * @param notebook il notebook da mostrare
     * @param file il file da cui viene, {@code null} per uno nuovo
     * @param defaultProfile la connessione delle celle SQL nuove, se c'è
     * @param onSaved chiamato dopo ogni salvataggio, col file (per i recenti)
     */
    public NotebookTab(AppContext app, Notebook notebook, Path file, ConnectionProfile defaultProfile,
            Consumer<Path> onSaved) {
        this.app = app;
        this.file = file;
        this.defaultProfile = defaultProfile;
        this.onSaved = onSaved == null ? p -> {} : onSaved;
        this.saving = new DocumentSaving<>(app.writes(), javafx.application.Platform::runLater, writer);
        this.exporting = NotebookExport.exporting(app.writes(), javafx.application.Platform::runLater);
        setGraphic(Icons.get(Icon.RECORD));
        BorderPane root = new BorderPane();
        root.getStyleClass().add("notebook");
        String css = NotebookTab.class.getResource("/deer/client/app/notebook.css") == null ? null
                : NotebookTab.class.getResource("/deer/client/app/notebook.css").toExternalForm();
        if (css != null) {
            root.getStylesheets().add(css);
        }
        title.getStyleClass().add("nb-title");
        title.setPromptText(I18n.t("notebook.titlePrompt"));
        A11y.name(title, I18n.t("notebook.title"));
        title.textProperty().addListener((o, a, b) -> {
            changed();
            if (!loading && file == null) {
                // Senza file la linguetta porta il titolo: lo segue a ogni modifica, non solo alla prima.
                updateTitle();
            }
        });
        cells.getStyleClass().add("nb-cells");
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("nb-scroll");
        VBox page = new VBox(10, title, cells);
        page.getStyleClass().add("nb-page");
        scroll.setContent(page);
        root.setTop(toolbar());
        root.setCenter(scroll);
        status.getStyleClass().addAll("muted", "nb-status");
        status.setMaxWidth(Double.MAX_VALUE);
        root.setBottom(status);
        deer.client.app.admin.ProtectedRead.source(root, () -> profiles().toArray(deer.client.core.ConnectionProfile[]::new));
        setContent(root);
        load(notebook);
        setOnCloseRequest(e -> {
            if (!canClose()) {
                e.consume();
            }
        });
        setOnClosed(e -> owners.values().forEach(o -> app.sessions().releaseEditor(o)));
        status.setText(I18n.t("notebook.status.opened"));
    }

    private ToolBar toolbar() {
        runAll.getStyleClass().add("accent");
        runAll.setOnAction(e -> runAll());
        runAll.setTooltip(new Tooltip(I18n.t("notebook.runAllTip")));
        runFrom.setOnAction(e -> runFromSelected());
        runFrom.setTooltip(new Tooltip(I18n.t("notebook.runFromTip")));
        stop.setOnAction(e -> stop());
        stop.setDisable(true);
        MenuButton add = Icons.with(new MenuButton(I18n.t("notebook.add")), Icon.ADD);
        MenuItem addSql = new MenuItem(I18n.t("notebook.add.sql"));
        addSql.setOnAction(e -> addCell(Notebook.Kind.SQL));
        MenuItem addText = new MenuItem(I18n.t("notebook.add.markdown"));
        addText.setOnAction(e -> addCell(Notebook.Kind.MARKDOWN));
        MenuItem addChart = new MenuItem(I18n.t("notebook.add.chart"));
        addChart.setOnAction(e -> addCell(Notebook.Kind.CHART));
        add.getItems().addAll(addSql, addText, addChart);
        Button save = Icons.only(new Button(), Icon.SAVE, I18n.t("notebook.save"));
        save.setOnAction(e -> save(false));
        MenuButton export = Icons.with(new MenuButton(I18n.t("notebook.export")), Icon.EXPORT);
        MenuItem html = new MenuItem(I18n.t("notebook.export.html"));
        html.setOnAction(e -> chooseExport(false));
        MenuItem pdf = new MenuItem(I18n.t("notebook.export.pdf"));
        pdf.setOnAction(e -> chooseExport(true));
        MenuItem saveAs = new MenuItem(I18n.t("notebook.saveAs"));
        saveAs.setOnAction(e -> save(true));
        export.getItems().addAll(html, pdf);
        continueOnError.setTooltip(new Tooltip(I18n.t("notebook.continueOnErrorTip")));
        continueOnError.selectedProperty().addListener((o, a, b) -> changed());
        savedRows.setEditable(true);
        savedRows.setPrefWidth(90);
        A11y.name(savedRows, I18n.t("notebook.savedRows"));
        savedRows.setTooltip(new Tooltip(I18n.t("notebook.savedRowsTip")));
        savedRows.valueProperty().addListener((o, a, b) -> {
            sqlViews().forEach(CellView.Sql::showSummary);
            changed();
        });
        Label rowsLabel = new Label(I18n.t("notebook.savedRows"));
        A11y.labelled(rowsLabel, savedRows);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        MenuButton more = Icons.only(new MenuButton(), Icon.MORE, I18n.t("notebook.more"));
        more.getItems().add(saveAs);
        ToolBar bar = new ToolBar(runAll, runFrom, stop, new javafx.scene.control.Separator(), add, save, export,
                more, spacer, continueOnError, new javafx.scene.control.Separator(), rowsLabel, savedRows);
        bar.getStyleClass().add("nb-toolbar");
        return bar;
    }

    // ------------------------------------------------------------ modello

    private void load(Notebook nb) {
        loading = true;
        try {
            title.setText(nb.title());
            continueOnError.setSelected(nb.settings().continueOnError());
            savedRows.getValueFactory().setValue(nb.settings().savedRows());
            cells.getChildren().clear();
            for (Notebook.Cell c : nb.cells()) {
                cells.getChildren().add(view(c));
            }
            refreshCharts();
        } finally {
            loading = false;
        }
        dirty = false;
        updateTitle();
    }

    private CellView view(Notebook.Cell c) {
        return switch (c.kind()) {
            case SQL -> new CellView.Sql(app, this, c);
            case MARKDOWN -> new CellView.Markdown(this, c);
            case CHART -> new CellView.Chart(app, this, c);
        };
    }

    /** Il notebook com'è adesso a schermo. */
    public Notebook notebook() {
        List<Notebook.Cell> out = new ArrayList<>();
        for (CellView v : views()) {
            out.add(v.toCell());
        }
        return NotebookFile.normalize(new Notebook(Notebook.FORMAT, title.getText(), new Notebook.Settings(
                savedRows(), continueOnError.isSelected()), out));
    }

    List<CellView> views() {
        List<CellView> out = new ArrayList<>();
        cells.getChildren().forEach(n -> {
            if (n instanceof CellView v) {
                out.add(v);
            }
        });
        return out;
    }

    private List<CellView.Sql> sqlViews() {
        return views().stream().filter(CellView.Sql.class::isInstance).map(CellView.Sql.class::cast).toList();
    }

    /** Aggiunge una cella sotto quella scelta (o in fondo) e la restituisce. */
    CellView addCell(Notebook.Kind kind) {
        String id = NotebookFile.newId(new java.util.HashSet<>(views().stream().map(v -> v.id).toList()));
        Notebook.Cell cell = switch (kind) {
            case SQL -> new Notebook.Cell(id, kind, Notebook.freeLabel(sqlLabels()), defaultConnection(), "", null,
                    null);
            case MARKDOWN -> new Notebook.Cell(id, kind, null, null, "", null, null);
            case CHART -> new Notebook.Cell(id, kind, null, null, null, new Notebook.ChartSpec(lastSqlLabel(), null,
                    null, null, null), null);
        };
        CellView v = view(cell);
        int at = selected == null ? cells.getChildren().size() : cells.getChildren().indexOf(selected) + 1;
        cells.getChildren().add(Math.max(0, Math.min(at, cells.getChildren().size())), v);
        select(v);
        refreshCharts();
        changed();
        javafx.application.Platform.runLater(() -> {
            v.requestFocus();
            scroll.layout();
            double y = v.getBoundsInParent().getMinY();
            double h = cells.getHeight() - scroll.getViewportBounds().getHeight();
            if (h > 0) {
                scroll.setVvalue(Math.min(1, y / h));
            }
        });
        return v;
    }

    /** La connessione della cella scelta; senza, quella dell'ultima cella SQL che ne ha una, o del notebook. */
    public Optional<ConnectionProfile> profile() {
        return Optional.ofNullable(selected instanceof CellView.Sql s ? s.connection
                .getValue() : null).or(() -> sqlViews().stream().map(s -> s.connection.getValue())
                .filter(java.util.Objects::nonNull).reduce((a, b) -> b)).or(() -> Optional.ofNullable(defaultProfile));
    }

    private Notebook.ConnectionRef defaultConnection() {
        return profile().map(x -> new Notebook.ConnectionRef(x.id(), x.name())).orElse(null);
    }

    private String lastSqlLabel() {
        List<String> labels = sqlLabels();
        return labels.isEmpty() ? null : labels.getLast();
    }

    // ------------------------------------------------------------ Host

    @Override
    public int savedRows() {
        return savedRows.getValue() == null ? Notebook.DEFAULT_SAVED_ROWS : savedRows.getValue();
    }

    @Override
    public boolean outdated(String label) {
        return sqlViews().stream().anyMatch(s -> s.label().equalsIgnoreCase(label) && s.outdated());
    }

    @Override
    public void outdatedChanged() {
        for (CellView v : views()) {
            if (v instanceof CellView.Chart c) {
                c.showOutdated();
            }
        }
    }

    @Override
    public void changed() {
        if (loading) {
            return;
        }
        version++;
        if (!dirty) {
            dirty = true;
            updateTitle();
        }
        onEdited.run();
    }

    /** Che cosa fare a ogni modifica, sul thread JavaFX: arriva a ogni tasto. */
    public void setOnEdited(Runnable handler) {
        onEdited = handler;
    }

    @Override
    public void select(CellView cell) {
        if (selected == cell) {
            return;
        }
        if (selected != null) {
            selected.getStyleClass().remove("nb-selected");
        }
        selected = cell;
        if (cell != null) {
            cell.getStyleClass().add("nb-selected");
        }
    }

    @Override
    public void move(CellView cell, int delta) {
        int i = cells.getChildren().indexOf(cell);
        int j = i + delta;
        if (i < 0 || j < 0 || j >= cells.getChildren().size()) {
            return;
        }
        cells.getChildren().remove(cell);
        cells.getChildren().add(j, cell);
        changed();
    }

    @Override
    public void remove(CellView cell) {
        if (!cellIsEmpty(cell) && !Fx.confirm(I18n.t("notebook.cell.delete"), I18n.t("notebook.cell.deleteConfirm",
                cell.describe()))) {
            return;
        }
        cells.getChildren().remove(cell);
        if (selected == cell) {
            selected = null;
        }
        live.remove(cell.id);
        refreshCharts();
        changed();
    }

    private static boolean cellIsEmpty(CellView cell) {
        return switch (cell) {
            case CellView.Sql s -> s.editor.text().isBlank() && s.result() == null;
            case CellView.Markdown m -> m.source.getText().isBlank();
            case CellView.Chart c -> false;
        };
    }

    @Override
    public void run(CellView.Sql cell) {
        if (running) {
            return;
        }
        runSequence(List.of(cell), true);
    }

    @Override
    public void connectionChanged(CellView.Sql cell) {
        setResult(cell, null, null);
    }

    @Override
    public void sqlRenamed(String before, String after) {
        for (CellView v : views()) {
            if (v instanceof CellView.Chart chart) {
                chart.sourceRenamed(before, after);
            }
        }
    }

    @Override
    public List<ConnectionProfile> profiles() {
        return app.connections().all();
    }

    @Override
    public List<String> sqlLabels() {
        return sqlViews().stream().map(CellView.Sql::label).toList();
    }

    @Override
    public Optional<Notebook.Result> resultOf(String label) {
        return sqlViews().stream().filter(s -> s.label().equalsIgnoreCase(label)).findFirst()
                .map(CellView.Sql::result);
    }

    @Override
    public void openLink(String url) {
        app.background().execute(() -> {
            try {
                app.platform().desktop().browse(URI.create(url));
            } catch (Exception e) {
                Fx.later(() -> status.setText(Fx.message(e)));
            }
        });
    }

    private void refreshCharts() {
        for (CellView v : views()) {
            if (v instanceof CellView.Chart c) {
                c.refreshSources();
            }
        }
        for (CellView v : views()) {
            if (v instanceof CellView.Chart c) {
                c.refresh();
            }
        }
    }

    // ------------------------------------------------------------ esecuzione

    /** Esegue tutte le celle SQL, in ordine. */
    public void runAll() {
        runSequence(sqlViews(), continueOnError.isSelected());
    }

    /** Esegue dalla cella scelta in giù; senza scelta, tutto. */
    public void runFromSelected() {
        int from = selected == null ? 0 : cells.getChildren().indexOf(selected);
        List<CellView.Sql> todo = new ArrayList<>();
        List<CellView> all = views();
        for (int i = Math.max(0, from); i < all.size(); i++) {
            if (all.get(i) instanceof CellView.Sql s) {
                todo.add(s);
            }
        }
        runSequence(todo, continueOnError.isSelected());
    }

    /** Ferma l'esecuzione: l'istruzione in corso si annulla, le celle dopo non partono. */
    public void stop() {
        stopRequested = true;
        DatabaseSession s = current;
        if (s != null) {
            s.cancel();
        }
    }

    /** Vero mentre le celle si eseguono. */
    public boolean isRunning() {
        return running;
    }

    /** Quante celle sono state eseguite da quando la scheda è aperta: zero all'apertura. */
    public int executions() {
        return executions;
    }

    private void runSequence(List<CellView.Sql> todo, boolean keepGoing) {
        if (running || todo.isEmpty()) {
            if (todo.isEmpty()) {
                status.setText(I18n.t("notebook.status.nothing"));
            }
            return;
        }
        running = true;
        stopRequested = false;
        runAll.setDisable(true);
        runFrom.setDisable(true);
        stop.setDisable(false);
        next(todo, 0, keepGoing, 0, 0);
    }

    private void next(List<CellView.Sql> todo, int index, boolean keepGoing, int ok, int failed) {
        if (index >= todo.size() || stopRequested) {
            finish(ok, failed, stopRequested && index < todo.size());
            return;
        }
        CellView.Sql cell = todo.get(index);
        status.setText(I18n.t("notebook.status.running", cell.label(), index + 1, todo.size()));
        Fx.on(runCell(cell), success -> {
            if (!success && !keepGoing) {
                finish(ok, failed + 1, index + 1 < todo.size());
                return;
            }
            next(todo, index + 1, keepGoing, ok + (success ? 1 : 0), failed + (success ? 0 : 1));
        }, e -> finish(ok, failed + 1, true));
    }

    private void finish(int ok, int failed, boolean stopped) {
        running = false;
        current = null;
        runAll.setDisable(false);
        runFrom.setDisable(false);
        stop.setDisable(true);
        status.setText(stopped ? I18n.t("notebook.status.stopped", ok, failed)
                : I18n.t("notebook.status.done", ok, failed));
    }

    /**
     * Esegue una cella: variabili, conferma delle modifiche, istruzioni in
     * ordine sulla connessione della cella; il risultato dell'ultima che dà
     * righe resta nella cella. Il futuro dice se è andata bene.
     */
    private CompletableFuture<Boolean> runCell(CellView.Sql cell) {
        Instant now = Instant.now();
        Optional<ConnectionProfile> profile = cell.profile();
        if (profile.isEmpty()) {
            return failed(cell, I18n.t("notebook.error.noConnection"), now);
        }
        SqlFlavor flavor = app.plugins().byId(profile.get().driverId()).map(DatabasePlugin::flavor)
                .orElse(SqlFlavor.STANDARD);
        List<String> statements;
        String text = cell.editor.text();
        try {
            String sql = NotebookVariables.substitute(text, cell.label(), this::firstRow, app.plugins()
                    .byId(profile.get().driverId()).map(SqlLiterals.Dialect::of).orElse(SqlLiterals.Dialect.STANDARD),
                    flavor);
            statements = ScriptRunner.statements(sql, flavor);
        } catch (NotebookVariables.VariableException | ExplainedArgumentException e) {
            return failed(cell, Fx.message(e), now);
        }
        if (statements.isEmpty()) {
            return failed(cell, I18n.t("notebook.error.empty"), now);
        }
        // Nella cronologia va il testo della cella: al posto di una variabile non si scrive il valore letto dai dati.
        List<String> written = split(text, flavor);
        List<String> recorded = written.size() == statements.size() ? written
                : java.util.Collections.nCopies(statements.size(), text.strip());
        boolean modifies = statements.stream().anyMatch(s -> SqlClassifier.classify(s, flavor).modifies());
        ExecutionOptions options = new ExecutionOptions(PAGE, PAGE, false);
        if (modifies) {
            // Un'istruzione che modifica si mostra e si esegue solo se l'utente dice sì.
            if (!Fx.confirm(I18n.t("notebook.confirm.title"), I18n.t("notebook.confirm.text", cell.label(),
                    profile.get().name(), String.join(";\n", statements)))) {
                return failed(cell, I18n.t("notebook.error.notConfirmed"), now);
            }
            options = options.confirm();
        }
        executions++;
        cell.running(true);
        ConnectionProfile p = profile.get();
        SessionManager.EditorOwner owner = owners.computeIfAbsent(p.id(), k -> this::getText);
        ExecutionOptions opts = options;
        CompletableFuture<Outcome> work = app.sessions().connectEditor(owner, p).thenCompose(s -> {
            current = s;
            cell.editor.connectionChanged();
            return execute(s, statements, recorded, 0, opts, null);
        });
        CompletableFuture<Boolean> out = new CompletableFuture<>();
        Fx.on(work, outcome -> {
            Notebook.Result r;
            NotebookVariables.FirstRow first = null;
            if (outcome.rows() != null) {
                List<ColumnInfo> cols = outcome.rows().columns();
                r = NotebookResults.rows(cols, outcome.data(), outcome.more(), NotebookResults.mask(p, cols),
                        now);
                if (!outcome.data().isEmpty()) {
                    first = new NotebookVariables.FirstRow(cols.stream().map(ColumnInfo::label).toList(),
                            cols.stream().map(ColumnInfo::jdbcType).toList(), outcome.data().getFirst(), Set.of());
                }
            } else {
                r = NotebookResults.update(outcome.updated(), now);
            }
            // Il testo di quando è partita: intanto l'utente può averlo cambiato.
            finishCell(cell, p, r.ranBy(text), first);
            out.complete(true);
        }, e -> {
            finishCell(cell, p, NotebookResults.error(Fx.message(e), now).ranBy(text), null);
            out.complete(false);
        });
        return out;
    }

    /** L'esito di una cella: le righe dell'ultima query, o le righe toccate. */
    private record Outcome(ExecutionResult.Rows rows, List<List<Object>> data, boolean more, long updated) {}

    private static List<String> split(String sql, SqlFlavor flavor) {
        return new SqlScriptSplitter(flavor).split(sql).stream().map(SqlStatement::text).filter(s -> !s.isBlank())
                .toList();
    }

    /** @param recorded il testo di ogni istruzione per il log e la cronologia */
    private CompletableFuture<Outcome> execute(DatabaseSession s, List<String> statements, List<String> recorded,
            int index, ExecutionOptions options, Outcome last) {
        if (index >= statements.size()) {
            return CompletableFuture.completedFuture(last == null ? new Outcome(null, List.of(), false, 0) : last);
        }
        long start = System.nanoTime();
        return s.execute(statements.get(index), options).whenComplete((result, e) -> record(app, s.profile(),
                recorded.get(index), Duration.ofNanos(System.nanoTime() - start), result, e)).thenCompose(result -> {
            if (result instanceof ExecutionResult.Rows rows) {
                List<List<Object>> data = new ArrayList<>(rows.rows());
                return readMore(s, rows, data, rows.hasMore()).thenCompose(o -> execute(s, statements, recorded, index + 1,
                        options, o));
            }
            long count = result instanceof ExecutionResult.Update u ? u.count() : 0;
            Outcome o = last != null && last.rows() != null ? last : new Outcome(null, List.of(), false,
                    (last == null ? 0 : last.updated()) + Math.max(0, count));
            return execute(s, statements, recorded, index + 1, options, o);
        });
    }

    /** Un'istruzione eseguita va nel log delle query e nella cronologia, come dall'editor. */
    private static void record(AppContext app, ConnectionProfile p, String sql, Duration took, ExecutionResult result,
            Throwable error) {
        long rows = result instanceof ExecutionResult.Rows r ? r.rows().size()
                : result instanceof ExecutionResult.Update u ? u.count() : -1;
        String message = error == null ? null : Fx.message(error);
        QueryLogEntry entry = error == null ? QueryLogEntry.ok(Instant.now(), p.name(), sql, took, rows)
                : QueryLogEntry.failed(Instant.now(), p.name(), sql, took, message);
        Fx.later(() -> app.queryExecuted(entry));
        app.history().ifPresent(h -> app.background().execute(() -> {
            try {
                h.add(p.id(), p.name(), sql, took.toMillis(), error == null, message, rows);
            } catch (java.sql.SQLException e) {
                LoggerFactory.getLogger(NotebookTab.class).warn("Cronologia: {}", e.getMessage());
            }
        }));
    }

    private CompletableFuture<Outcome> readMore(DatabaseSession s, ExecutionResult.Rows rows,
            List<List<Object>> data, boolean more) {
        if (!more || data.size() >= READ_LIMIT || stopRequested) {
            return CompletableFuture.completedFuture(new Outcome(rows, data.size() > READ_LIMIT
                    ? new ArrayList<>(data.subList(0, READ_LIMIT)) : data, more, 0));
        }
        return s.fetchMore(PAGE).thenCompose(page -> {
            data.addAll(page.rows());
            return readMore(s, rows, data, page.hasMore());
        });
    }

    private CompletableFuture<Boolean> failed(CellView.Sql cell, String message, Instant now) {
        setResult(cell, NotebookResults.error(message, now), null);
        return CompletableFuture.completedFuture(false);
    }

    /** Se nel frattempo è cambiata la connessione, neppure un esito tardivo deve ripopolare la cella. */
    private void finishCell(CellView.Sql cell, ConnectionProfile profile, Notebook.Result r,
            NotebookVariables.FirstRow first) {
        cell.running(false);
        if (cell.profile().filter(profile::equals).isPresent()) {
            setResult(cell, r, first);
        }
    }

    /** Aggiorna insieme il risultato visibile, la prima riga per le variabili e i grafici collegati. */
    private void setResult(CellView.Sql cell, Notebook.Result r, NotebookVariables.FirstRow first) {
        cell.setResult(r);
        if (first != null) {
            live.put(cell.id, first);
        } else {
            live.remove(cell.id);
        }
        refreshCharts();
        changed();
    }

    /** La prima riga di una cella: quella vera dell'ultima esecuzione, o quella salvata nel file. */
    private Optional<NotebookVariables.FirstRow> firstRow(String label) {
        Optional<CellView.Sql> cell = sqlViews().stream().filter(s -> s.label().equalsIgnoreCase(label)).findFirst();
        NotebookVariables.FirstRow row = cell.map(c -> live.get(c.id)).orElse(null);
        return row != null ? Optional.of(row) : cell.map(CellView.Sql::result).flatMap(NotebookVariables.FirstRow::of);
    }

    // ------------------------------------------------------------ file

    /** Il file del notebook, {@code null} se non è ancora salvato. */
    public Path file() {
        return file;
    }

    /** Vero se ci sono modifiche non salvate. */
    public boolean isDirty() {
        return dirty;
    }

    private void updateTitle() {
        String name = file == null ? (title.getText() == null || title.getText().isBlank()
                ? I18n.t("notebook.untitled") : title.getText()) : file.getFileName().toString();
        setText(name + (dirty ? " •" : ""));
        setTooltip(new Tooltip(file == null ? I18n.t("notebook.notSaved") : file.toString()));
    }

    /** Il file del notebook, o quello su cui lo si sta salvando; {@code null} se non ce n'è. */
    public Path destination() {
        return saving.pending().orElse(file);
    }

    /** Dice com'era il file quando questo notebook è stato letto ({@link NotebookFile.Stored#stamp()}). */
    public void readAs(String stamp) {
        if (file != null) {
            writer.know(file, stamp);
        }
    }

    /** L'impronta del file di {@link #destination()} come questa scheda lo conosce, vuota se non si sa. */
    public String fileStamp() {
        return writer.stamp(destination());
    }

    /**
     * Salva il notebook; con {@code as}, o senza file, chiede dove. Il file si
     * scrive fuori dal thread JavaFX.
     *
     * @return finisce sul thread JavaFX: vero se è stato salvato
     */
    public CompletableFuture<Boolean> save(boolean as) {
        Path target = destination();
        if (as || target == null) {
            FileChooser chooser = new FileChooser();
            chooser.setTitle(I18n.t("notebook.save"));
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(I18n.t("notebook.fileType"),
                    "*." + NotebookFile.EXTENSION));
            String name = title.getText() == null || title.getText().isBlank() ? "notebook" : title.getText();
            chooser.setInitialFileName(name.replaceAll("[\\\\/:*?\"<>|]", "_") + "." + NotebookFile.EXTENSION);
            if (target != null && target.getParent() != null) {
                chooser.setInitialDirectory(target.getParent().toFile());
            }
            File f = FileDialogs.save(FileDialogs.Kind.SCRIPT, chooser, getTabPane() == null ? null : getTabPane().getScene().getWindow());
            if (f == null) {
                return CompletableFuture.completedFuture(false);
            }
            target = f.toPath();
            if (!NotebookFile.isNotebook(target)) {
                target = target.resolveSibling(target.getFileName() + "." + NotebookFile.EXTENSION);
            }
            return saveTo(target, true, null);
        }
        return saveTo(target);
    }

    /** Salva nel file dato; chiede solo se è cambiato da quando la scheda lo ha letto o scritto. */
    public CompletableFuture<Boolean> saveTo(Path target) {
        return saveTo(target, false, null);
    }

    private CompletableFuture<Boolean> saveTo(Path target, boolean chosen, String approved) {
        commitSavedRows();
        // La scrittura non deve tenere viva la scheda chiusa; il suo errore si dice comunque.
        var tab = new java.lang.ref.WeakReference<>(this);
        lastSaveVersion = version;
        var changed = new java.util.concurrent.atomic.AtomicReference<NotebookSaving.ChangedOutside>();
        var snapshot = new NotebookSaving.Snapshot(keptNotebook(), version, chosen, approved);
        lastSave = saving.save(target, snapshot, (written, done) -> {
            NotebookTab open = tab.get();
            if (open != null) {
                open.saved(written, done.version());
            }
        }, e -> {
            if (e instanceof NotebookSaving.ChangedOutside c && tab.get() != null) {
                changed.set(c);
            } else {
                Fx.error(I18n.t("notebook.save"), e);
            }
        }).thenCompose(ok -> {
            NotebookTab open = tab.get();
            return changed.get() == null || open == null ? CompletableFuture.completedFuture(ok)
                    : open.overwrite(target, changed.get());
        });
        return lastSave;
    }

    /** Il notebook da salvare: i risultati letti in chiaro solo con un sì. */
    private Notebook keptNotebook() {
        Notebook all = notebook();
        var read = sqlViews().stream().filter(s -> s.result() != null).map(s -> s.connection.getValue())
                .filter(java.util.Objects::nonNull).toArray(ConnectionProfile[]::new);
        return deer.client.app.admin.ProtectedRead.confirmKeeping(read) ? all : all.withoutResults();
    }

    /** Il file è cambiato da fuori: si sovrascrive, com'è adesso, solo con un sì. */
    private CompletableFuture<Boolean> overwrite(Path target, NotebookSaving.ChangedOutside changed) {
        String question = I18n.t(changed.missing() ? "save.external.recreate" : "save.external.overwrite",
                target.toString());
        return Fx.confirm(I18n.t("save.external.title"), question) ? saveTo(target, false, changed.found)
                : CompletableFuture.completedFuture(false);
    }

    /** Prende il numero scritto in «Righe salvate» anche se il cursore è ancora lì: vale per questo salvataggio. */
    private void commitSavedRows() {
        try {
            savedRows.commitValue();
        } catch (RuntimeException e) {
            // Non è un numero: resta quello di prima.
            savedRows.cancelEdit();
        }
    }

    private void saved(Path target, long written) {
        file = target;
        dirty = version != written;
        updateTitle();
        status.setText(I18n.t("notebook.status.saved", target.getFileName()));
        onSaved.accept(target);
    }

    /** Vero se la scheda può chiudersi: senza modifiche, o dopo aver chiesto se salvarle. */
    public boolean canClose() {
        if (!dirty) {
            return true;
        }
        if (saveHasEverything()) {
            // Il salvataggio chiesto ha già tutto: si aspetta quello.
            return waitFor(lastSave);
        }
        return UnsavedTabs.confirm(List.of(this));
    }

    private boolean saveHasEverything() {
        return lastSave != null && !lastSave.isDone() && lastSaveVersion == version;
    }

    @Override
    public String closingName() {
        String text = getText();
        return dirty ? text.substring(0, text.length() - 2) : text;
    }

    @Override
    public boolean asksBeforeClosing() {
        return dirty && !saveHasEverything();
    }

    @Override
    public boolean saveBeforeClosing() {
        return waitFor(save(false));
    }

    /**
     * Aspetta il salvataggio prima di chiudere, senza fermare il thread JavaFX.
     *
     * @return vero se è riuscito e non ci sono modifiche arrivate dopo, o se
     *     l'utente chiude senza aspettare
     */
    private boolean waitFor(CompletableFuture<Boolean> done) {
        boolean left = Fx.waitOrLeave(done, Fx.owner(), I18n.t("notebook.close.title"),
                I18n.t("notebook.close.saving", getText()));
        return left || done.getNow(false) && !dirty;
    }

    /**
     * Vero se il salvataggio in corso ha già tutte le modifiche e va su uno dei
     * file che l'utente, uscendo, ha scelto di non aspettare più.
     *
     * @param files percorsi assoluti e normalizzati
     */
    public boolean savingToOneOf(java.util.Set<Path> files) {
        return saveHasEverything() && files.contains(destination().toAbsolutePath().normalize());
    }

    /** Segna il notebook come salvato: per chi lo chiude senza chiedere (le prove). */
    public void markSaved() {
        dirty = false;
        updateTitle();
    }

    // ------------------------------------------------------------ export

    private void chooseExport(boolean pdf) {
        if (!deer.client.app.admin.ProtectedRead.confirmLeaving(profiles().toArray(deer.client.core.ConnectionProfile[]::new))) {
            return;
        }
        FileChooser chooser = new FileChooser();
        String ext = pdf ? "pdf" : "html";
        chooser.setTitle(I18n.t(pdf ? "notebook.export.pdf" : "notebook.export.html"));
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(ext.toUpperCase(java.util.Locale.ROOT),
                "*." + ext));
        String base = file != null ? file.getFileName().toString().replaceFirst("\\.deernb$", "")
                : title.getText() == null || title.getText().isBlank() ? "notebook" : title.getText();
        chooser.setInitialFileName(base.replaceAll("[\\\\/:*?\"<>|]", "_") + "." + ext);
        File f = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, getTabPane() == null ? null : getTabPane().getScene().getWindow());
        if (f == null) {
            return;
        }
        export(f.toPath(), pdf);
    }

    /**
     * Esporta in HTML o in PDF, senza chiedere. Va chiamato sul thread JavaFX: i
     * grafici si fotografano qui, il file si scrive fuori.
     *
     * @return finisce sul thread JavaFX: vero se il file è stato scritto
     */
    public CompletableFuture<Boolean> export(Path target, boolean pdf) {
        var tab = new java.lang.ref.WeakReference<>(this);
        return exporting.save(target, new NotebookExport.Job(notebook(), chartImages(), pdf), (written, job) -> {
            NotebookTab open = tab.get();
            if (open != null) {
                open.status.setText(I18n.t("notebook.status.exported", written.getFileName()));
            }
        }, e -> Fx.error(I18n.t("notebook.export"), e));
    }

    private Map<String, NotebookExport.ChartImage> chartImages() {
        Map<String, NotebookExport.ChartImage> out = new LinkedHashMap<>();
        for (CellView v : views()) {
            if (v instanceof CellView.Chart c && c.panel.chart() != null) {
                WritableImage img = c.panel.chart().snapshot(null, null);
                int w = (int) img.getWidth();
                int h = (int) img.getHeight();
                if (w <= 0 || h <= 0) {
                    continue;
                }
                int[] argb = new int[w * h];
                img.getPixelReader().getPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), argb, 0, w);
                out.put(c.id, new NotebookExport.ChartImage(w, h, argb));
            }
        }
        return out;
    }

    /** Il campo del titolo. */
    TextField title() {
        return title;
    }

    /** La casella «Continua dopo un errore». */
    CheckBox continueOnErrorBox() {
        return continueOnError;
    }

    Spinner<Integer> savedRowsBox() {
        return savedRows;
    }

    /** Il testo della barra di stato del notebook: per le prove. */
    public String statusText() {
        return status.getText();
    }
}
