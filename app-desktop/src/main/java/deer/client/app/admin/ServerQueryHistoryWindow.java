package deer.client.app.admin;

import deer.client.analysis.history.HistoryAnalysis;
import deer.client.analysis.history.HistoryAnalysis.Point;
import deer.client.analysis.history.HistoryAnalysis.Use;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.admin.ServerQueryHistory;
import deer.client.db.admin.ServerQueryHistory.Metric;
import deer.client.db.admin.ServerQueryHistory.Period;
import deer.client.db.admin.ServerQueryHistory.Stat;
import deer.client.db.admin.ServerQueryHistory.State;
import deer.client.db.admin.ServerQueryHistory.Status;
import deer.client.engine.CancellableRead;
import deer.client.engine.MetadataService;
import deer.client.engine.TextRows;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * La storia delle query del server ({@link ServerQueryHistory}): stato e
 * impostazioni, classifiche, consumo nel tempo, attese, e di una query
 * l'andamento e i piani. Lo stato si legge per primo e resta in alto.
 */
public final class ServerQueryHistoryWindow {
    private static final int LIMIT = 100;
    private static final int TIMEOUT_SECONDS = 60;
    private static ServerQueryHistoryWindow last;

    private final AppContext app;
    private final ConnectionProfile profile;
    private final ServerQueryHistory history;
    private final Consumer<String> openInEditor;
    private final FollowedQueries followed;
    private final List<CancellableRead> reads = new ArrayList<>();
    private Status status;

    private final Label state = new Label();
    private final Label message = new Label();
    private final Button configure = new Button(I18n.t("qhist.configure"));
    private final Button fix = new Button(I18n.t("qhist.fix"));
    private final Button clear = new Button(I18n.t("qhist.clear"));

    private final ComboBox<String> range = new ComboBox<>();
    private final TextField from = new TextField();
    private final TextField to = new TextField();
    private final ComboBox<Metric> metric = new ComboBox<>();
    private final ComboBox<Stat> stat = new ComboBox<>();
    private final TextField search = new TextField();
    private final CheckBox variable = new CheckBox(I18n.t("qhist.variable"));
    private final CheckBox onlyFollowed = new CheckBox(I18n.t("qhist.onlyFollowed"));

    private final TabPane tabs = new TabPane();
    private final TableView<List<String>> top = A11y.name(new TableView<>(), I18n.t("qhist.tab.top"));
    private final LineChart<Number, Number> consumption = chart("qhist.tab.time");
    private final Label gaps = new Label();
    private final LineChart<Number, Number> waits = chart("qhist.tab.waits");
    private final ComboBox<String> category = new ComboBox<>();
    private final TableView<List<String>> waitQueries = A11y.name(new TableView<>(), I18n.t("qhist.waitQueries"));
    private final Label waitNote = new Label();
    private final LineChart<Number, Number> trend = chart("qhist.tab.query");
    private final TableView<List<String>> plans = A11y.name(new TableView<>(), I18n.t("qhist.plans"));
    private final Label changes = new Label();
    private final ComboBox<String> firstPlan = new ComboBox<>();
    private final ComboBox<String> secondPlan = new ComboBox<>();
    private final TextArea firstText = new TextArea();
    private final TextArea secondText = new TextArea();
    private final Map<String, String> planText = new LinkedHashMap<>();
    private final Tab queryTab;
    private Long query;
    private String queryText = "";
    private Stage stage;

