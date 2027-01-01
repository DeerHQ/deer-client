package deer.client.app.tools;

import java.util.function.Predicate;
import java.util.concurrent.CompletionException;
import java.time.Duration;
import java.io.IOException;
import deer.client.engine.MergedRows;
import deer.client.core.Environment;
import deer.client.connections.ConnectionGroups;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.SessionManager;
import deer.client.app.editor.ResultsView;
import deer.client.app.help.Help;
import deer.client.app.help.HelpTopic;
import deer.client.app.transfer.ExportTask;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Contrast;
import deer.client.app.ui.OneLine;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.ExecutionResult;
import deer.client.engine.DatabaseSession;
import deer.client.engine.InstanceComparison;
import deer.client.engine.InstanceQuery;
import deer.client.engine.SimulationBarrier;
import deer.client.sql.StatementKind;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * La stessa query su più connessioni insieme: si scelgono le istanze e
 * il riferimento, ogni istanza va per conto suo e il riepilogo dice per
 * ciascuna esito, tempo, righe e se il risultato è uguale a quello del
 * riferimento. Le righe lette si vedono in una scheda per istanza; quali righe
 * cambiano lo dice «Confronto dei dati», che si apre già compilato.
 *
 * <p>Solo letture, sulle connessioni laterali: le transazioni degli editor non
 * si toccano ({@link InstanceQuery}). Si propongono le connessioni dello stesso
 * motore di quella da cui si parte.
 */
public final class MultiRunWindow {
    /** Quante istanze al massimo in una volta: ognuna apre una connessione. */
    public static final int MAX_INSTANCES = 100;
    /** Le righe tenute in memoria al massimo, fra tutte le istanze. */
    static final int MAX_TOTAL_ROWS = 500_000;
    private static final List<Integer> LIMITS = List.of(1_000, 10_000, 100_000);

    /** A che punto è un'istanza. */
    public enum State { IDLE, CONNECTING, RUNNING, DONE, FAILED, STOPPED }

    /** Una connessione dell'elenco e com'è andata. */
    public static final class Instance {
        private final ConnectionProfile profile;
        private boolean chosen;
        private State state = State.IDLE;
        private String error = "";
        private InstanceQuery query;
        private CompletableFuture<DatabaseSession> connection;
        private InstanceQuery.Rows rows;
        private InstanceComparison comparison;
        private Tab tab;

        private Instance(ConnectionProfile profile) {
            this.profile = profile;
        }

        public ConnectionProfile profile() {
            return profile;
        }

        public State state() {
            return state;
        }

        /** Il confronto con il riferimento, quando c'è. */
        public Optional<InstanceComparison> comparison() {
            return Optional.ofNullable(comparison);
        }

        private boolean pending() {
            return state == State.CONNECTING || state == State.RUNNING;
        }
    }

    private final AppContext app;
    private final String sql;
    private final String schema;
    private final BiConsumer<ConnectionProfile, String> openInEditor;
    private final TableView<Instance> table = new TableView<>();
    private final ComboBox<Instance> reference = new ComboBox<>();
    private final ComboBox<Integer> limit = new ComboBox<>(FXCollections.observableArrayList(LIMITS));
    private final Button run = new Button(I18n.t("multi.run"));
    private final Button stopAll = new Button(I18n.t("multi.stop"));
    private final Button stopOne = new Button(I18n.t("multi.stopOne"));
    private final Button differences = new Button(I18n.t("multi.differences"));
    private final Label status = new Label();
    private final Label notes = new Label();
    private final TabPane results = new TabPane();
    /** Cambia a ogni esecuzione e alla chiusura: ciò che arriva da quella di prima si ignora. */
    private int generation;
    private boolean updatingReference;
    private Stage stage;
    private final ComboBox<ConnectionGroups.Group> groups = new ComboBox<>();
    private Tab merged;
    private int rowsEach;
    private Predicate<List<ConnectionProfile>> confirmProduction = production -> Fx.confirm(
            I18n.t("multi.prod.title"), I18n.t("multi.prod.text",
                    String.join(", ", production.stream().map(ConnectionProfile::name).toList())));

    private MultiRunWindow(AppContext app, ConnectionProfile start, String sql, String schema,
            BiConsumer<ConnectionProfile, String> openInEditor) {
        this.app = app;
        this.sql = sql;
        this.schema = schema;
        this.openInEditor = openInEditor;
        List<Instance> all = new ArrayList<>();
        for (ConnectionProfile p : app.sqlConnections()) {
            if (p.id().equals(start.id())) {
                all.addFirst(new Instance(p));
            } else if (p.driverId().equals(start.driverId())) {
                all.add(new Instance(p));
            }
        }
        if (all.isEmpty() || !all.getFirst().profile.id().equals(start.id())) {
            // Una connessione che non è nell'elenco, come un file aperto al volo.
            all.addFirst(new Instance(start));
        }
        all.getFirst().chosen = true;
        table.getItems().setAll(all);
    }

    /**
     * Apre la finestra, o riporta davanti quella già aperta per la stessa query.
     *
     * @param start la connessione da cui si parte: è già scelta, ed è il riferimento
     * @param sql la query, con i parametri già sostituiti; deve essere una lettura ({@link InstanceQuery#accepts})
     * @param schema lo schema da usare su tutte, o {@code null} per quello di ogni connessione
     * @param openInEditor apre uno script in un editor della connessione
     */
    public static MultiRunWindow show(AppContext app, ConnectionProfile start, String sql, String schema,
            BiConsumer<ConnectionProfile, String> openInEditor) {
        MultiRunWindow already = OpenWindows.find(MultiRunWindow.class, start, sql, schema).orElse(null);
        if (already != null) {
            return already;
        }
        MultiRunWindow w = new MultiRunWindow(app, start, sql, schema, openInEditor);
        w.stage = ToolWindow.open(I18n.t("multi.title"), w.build(), 1100, 760);
        OpenWindows.opened(w.stage, w, start, sql, schema);
        w.stage.setOnHidden(e -> w.closed());
        w.table.requestFocus();
        return w;
    }

    /** Chi conferma a parte l'esecuzione su connessioni PROD; le prove la sostituiscono. */
    public void confirmWith(Predicate<List<ConnectionProfile>> confirm) {
        confirmProduction = confirm;
    }

    /** Spunta le connessioni del gruppo, nel suo ordine, e toglie le altre. */
    public void chooseGroup(ConnectionGroups.Group group) {
        if (busy()) {
            return;
        }
        List<ConnectionProfile> known = app.sqlConnections();
        List<Instance> items = new ArrayList<>();
        for (String id : group.members()) {
            table.getItems().stream().filter(i -> i.profile.id().equals(id)).findFirst()
                    .or(() -> known.stream().filter(p -> p.id().equals(id)).findFirst().map(Instance::new))
                    .ifPresent(items::add);
        }
        items.forEach(i -> i.chosen = true);
        table.getItems().stream().filter(i -> !items.contains(i)).forEach(i -> {
            i.chosen = false;
            items.add(i);
        });
        table.getItems().setAll(items);
        status.setText(I18n.t("multi.choose"));
        refreshReferences();
        compareAll();
        refresh();
    }

    /** La finestra. */
    public Stage stage() {
        return stage;
    }

    /** Le connessioni dell'elenco. */
    public List<Instance> instances() {
        return List.copyOf(table.getItems());
    }

    /** Sceglie o toglie una connessione. */
    public void choose(String profileId, boolean on) {
        table.getItems().stream().filter(i -> i.profile.id().equals(profileId)).forEach(i -> choose(i, on));
    }

    /** Fa di una connessione scelta il riferimento. */
    public void setReference(String profileId) {
        reference.getItems().stream().filter(i -> i.profile.id().equals(profileId)).findFirst()
                .ifPresent(reference::setValue);
    }

    /** Il testo del confronto di un'istanza, com'è nel riepilogo. */
    public String verdict(Instance i) {
        Instance ref = reference.getValue();
        if (i.state != State.DONE || ref == null || !i.chosen) {
            return "";
        }
        if (i == ref) {
            return I18n.t("multi.reference");
        }
        if (ref.state != State.DONE) {
            return I18n.t(ref.pending() ? "multi.waitingReference" : "multi.noReference");
        }
        InstanceComparison c = i.comparison;
        if (c == null) {
            return I18n.t("multi.comparing");
        }
        return switch (c.verdict()) {
            case EQUAL -> I18n.t(c.skippedColumns() ? "multi.equalCommon" : "multi.equal");
            case EQUAL_AS_READ -> I18n.t("multi.equalAsRead");
            case DIFFERENT -> i.rows.more() || ref.rows.more() ? I18n.t("multi.differentCount")
                    : I18n.t("multi.different", c.onlyInstance(), c.onlyReference(), c.equal());
            case UNDECIDED -> I18n.t("multi.undecided");
            case NO_COMMON_COLUMNS -> I18n.t("multi.noCommonColumns");
        };
    }