    private ServerQueryHistoryWindow(AppContext app, ConnectionProfile profile, DatabasePlugin plugin,
            Consumer<String> openInEditor) {
        this.app = app;
        this.profile = profile;
        this.history = plugin.admin().serverQueryHistory().orElseThrow();
        this.openInEditor = openInEditor;
        this.followed = new FollowedQueries(app.platform().directories().data().resolve("followed-queries.properties"));

        state.setWrapText(true);
        message.setWrapText(true);
        message.getStyleClass().add("muted");
        configure.setOnAction(e -> configure(false));
        fix.setOnAction(e -> configure(true));
        fix.setVisible(false);
        fix.managedProperty().bind(fix.visibleProperty());
        clear.setOnAction(e -> AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t("qhist.clear"),
                I18n.t("qhist.clear.header"), null, history::clear, List.of()), openInEditor, this::load));
        configure.setDisable(true);
        clear.setDisable(true);

        range.getItems().addAll("1", "24", "168", "720", "");
        range.setConverter(converter(v -> {
            String key = "qhist.range." + (v.isEmpty() ? "custom" : v);
            return I18n.t(key);
        }));
        range.setValue("24");
        from.setPromptText("yyyy-MM-dd HH:mm");
        to.setPromptText("yyyy-MM-dd HH:mm");
        from.setPrefColumnCount(13);
        to.setPrefColumnCount(13);
        from.disableProperty().bind(range.valueProperty().isNotEqualTo(""));
        to.disableProperty().bind(range.valueProperty().isNotEqualTo(""));
        metric.getItems().addAll(Metric.values());
        metric.setValue(Metric.DURATION);
        metric.setConverter(converter(m -> {
            String key = "qhist.metric." + m;
            String name = I18n.t(key);
            return status == null || history.metrics(status).contains(m) ? name
                    : name + " (" + I18n.t("qhist.unavailable") + ")";
        }));
        stat.getItems().addAll(Stat.values());
        stat.setValue(Stat.TOTAL);
        stat.setConverter(converter(s -> {
            String key = "qhist.stat." + s;
            return I18n.t(key);
        }));
        stat.disableProperty().bind(metric.valueProperty().isEqualTo(Metric.EXECUTIONS));
        search.setPromptText(I18n.t("qhist.search"));
        A11y.name(range, I18n.t("qhist.period"));
        A11y.name(from, I18n.t("qhist.from"));
        A11y.name(to, I18n.t("qhist.to"));
        A11y.name(metric, I18n.t("qhist.metric"));
        A11y.name(stat, I18n.t("qhist.stat"));
        A11y.name(search, I18n.t("qhist.search"));
        search.setOnAction(e -> refresh());
        Button refresh = new Button(I18n.t("tools.refresh"));
        refresh.setOnAction(e -> load());
        Button cancel = new Button(I18n.t("qhist.cancel"));
        cancel.setOnAction(e -> cancel());

        column(top, "qhist.col.id", 0, 70);
        column(top, "admin.slow.query", 1, 420);
        column(top, "admin.slow.calls", 2, 90);
        column(top, "qhist.col.value", 3, 120);
        column(top, "admin.slow.mean", 4, 100);
        column(top, "qhist.col.deviation", 5, 100);
        column(top, "qhist.col.plans", 6, 60);
        top.setPlaceholder(new Label(I18n.t("admin.slow.empty")));
        top.setRowFactory(t -> openOnDoubleClick());
        Button details = new Button(I18n.t("qhist.details"));
        details.setOnAction(e -> openSelected(top));
        Button follow = new Button(I18n.t("qhist.follow"));
        follow.setOnAction(e -> selected(top).ifPresent(row -> follow(Long.parseLong(row.getFirst()))));
        Button editor = new Button(I18n.t("object.openInEditor"));
        editor.setOnAction(e -> selected(top).ifPresent(row -> openInEditor.accept(row.get(1) + "\n")));
        VBox topPane = new VBox(8, new HBox(8, search, variable, onlyFollowed, details, follow, editor), top);
        VBox.setVgrow(top, Priority.ALWAYS);
        variable.setOnAction(e -> refresh());
        onlyFollowed.setOnAction(e -> refresh());

        gaps.setWrapText(true);
        VBox timePane = new VBox(8, consumption, new ScrollPane(gaps));

        column(waitQueries, "qhist.col.id", 0, 70);
        column(waitQueries, "admin.slow.query", 1, 600);
        column(waitQueries, "qhist.col.waitMs", 2, 120);
        waitQueries.setRowFactory(t -> openOnDoubleClick());
        A11y.name(category, I18n.t("qhist.category"));
        category.setPromptText(I18n.t("qhist.category"));
        category.setOnAction(e -> loadWaitQueries());
        Button waitDetails = new Button(I18n.t("qhist.details"));
        waitDetails.setOnAction(e -> openSelected(waitQueries));
        VBox waitPane = new VBox(8, waitNote, waits, new HBox(8, category, waitDetails), waitQueries);

        column(plans, "qhist.col.plan", 0, 70);
        timeColumn(plans, "qhist.col.first", 1);
        timeColumn(plans, "qhist.col.lastUse", 2);
        column(plans, "admin.slow.calls", 3, 90);
        column(plans, "admin.slow.mean", 4, 100);
        column(plans, "qhist.col.cpu", 5, 100);
        column(plans, "qhist.col.forced", 6, 70);
        plans.setPrefHeight(150);
        changes.setWrapText(true);
        for (TextArea text : List.of(firstText, secondText)) {
            text.setEditable(false);
            text.getStyleClass().add("mono");
        }
        A11y.name(firstPlan, I18n.t("qhist.planA"));
        A11y.name(secondPlan, I18n.t("qhist.planB"));
        A11y.name(firstText, I18n.t("qhist.planA"));
        A11y.name(secondText, I18n.t("qhist.planB"));
        firstPlan.setOnAction(e -> firstText.setText(planText.getOrDefault(firstPlan.getValue(), "")));
        secondPlan.setOnAction(e -> secondText.setText(planText.getOrDefault(secondPlan.getValue(), "")));
        VBox left = new VBox(4, firstPlan, firstText);
        VBox right = new VBox(4, secondPlan, secondText);
        VBox.setVgrow(firstText, Priority.ALWAYS);
        VBox.setVgrow(secondText, Priority.ALWAYS);
        SplitPane compare = new SplitPane(left, right);
        compare.setPrefHeight(220);
        VBox queryPane = new VBox(8, trend, changes, plans, new Label(I18n.t("qhist.compare")), compare);
        ScrollPane queryScroll = new ScrollPane(queryPane);
        queryScroll.setFitToWidth(true);

        queryTab = tab("qhist.tab.query", queryScroll);
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getTabs().addAll(tab("qhist.tab.top", topPane), tab("qhist.tab.time", timePane),
                tab("qhist.tab.waits", waitPane), queryTab);
        range.setOnAction(e -> {
            if (!range.getValue().isEmpty()) {
                refresh();
            }
        });
        metric.setOnAction(e -> refresh());
        stat.setOnAction(e -> refresh());

        FlowPane filters = new FlowPane(8, 6, range, from, to, metric, stat, refresh, cancel);
        VBox root = new VBox(8, state, new HBox(8, configure, fix, clear), filters, tabs, message);
        root.setPadding(new Insets(10));
        VBox.setVgrow(tabs, Priority.ALWAYS);
        stage = AdminWindows.open(I18n.t("qhist.title", profile.name()), root, 1100, 760);
        stage.setOnHidden(e -> cancel());
    }

    /** Apre la finestra di una connessione, o porta davanti quella aperta, e legge lo stato. */
    public static ServerQueryHistoryWindow show(AppContext app, ConnectionProfile profile, Consumer<String> openInEditor) {
        ServerQueryHistoryWindow already = OpenWindows.find(ServerQueryHistoryWindow.class, profile).orElse(null);
        if (already != null) {
            OpenWindows.front(already.stage);
            return already;
        }
        ServerQueryHistoryWindow w = open(app, profile, RoleEditor.plugin(app, profile).orElseThrow(), openInEditor);
        OpenWindows.opened(w.stage, w, profile);
        w.load();
        return w;
    }

    /** La finestra senza leggere dal server, per le prove. */
    public static ServerQueryHistoryWindow open(AppContext app, ConnectionProfile profile, DatabasePlugin plugin,
            Consumer<String> openInEditor) {
        last = new ServerQueryHistoryWindow(app, profile, plugin, openInEditor);
        return last;
    }

    /** L'ultima finestra aperta, per le prove. */
    public static ServerQueryHistoryWindow last() {
        return last;
    }

    public Stage stage() {
        return stage;
    }

    /** Il testo dello stato, per le prove. */
    public String stateText() {
        return state.getText();
    }

    /** Legge lo stato e poi la scheda aperta. */
    public void load() {
        read(history.statusSql(), 1, rows -> {
            if (rows.rows().isEmpty()) {
                message.setText(I18n.t("qhist.unavailable"));
                return;
            }
            apply(history.status(rows.rows().getFirst()));
            refresh();
        });
    }

    /** Mostra lo stato letto. */
    public void apply(Status read) {
        status = read;
        state.setText(QueryHistoryText.describe(read));
        configure.setDisable(profile.readOnly());
        clear.setDisable(profile.readOnly());
        fix.setVisible(!profile.readOnly() && read.actual() == State.READ_ONLY && QueryHistoryText.full(read));
        // Ridisegna le voci con «non disponibile».
        Metric chosen = metric.getValue();
        var converter = metric.getConverter();
        metric.setConverter(null);
        metric.setConverter(converter);
        metric.setValue(chosen);
    }

    private void configure(boolean suggested) {
        ServerQueryHistory.Settings start = QueryHistorySettings.from(history, status);
        if (!suggested && status.actual() == State.READ_ONLY) {
            start = new ServerQueryHistory.Settings(true, status.desired() != State.READ_ONLY, start.captureMode(),
                    (int) status.maxMb(), start.flushSeconds(), start.intervalMinutes(), start.retentionDays(),
                    start.waits(), null);
        }
        QueryHistorySettings.show(app, profile, history, status, start, openInEditor, this::load);
    }

    private Period period() {
        if (!range.getValue().isEmpty()) {
            Instant now = Instant.now();
            return new Period(now.minus(Duration.ofHours(Long.parseLong(range.getValue()))), now);
        }
        return new Period(parse(from.getText()), parse(to.getText()));
    }

    private static Instant parse(String text) {
        return LocalDateTime.parse(text.strip(), QueryHistoryText.TIME).atZone(ZoneId.systemDefault()).toInstant();
    }

    /** Rilegge classifica, consumo, attese e la query aperta. */
    private void refresh() {
        if (status == null) {
            return;
        }
        cancel();
        top.getItems().clear();
        consumption.getData().clear();
        gaps.setText("");
        Period period;
        try {
            period = period();
        } catch (DateTimeParseException | IllegalArgumentException e) {
            message.setText(I18n.t("qhist.badPeriod"));
            return;
        }
        message.setText(I18n.t("admin.grants.loading"));
        loadWaits(period);
        Metric m = metric.getValue();
        if (!history.metrics(status).contains(m)) {
            message.setText(I18n.t("qhist.unavailable"));
            return;
        }
        Set<Long> only = onlyFollowed.isSelected() ? followed.of(profile.id()) : null;
        read(history.topSql(m, stat.getValue(), period, search.getText(), variable.isSelected(), only, LIMIT), LIMIT,
                rows -> {
                    top.getItems().setAll(rows.rows());
                    message.setText(I18n.t("admin.slow.count", rows.rows().size()));
                });
        read(history.consumptionSql(m, period), 5000, rows -> showConsumption(rows, period));
        if (query != null) {
            loadQuery(period);
        }
    }

    /** Disegna il consumo: dove non ci sono dati la linea si interrompe e il tratto è elencato. */
    public void showConsumption(TextRows rows, Period period) {
        List<Point> points = rows.rows().stream().map(r -> new Point(Instant.ofEpochSecond(Long.parseLong(r.get(0))),
                Instant.ofEpochSecond(Long.parseLong(r.get(1))), number(r.get(2)))).toList();
        consumption.getData().clear();
        Instant now = Instant.now();
        for (List<Point> segment : HistoryAnalysis.segments(points)) {
            XYChart.Series<Number, Number> series = new XYChart.Series<>();
            for (Point p : segment) {
                XYChart.Data<Number, Number> data = new XYChart.Data<>(p.from().getEpochSecond(), p.value());
                series.getData().add(data);
            }
            consumption.getData().add(series);
            for (int i = 0; i < segment.size(); i++) {
                Point p = segment.get(i);
                javafx.scene.Node node = series.getData().get(i).getNode();
                if (node != null) {
                    // Un clic sceglie l'intervallo; con Maiusc lo allarga.
                    node.setOnMouseClicked(e -> choose(p, e.isShiftDown()));
                }
            }
        }
        List<String> lines = new ArrayList<>();
        if (!points.isEmpty() && HistoryAnalysis.incomplete(points.getLast(), now)) {
            lines.add(I18n.t("qhist.incomplete", QueryHistoryText.time(points.getLast().from())));
        }
        HistoryAnalysis.gaps(points, period.from(), period.to()).stream()
                // Il tratto più corto di un intervallo è solo il bordo del periodo.
                .filter(g -> status == null || Duration.between(g.from(), g.to()).toMinutes() >= status.intervalMinutes())
                .forEach(g -> lines.add(I18n.t("qhist.gap", QueryHistoryText.time(g.from()),
                        QueryHistoryText.time(g.to()))));
        gaps.setText(String.join("\n", lines));
    }

    /** Le righe sotto il grafico, per le prove. */
    public String gapsText() {
        return gaps.getText();
    }

    private void choose(Point p, boolean extend) {
        Instant start = p.from();
        Instant end = p.to();
        if (extend && range.getValue().isEmpty()) {
            try {
                Period old = period();
                start = old.from().isBefore(start) ? old.from() : start;
                end = old.to().isAfter(end) ? old.to() : end;
            } catch (DateTimeParseException | IllegalArgumentException e) {
                // I campi non erano leggibili: vale il solo intervallo.
            }
        }
        from.setText(QueryHistoryText.time(start));
        to.setText(QueryHistoryText.time(end));
        range.setValue("");
        refresh();
    }

    private void loadWaits(Period period) {
        waits.getData().clear();
        waitQueries.getItems().clear();
        category.getItems().clear();
        if (!history.waits(status)) {
            waitNote.setText(I18n.t("qhist.waitsUnavailable"));
            return;
        }
        waitNote.setText("");
        read(history.waitsSql(period), 20000, rows -> {
            Map<String, XYChart.Series<Number, Number>> series = new LinkedHashMap<>();
            for (List<String> r : rows.rows()) {
                series.computeIfAbsent(r.get(1), name -> {
                    XYChart.Series<Number, Number> s = new XYChart.Series<>();
                    s.setName(name);
                    return s;
                }).getData().add(new XYChart.Data<>(Long.parseLong(r.get(0)), number(r.get(2))));
            }
            waits.getData().addAll(series.values());
            category.getItems().setAll(new TreeSet<>(series.keySet()));
            waitNote.setText(series.isEmpty() ? I18n.t("qhist.noData") : "");
        });
    }

    private void loadWaitQueries() {
        String chosen = category.getValue();
        if (chosen == null) {
            return;
        }
        try {
            read(history.waitQueriesSql(chosen, period(), LIMIT), LIMIT,
                    rows -> waitQueries.getItems().setAll(rows.rows()));
        } catch (DateTimeParseException | IllegalArgumentException e) {
            message.setText(I18n.t("qhist.badPeriod"));
        }
    }

    private void openSelected(TableView<List<String>> table) {
        selected(table).ifPresent(row -> {
            query = Long.valueOf(row.getFirst());
            queryText = row.get(1);
            queryTab.setText(I18n.t("qhist.tab.queryId", query));
            tabs.getSelectionModel().select(queryTab);
            try {
                loadQuery(period());
            } catch (DateTimeParseException | IllegalArgumentException e) {
                message.setText(I18n.t("qhist.badPeriod"));
            }
        });
    }

    private void loadQuery(Period period) {
        trend.getData().clear();
        plans.getItems().clear();
        changes.setText("");
        planText.clear();
        firstPlan.getItems().clear();
        secondPlan.getItems().clear();
        firstText.clear();
        secondText.clear();
        trend.setTitle(SlowQueriesPane.preview(queryText).replaceAll("^(.{100}).+", "$1…"));
        read(history.trendSql(query, metric.getValue(), period), 20000, rows -> {
            Map<String, XYChart.Series<Number, Number>> series = new LinkedHashMap<>();
            List<Use> uses = new ArrayList<>();
            for (List<String> r : rows.rows()) {
                long at = Long.parseLong(r.get(0));
                uses.add(new Use(Instant.ofEpochSecond(at), Long.parseLong(r.get(1)), Long.parseLong(r.get(2))));
                series.computeIfAbsent(r.get(1), plan -> {
                    XYChart.Series<Number, Number> s = new XYChart.Series<>();
                    s.setName(I18n.t("qhist.planName", plan));
                    return s;
                }).getData().add(new XYChart.Data<>(at, number(r.get(3))));
            }
            trend.getData().addAll(series.values());
            changes.setText(String.join("\n", HistoryAnalysis.planChanges(uses).stream()
                    .map(c -> I18n.t("qhist.planChange", QueryHistoryText.time(c.at()), c.from(), c.to())).toList()));
        });
        read(history.plansSql(query, period), 100, rows -> {
            plans.getItems().setAll(rows.rows());
            for (List<String> r : rows.rows()) {
                planText.put(r.getFirst(), history.readablePlan(r.get(7)));
            }
            firstPlan.getItems().setAll(planText.keySet());
            secondPlan.getItems().setAll(planText.keySet());
            if (!planText.isEmpty()) {
                firstPlan.getSelectionModel().selectFirst();
                secondPlan.getSelectionModel().selectLast();
                firstText.setText(planText.get(firstPlan.getValue()));
                secondText.setText(planText.get(secondPlan.getValue()));
            }
        });
    }

    private void follow(long id) {
        CompletableFuture.supplyAsync(() -> followed.toggle(profile.id(), id), app.background())
                .whenComplete((ids, e) -> javafx.application.Platform.runLater(() -> {
                    if (e != null) {
                        message.setText(Fx.message(e));
                        return;
                    }
                    String key = ids.contains(id) ? "qhist.followed" : "qhist.unfollowed";
                    message.setText(I18n.t(key, id));
                    if (onlyFollowed.isSelected()) {
                        refresh();
                    }
                }));
    }

    private void read(String sql, int max, Consumer<TextRows> then) {
        CompletableFuture<MetadataService> md = app.sessions().connect(profile).thenApply(s -> {
            try {
                return s.metadata();
            } catch (deer.client.db.DatabaseException e) {
                throw new CompletionException(e);
            }
        });
        int generation = this.generation;
        CompletableFuture<TextRows> work = md.thenCompose(m -> {
            CancellableRead r = CancellableRead.start(m, sql, max, TIMEOUT_SECONDS);
            synchronized (reads) {
                reads.add(r);
                if (generation != this.generation) {
                    r.cancel();
                }
            }
            return r.result();
        });
        Fx.on(work, rows -> {
            if (generation == this.generation) {
                then.accept(rows);
            }
        }, e -> {
            if (generation == this.generation) {
                message.setText(I18n.t("admin.slow.failed", Fx.message(e)));
            }
        });
    }

    private volatile int generation;

    private void cancel() {
        synchronized (reads) {
            generation++;
            reads.forEach(CancellableRead::cancel);
            reads.clear();
        }
        message.setText("");
    }

    private javafx.scene.control.TableRow<List<String>> openOnDoubleClick() {
        var row = new javafx.scene.control.TableRow<List<String>>();
        row.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2 && !row.isEmpty()) {
                openSelected(row.getTableView());
            }
        });
        return row;
    }

    private static java.util.Optional<List<String>> selected(TableView<List<String>> table) {
        return java.util.Optional.ofNullable(table.getSelectionModel().getSelectedItem());
    }

    private static Tab tab(String key, javafx.scene.Node content) {
        String title = I18n.t(key);
        return new Tab(title, content);
    }

    private static LineChart<Number, Number> chart(String key) {
        NumberAxis x = new NumberAxis();
        x.setAutoRanging(true);
        x.setForceZeroInRange(false);
        x.setTickLabelFormatter(new StringConverter<>() {
            @Override
            public String toString(Number seconds) {
                return QueryHistoryText.time(Instant.ofEpochSecond(seconds.longValue()));
            }

            @Override
            public Number fromString(String text) {
                return 0;
            }
        });
        LineChart<Number, Number> chart = new LineChart<>(x, new NumberAxis());
        chart.setAnimated(false);
        chart.setPrefHeight(240);
        chart.setMinHeight(180);
        String name = I18n.t(key);
        return A11y.name(chart, name);
    }

    private static <T> StringConverter<T> converter(java.util.function.Function<T, String> text) {
        return new StringConverter<>() {
            @Override
            public String toString(T value) {
                return value == null ? "" : text.apply(value);
            }

            @Override
            public T fromString(String string) {
                return null;
            }
        };
    }

    private static void column(TableView<List<String>> table, String key, int index, double width) {
        String title = I18n.t(key);
        TableColumn<List<String>, String> c = new TableColumn<>(title);
        c.setCellValueFactory(cd -> {
            String value = index < cd.getValue().size() ? cd.getValue().get(index) : null;
            return new ReadOnlyStringWrapper(value == null ? I18n.t("qhist.unavailable")
                    : SlowQueriesPane.preview(value));
        });
        if (!key.equals("admin.slow.query")) {
            c.setComparator(java.util.Comparator.comparing(SlowQueriesPane::number,
                    java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder())));
        }
        c.setPrefWidth(width);
        table.getColumns().add(c);
    }

    private static void timeColumn(TableView<List<String>> table, String key, int index) {
        String title = I18n.t(key);
        TableColumn<List<String>, String> c = new TableColumn<>(title);
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(
                QueryHistoryText.time(Instant.ofEpochSecond(Long.parseLong(cd.getValue().get(index))))));
        c.setPrefWidth(130);
        table.getColumns().add(c);
    }

    private static double number(String text) {
        Double value = text == null ? null : SlowQueriesPane.number(text);
        return value == null ? 0 : value;
    }
}