    /** Le colonne non confrontate, una riga per istanza; vuoto se niente. */
    public String notes() {
        return notes.getText();
    }

    /** Vero mentre almeno un'istanza lavora. */
    public boolean busy() {
        return table.getItems().stream().anyMatch(Instance::pending);
    }

    // ---------------------------------------------------------------- finestra

    private BorderPane build() {
        TextArea query = Fx.noIdleCaret(new TextArea(sql));
        query.setEditable(false);
        query.setPrefRowCount(4);
        query.setMinHeight(Region.USE_PREF_SIZE);
        query.getStyleClass().add("feature-code");
        A11y.name(query, I18n.t("multi.query"));

        limit.setValue(LIMITS.get(1));
        limit.setConverter(converter(n -> NumberFormat.getIntegerInstance().format(n)));
        reference.setConverter(converter(i -> i.profile.name()));
        reference.valueProperty().addListener((o, a, b) -> {
            if (!updatingReference) {
                compareAll();
            }
        });
        run.setDefaultButton(true);
        run.setOnAction(e -> run());
        stopAll.setOnAction(e -> stop());
        stopOne.setOnAction(e -> selected().ifPresent(this::stop));
        differences.setOnAction(e -> selected().ifPresent(this::showDifferences));
        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        HBox bar = new HBox(8, label("multi.referenceLabel", reference), reference, label("multi.limit", limit), limit,
                run, stopAll, space, stopOne, differences, Help.button(HelpTopic.MULTI_RUN));
        groups.setConverter(converter(ConnectionGroups.Group::name));
        groups.setPromptText(I18n.t("multi.group"));
        A11y.name(groups, I18n.t("multi.group"));
        groups.valueProperty().addListener((o, a, b) -> {
            if (b != null) {
                chooseGroup(b);
            }
        });
        bar.getChildren().addFirst(groups);
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return new ConnectionGroups(app.platform().directories().config()).all();
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }), all -> groups.getItems().setAll(all), e -> status.setText(Fx.message(e)));
        bar.setAlignment(Pos.CENTER_LEFT);

        buildTable();
        status.getStyleClass().add("tool-status");
        status.setWrapText(true);
        notes.getStyleClass().add("data-compare-notes");
        notes.setWrapText(true);
        notes.setMinHeight(Region.USE_PREF_SIZE);
        notes.visibleProperty().bind(notes.textProperty().isNotEmpty());
        notes.managedProperty().bind(notes.visibleProperty());
        VBox top = new VBox(8, query, bar, table, status, notes);
        VBox.setVgrow(table, Priority.ALWAYS);
        results.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        A11y.name(results, I18n.t("multi.results"));
        SplitPane main = new SplitPane(top, results);
        main.setOrientation(Orientation.VERTICAL);
        main.setDividerPositions(0.55);
        BorderPane root = new BorderPane(main);
        root.setPadding(new Insets(8));
        refreshReferences();
        status.setText(I18n.t(table.getItems().size() < 2 ? "multi.onlyOne" : "multi.choose"));
        refresh();
        return root;
    }

    private static Label label(String key, Node field) {
        Label l = new Label(I18n.t(key));
        A11y.labelled(l, field);
        return l;
    }

    private static <T> StringConverter<T> converter(Function<T, String> text) {
        return new StringConverter<>() {
            @Override
            public String toString(T value) {
                return value == null ? "" : text.apply(value);
            }

            @Override
            public T fromString(String s) {
                return null;
            }
        };
    }

    private void buildTable() {
        A11y.name(table, I18n.t("multi.connections"));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        TableColumn<Instance, Instance> choice = new TableColumn<>("");
        choice.setCellValueFactory(c -> new javafx.beans.property.ReadOnlyObjectWrapper<>(c.getValue()));
        choice.setCellFactory(c -> new TableCell<>() {
            private final CheckBox box = new CheckBox();

            {
                setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
                setAlignment(Pos.CENTER);
                box.setOnAction(e -> choose(getItem(), box.isSelected()));
            }

            @Override
            protected void updateItem(Instance i, boolean empty) {
                super.updateItem(i, empty);
                setGraphic(empty || i == null ? null : box);
                if (!empty && i != null) {
                    box.setSelected(i.chosen);
                    box.setDisable(busy());
                    A11y.name(box, i.profile.name());
                }
            }
        });
        choice.setSortable(false);
        choice.setMinWidth(36);
        choice.setMaxWidth(36);
        TableColumn<Instance, String> name = column("multi.column.connection", i -> i.profile.name(), 190);
        name.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String text, boolean empty) {
                super.updateItem(text, empty);
                Instance i = empty || getTableRow() == null ? null : getTableRow().getItem();
                setText(empty ? null : text);
                setGraphic(i == null ? null : dot(i.profile));
            }
        });
        TableColumn<Instance, String> outcome = column("multi.column.outcome", MultiRunWindow::outcome, 200);
        outcome.setCellFactory(c -> tooltipCell(i -> false));
        TableColumn<Instance, String> verdict = column("multi.column.comparison", this::verdict, 420);
        verdict.setCellFactory(c -> tooltipCell(i -> i.comparison != null && differs(i.comparison.verdict())));
        table.getColumns().add(choice);
        table.getColumns().add(name);
        table.getColumns().add(column("multi.column.environment", i -> i.profile.environment().name(), 75));
        table.getColumns().add(outcome);
        table.getColumns().add(column("multi.column.time", MultiRunWindow::elapsed, 75));
        table.getColumns().add(column("multi.column.rows", i -> i.rows == null ? ""
                : NumberFormat.getIntegerInstance().format(i.rows.rows().size()) + (i.rows.more() ? "+" : ""), 75));
        table.getColumns().add(verdict);
        table.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            if (b != null && b.tab != null && results.getTabs().contains(b.tab)) {
                results.getSelectionModel().select(b.tab);
            }
            refreshButtons();
        });
        table.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.SPACE && !busy()) {
                selected().ifPresent(i -> choose(i, !i.chosen));
                e.consume();
            }
        });
    }

    private static boolean differs(InstanceComparison.Verdict v) {
        return v == InstanceComparison.Verdict.DIFFERENT || v == InstanceComparison.Verdict.NO_COMMON_COLUMNS;
    }

    private static TableColumn<Instance, String> column(String key, Function<Instance, String> text, double width) {
        TableColumn<Instance, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(v -> new ReadOnlyStringWrapper(text.apply(v.getValue())));
        c.setSortable(false);
        c.setPrefWidth(width);
        return c;
    }

    /** Il testo su una riga, intero nel suggerimento: un errore del server è spesso lungo. */
    private static TableCell<Instance, String> tooltipCell(java.util.function.Predicate<Instance> marked) {
        return new TableCell<>() {
            @Override
            protected void updateItem(String text, boolean empty) {
                super.updateItem(text, empty);
                getStyleClass().remove("data-compare-changed");
                if (empty || text == null || text.isEmpty()) {
                    setText(null);
                    setTooltip(null);
                    return;
                }
                setText(OneLine.of(text, 200));
                setTooltip(new Tooltip(text));
                Instance i = getTableRow() == null ? null : getTableRow().getItem();
                if (i != null && marked.test(i)) {
                    getStyleClass().add("data-compare-changed");
                }
            }
        };
    }

    private static Circle dot(ConnectionProfile p) {
        Circle dot = new Circle(4);
        dot.getStyleClass().add("connection-env-dot");
        dot.setStyle("-fx-fill: " + Contrast.onSurface(p.environment().color()) + ";");
        return dot;
    }

    private static String outcome(Instance i) {
        return switch (i.state) {
            case IDLE -> "";
            case CONNECTING -> I18n.t("multi.connecting");
            case RUNNING -> I18n.t("multi.running");
            case DONE -> "✓ " + I18n.t("multi.ok");
            case FAILED -> "✗ " + i.error;
            case STOPPED -> "⊘ " + I18n.t("multi.stopped");
        };
    }

    private static String elapsed(Instance i) {
        if (i.query == null || i.state != State.DONE && i.state != State.FAILED) {
            return "";
        }
        return i.query.elapsed().map(duration -> I18n.t("multi.millis", duration.toMillis())).orElse("");
    }

    private Optional<Instance> selected() {
        return Optional.ofNullable(table.getSelectionModel().getSelectedItem());
    }

    private List<Instance> chosen() {
        return table.getItems().stream().filter(i -> i.chosen).toList();
    }

    private void choose(Instance i, boolean on) {
        if (busy() || i.chosen == on) {
            return;
        }
        i.chosen = on;
        status.setText(I18n.t("multi.choose"));
        refreshReferences();
        compareAll();
    }

    /** Il riferimento si sceglie tra le connessioni spuntate; se il suo segno cade passa alla prima. */
    private void refreshReferences() {
        Instance before = reference.getValue();
        List<Instance> chosen = chosen();
        updatingReference = true;
        try {
            reference.getItems().setAll(chosen);
            reference.setValue(chosen.contains(before) ? before : chosen.isEmpty() ? null : chosen.getFirst());
        } finally {
            updatingReference = false;
        }
    }

    private void refresh() {
        table.refresh();
        refreshButtons();
    }

    private void refreshButtons() {
        boolean busy = busy();
        int n = chosen().size();
        run.setDisable(busy || n < 2 || n > MAX_INSTANCES);
        run.setTooltip(n > MAX_INSTANCES ? new Tooltip(I18n.t("multi.tooMany", MAX_INSTANCES)) : null);
        if (n > MAX_INSTANCES) {
            status.setText(I18n.t("multi.tooMany", MAX_INSTANCES));
        }
        stopAll.setDisable(!busy);
        reference.setDisable(busy);
        limit.setDisable(busy);
        groups.setDisable(busy);
        Instance s = selected().orElse(null);
        Instance ref = reference.getValue();
        stopOne.setDisable(s == null || !s.pending());
        differences.setDisable(s == null || ref == null || s == ref || !s.chosen || s.state != State.DONE
                || ref.state != State.DONE);
    }

    // -------------------------------------------------------------- esecuzione

    /** Lancia la query su tutte le connessioni scelte, ognuna per conto suo. */
    public void run() {
        List<Instance> chosen = chosen();
        if (busy() || chosen.size() < 2 || chosen.size() > MAX_INSTANCES) {
            return;
        }
        List<ConnectionProfile> production = chosen.stream().map(i -> i.profile)
                .filter(p -> p.environment() == Environment.PROD).toList();
        if (!production.isEmpty() && !confirmProduction.test(production)) {
            return;
        }
        int mine = ++generation;
        rowsEach = Math.min(limit.getValue(), MAX_TOTAL_ROWS / chosen.size());
        merged = null;
        releaseResults();
        notes.setText("");
        for (Instance i : table.getItems()) {
            i.state = State.IDLE;
            i.error = "";
            i.rows = null;
            i.comparison = null;
            i.query = null;
            i.tab = null;
        }
        for (Instance i : chosen) {
            i.state = State.CONNECTING;
            i.tab = new Tab(i.profile.name(), message(I18n.t("multi.running")));
            i.tab.setGraphic(dot(i.profile));
            results.getTabs().add(i.tab);
        }
        status.setText(I18n.t("multi.progress", 0, chosen.size()));
        for (Instance i : chosen) {
            start(i, mine);
        }
        refresh();
    }

    private void start(Instance i, int mine) {
        try {
            // Con la simulazione accesa la connessione non si apre nemmeno.
            SimulationBarrier.check(i.profile.id());
        } catch (DatabaseException e) {
            failed(i, e);
            return;
        }
        i.query = new InstanceQuery(sql, schema == null ? null
                : app.plugins().byId(i.profile.driverId()).flatMap(p -> p.setSchemaSql(schema)).orElse(null),
                rowsEach);
        InstanceQuery query = i.query;
        i.connection = app.sessions().connect(i.profile);
        Fx.on(i.connection, session -> {
            if (mine != generation || i.state != State.CONNECTING) {
                return;
            }
            i.state = State.RUNNING;
            refresh();
            Fx.on(query.run(session), rows -> {
                if (mine == generation && i.state == State.RUNNING) {
                    done(i, rows);
                }
            }, e -> {
                if (mine == generation && i.state == State.RUNNING) {
                    failed(i, e);
                }
            });
        }, e -> {
            if (mine == generation && i.state == State.CONNECTING) {
                if (SessionManager.cancelled(e)) {
                    stopped(i);
                } else {
                    failed(i, e);
                }
            }
        });
    }

    private void done(Instance i, InstanceQuery.Rows rows) {
        i.state = State.DONE;
        i.rows = rows;
        ResultsView view = new ResultsView();
        view.setMaskingProfile(() -> i.profile);
        view.setFileWork(app.fileWork());
        view.setSqlPlugin(() -> app.plugins().byId(i.profile.driverId()).orElse(null));
        app.plugins().byId(i.profile.driverId()).ifPresent(view::setDialect);
        view.setExportLoaded(f -> ExportTask.exportLoaded(app, view, f));
        if (schema == null) {
            // Con uno schema scelto l'export leggerebbe da quello della connessione.
            view.setExportAll(f -> ExportTask.exportQuery(app, i.profile, sql, f, "risultato", null));
        }
        if (rows.more()) {
            view.showSnapshot(rows.columns(), rows.rows(), I18n.t("multi.firstRows"));
        } else {
            view.show(new ExecutionResult.Rows(sql, StatementKind.QUERY, rows.elapsed(), List.of(), rows.columns(),
                    rows.rows(), false), () -> { });
        }
        i.tab.setContent(view);
        settled(i);
    }

    private void failed(Instance i, Throwable e) {
        i.state = State.FAILED;
        i.error = Fx.message(e);
        i.tab.setContent(message("✗ " + i.error));
        settled(i);
    }

    private void stopped(Instance i) {
        i.state = State.STOPPED;
        i.tab.setContent(message("⊘ " + I18n.t("multi.stopped")));
        settled(i);
    }

    /** Finite tutte: la griglia unica, in prima scheda, e le anomalie dette anche sotto il riepilogo. */
    private void showMerged() {
        if (merged != null || table.getItems().stream().noneMatch(i -> i.chosen && i.state != State.IDLE)) {
            return;
        }
        List<Instance> ran = table.getItems().stream().filter(i -> i.chosen && i.state != State.IDLE).toList();
        MergedRows.Result all = MergedRows.merge(ran.stream().map(i -> new MergedRows.Source(i.profile.name(),
                i.state == State.DONE ? i.rows : null,
                i.state == State.STOPPED ? I18n.t("multi.stopped") : i.error)).toList(), new MergedRows.Texts() {
                    @Override
                    public String serverColumn() {
                        return I18n.t("multi.merged.server");
                    }

                    @Override
                    public String anomalyColumn() {
                        return I18n.t("multi.merged.anomaly");
                    }

                    @Override
                    public String noAnswer(String error) {
                        return I18n.t("multi.merged.noAnswer", error);
                    }

                    @Override
                    public String missingColumns(String columns) {
                        return I18n.t("multi.merged.missing", columns);
                    }
                });
        List<String> warnings = new ArrayList<>();
        if (!all.silent().isEmpty()) {
            warnings.add(I18n.t("multi.merged.silent", String.join(", ", all.silent())));
        }
        all.missing().forEach((server, columns) -> warnings.add(
                server + ": " + I18n.t("multi.merged.missing", String.join(", ", columns))));
        if (!all.mixedTypes().isEmpty()) {
            warnings.add(I18n.t("multi.merged.types", String.join(", ", all.mixedTypes())));
        }
        String cut = String.join(", ", ran.stream().filter(i -> i.state == State.DONE && i.rows.more())
                .map(i -> i.profile.name()).toList());
        if (!cut.isEmpty()) {
            warnings.add(I18n.t("multi.merged.cut", cut));
        }
        // Le regole di mascheramento sono quelle di PROD, se c'è.
        Instance strict = ran.stream().filter(i -> i.profile.environment() == Environment.PROD).findFirst()
                .orElse(ran.getFirst());
        ResultsView view = new ResultsView();
        view.setMaskingProfile(() -> strict.profile);
        view.setFileWork(app.fileWork());
        view.setSqlPlugin(() -> app.plugins().byId(strict.profile.driverId()).orElse(null));
        app.plugins().byId(strict.profile.driverId()).ifPresent(view::setDialect);
        view.setExportLoaded(f -> ExportTask.exportLoaded(app, view, f));
        view.show(new ExecutionResult.Rows(sql, StatementKind.QUERY, Duration.ZERO, List.of(), all.columns(),
                all.rows(), false), () -> { });
        Label warning = message(String.join("\n", warnings));
        warning.getStyleClass().add("data-compare-changed");
        warning.setVisible(!warnings.isEmpty());
        warning.setManaged(!warnings.isEmpty());
        VBox.setVgrow(view, Priority.ALWAYS);
        merged = new Tab(I18n.t("multi.merged.tab"), new VBox(warning, view));
        results.getTabs().addFirst(merged);
        results.getSelectionModel().select(merged);
    }

    private static Label message(String text) {
        Label l = new Label(text);
        l.setWrapText(true);
        l.setPadding(new Insets(12));
        return l;
    }

    /** Un'istanza ha finito, bene o male: si confronta ciò che si può e si aggiorna il conto. */
    private void settled(Instance i) {
        if (!busy()) {
            showMerged();
        }
        if (i == reference.getValue()) {
            compareAll();
        } else {
            compare(i);
        }
        List<Instance> chosen = chosen();
        long finished = chosen.stream().filter(x -> !x.pending()).count();
        status.setText(finished < chosen.size() ? I18n.t("multi.progress", finished, chosen.size())
                : I18n.t("multi.finished", chosen.stream().filter(x -> x.state == State.DONE).count(), chosen.size()));
        refresh();
    }

    /** Ferma tutte le istanze che lavorano ancora. */
    public void stop() {
        List.copyOf(table.getItems()).forEach(this::stop);
    }

    /** Ferma una sola istanza; le altre vanno avanti. */
    public void stop(Instance i) {
        if (!i.pending()) {
            return;
        }
        boolean connecting = i.state == State.CONNECTING;
        stopped(i);
        i.query.cancel();
        if (connecting) {
            // Un editor può aspettare la stessa connessione: si annulla solo se la voleva questa finestra sola.
            app.sessions().leaveConnect(i.connection);
        }
    }

    private void closed() {
        stop();
        generation++;
        releaseResults();
    }

    private void releaseResults() {
        for (Tab t : results.getTabs()) {
            if (t.getContent() instanceof ResultsView v) {
                v.release();
            }
        }
        results.getTabs().clear();
    }

    // --------------------------------------------------------------- confronto

    private void compareAll() {
        table.getItems().forEach(i -> i.comparison = null);
        refreshNotes();
        table.getItems().forEach(this::compare);
        refresh();
    }

    private void compare(Instance i) {
        Instance ref = reference.getValue();
        if (ref == null || i == ref || !i.chosen || i.state != State.DONE || ref.state != State.DONE) {
            return;
        }
        int mine = generation;
        InstanceQuery.Rows left = ref.rows;
        InstanceQuery.Rows right = i.rows;
        // Con centomila righe è un lavoro lungo: fuori dal thread JavaFX.
        Fx.on(app.inBackground(() -> InstanceComparison.of(left, right)), c -> {
            if (mine == generation && reference.getValue() == ref && i.rows == right) {
                i.comparison = c;
                refreshNotes();
                refresh();
            }
        }, e -> status.setText("✗ " + Fx.message(e)));
    }

    private void refreshNotes() {
        List<String> out = new ArrayList<>();
        for (Instance i : table.getItems()) {
            InstanceComparison c = i.comparison;
            if (c == null) {
                continue;
            }
            if (!c.onlyReferenceColumns().isEmpty()) {
                out.add(I18n.t("multi.columnsOnlyReference", i.profile.name(),
                        String.join(", ", c.onlyReferenceColumns())));
            }
            if (!c.onlyInstanceColumns().isEmpty()) {
                out.add(I18n.t("multi.columnsOnlyInstance", i.profile.name(),
                        String.join(", ", c.onlyInstanceColumns())));
            }
        }
        notes.setText(String.join("\n", out));
    }

    /** Le differenze riga per riga: «Confronto dei dati» con le due query pronte, che chiede la chiave. */
    public DataCompareDialog showDifferences(Instance i) {
        return DataCompareDialog.showQueries(app, reference.getValue().profile, i.profile, sql, schema, openInEditor);
    }
}
