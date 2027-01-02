package deer.client.app.tools;

import deer.client.analysis.monitor.CounterRate;
import deer.client.analysis.monitor.HealthReport;
import deer.client.analysis.monitor.LogEntries;
import deer.client.analysis.monitor.MonitorStore;
import deer.client.analysis.monitor.Tables;
import deer.client.analysis.monitor.ThresholdWatch;
import deer.client.analysis.monitor.WaitBoard;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.FxPeriodic;
import deer.client.app.I18n;
import deer.client.app.PluginNames;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.monitor.ServerMonitor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.MetadataService;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * La salute del server: panoramica delle connessioni, indicatori con soglie,
 * attese, controlli, parametri e rapporti, confronto e registro. Niente legge
 * da solo finché non si accendono le letture periodiche della connessione.
 */
public final class ServerHealthWindow {
    private static final int MAX_ROWS = 5000;

    /** Le colonne e le righe di una query, come testo. */
    private record Grid(List<String> columns, List<List<String>> rows) {}

    private record Overview(String state, String database, String space, String sessions, String instance,
            String error) {}

    private final AppContext app;
    private final ConnectionProfile profile;
    private final DatabaseSession session;
    private final ServerMonitor monitor;
    private final MonitorStore store;
    private final Label status = new Label();
    private MonitorStore.Choices choices;

    private ServerHealthWindow(AppContext app, DatabaseSession session, MonitorStore store,
            MonitorStore.Choices choices) {
        this.app = app;
        this.session = session;
        this.profile = session.profile();
        this.monitor = session.plugin().monitor();
        this.store = store;
        this.choices = choices;
        status.getStyleClass().addAll("tool-status", "status-message");
        status.setWrapText(true);
    }

    /** Apre la finestra. */
    public static void show(AppContext app, ConnectionProfile profile) {
        String title = I18n.t("health.title", profile.name());
        MonitorStore store = new MonitorStore(app.platform().directories().config());
        Fx.on(app.sessions().connect(profile).thenCombine(CompletableFuture.supplyAsync(() -> {
            try {
                return store.load(profile.id());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }), (s, c) -> Map.entry(s, c)), pair -> {
            DatabaseSession session = pair.getKey();
            if (OpenWindows.front(ServerHealthWindow.class, session)) {
                return;
            }
            if (session.plugin().monitor() == ServerMonitor.NONE) {
                Fx.info(title, I18n.t("health.unsupported", PluginNames.of(session.plugin())));
                return;
            }
            new ServerHealthWindow(app, session, store, pair.getValue()).open(title);
        }, e -> Fx.error(title, e));
    }

    private void open(String title) {
        Readings readings = new Readings();
        TabPane tabs = new TabPane(tab("health.tab.overview", overview()), tab("health.tab.board", readings.board()),
                tab("health.tab.waits", readings.waits()), tab("health.tab.checks", checks()),
                tab("health.tab.history", HealthHistoryPane.of(store, profile.id(),
                        monitor.indicators().stream().map(ServerMonitor.Indicator::id).toList(),
                        id -> name("health.indicator.", id))),
                tab("health.tab.reports", reports()), tab("health.tab.compare", compare()),
                tab("health.tab.log", log()));
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        VBox.setVgrow(tabs, Priority.ALWAYS);
        VBox root = new VBox(8, tabs, status);
        root.setPadding(new Insets(10));
        Stage stage = ToolWindow.open(title, root, 980, 700);
        OpenWindows.opened(stage, ServerHealthWindow.class, session);
        stage.setOnHidden(e -> readings.timer.stop());
        readings.start();
    }

    // ------------------------------------------------------------------ indicatori e attese

    /** Le letture del quadro e delle attese, a mano o periodiche. */
    private final class Readings {
        private final TableView<List<String>> values = table("health.tab.board",
                List.of(t("health.col.indicator"), t("health.col.value"), t("health.col.threshold"),
                        t("health.col.state")));
        private final TableView<List<String>> waits = table("health.tab.waits",
                List.of(t("health.col.category"), t("health.col.sinceStart"), t("health.col.interval")));
        private final Map<String, CounterRate> rates = new LinkedHashMap<>();
        private final Map<String, ThresholdWatch> watches = new LinkedHashMap<>();
        private final Map<String, XYChart.Series<Number, Number>> history = new LinkedHashMap<>();
        private final ListView<String> alerts = A11y.name(new ListView<>(), t("health.alerts"));
        private final Spinner<Integer> seconds = new Spinner<>(2, 3600, choices.seconds());
        private final long begin = System.nanoTime();
        private WaitBoard board = new WaitBoard(monitor.sampledWaits());
        private FxPeriodic timer = new FxPeriodic(Duration.ofSeconds(choices.seconds()), this::sample);
        private boolean busy;

        Readings() {
            choices.thresholds().forEach((id, th) -> watches.put(id, new ThresholdWatch(th)));
        }

        void start() {
            if (choices.periodic()) {
                sample();
                timer.play();
            }
        }

        Node board() {
            ToggleButton periodic = new ToggleButton(t("health.periodic"));
            periodic.setSelected(choices.periodic());
            A11y.name(seconds, t("health.seconds"));
            seconds.setEditable(true);
            Runnable apply = () -> {
                timer.stop();
                timer = new FxPeriodic(Duration.ofSeconds(seconds.getValue()), this::sample);
                choose(new MonitorStore.Choices(periodic.isSelected(), seconds.getValue(), choices.thresholds()));
                start();
            };
            periodic.setOnAction(e -> apply.run());
            seconds.valueProperty().addListener((o, a, b) -> apply.run());

            XYChart.Series<Number, Number> shown = new XYChart.Series<>();
            LineChart<Number, Number> chart = ServerDashboard.chart(t("health.history"), shown);
            ComboBox<ServerMonitor.Indicator> indicator = combo("health.col.indicator", monitor.indicators(),
                    i -> name("health.indicator.", i.id()));
            Runnable redraw = () -> {
                shown.getData().clear();
                var series = indicator.getValue() == null ? null : history.get(indicator.getValue().id());
                if (series != null) {
                    series.getData().forEach(d -> ServerDashboard.add(shown, d.getXValue().doubleValue(),
                            d.getYValue().doubleValue()));
                }
            };
            indicator.setOnAction(e -> redraw.run());
            values.getItems().addListener((javafx.collections.ListChangeListener<List<String>>) c -> redraw.run());

            ComboBox<Boolean> direction = combo("health.col.threshold", List.of(true, false),
                    b -> t(b ? "health.above" : "health.below"));
            TextField limit = field("health.limit");
            Spinner<Integer> minimum = new Spinner<>(0, 86400, 60);
            minimum.setEditable(true);
            A11y.name(minimum, t("health.minimum"));
            Button set = button("health.threshold.set", () -> {
                var i = indicator.getValue();
                double value;
                try {
                    value = Double.parseDouble(limit.getText().strip().replace(',', '.'));
                } catch (NumberFormatException e) {
                    status.setText(t("health.badNumber"));
                    return;
                }
                threshold(i.id(), new ThresholdWatch.Threshold(value, direction.getValue(),
                        Duration.ofSeconds(minimum.getValue())));
            });
            Button remove = button("health.threshold.remove", () -> threshold(indicator.getValue().id(), null));
            Button now = button("health.readNow", this::sample);
            Button locks = button("health.locks", () -> LockMonitorDialog.show(app, profile));
            ContextMenu go = destinations();
            MenuButton goTo = new MenuButton(t("health.goTo"));
            destinations().getItems().forEach(goTo.getItems()::add);
            chart.setOnMouseClicked(e -> go.show(chart, e.getScreenX(), e.getScreenY()));
            Label note = new Label(t("health.alerts.note"));
            note.setWrapText(true);
            alerts.setPrefHeight(90);
            VBox box = new VBox(8, flow(now, periodic, seconds, locks, goTo), values,
                    flow(indicator, direction, limit, new Label(t("health.minimum")), minimum, set, remove), chart,
                    new Label(t("health.alerts")), alerts, note);
            chart.setPrefHeight(220);
            return scroll(box);
        }

        /** Dove guardare il problema che il grafico mostra. */
        private ContextMenu destinations() {
            ContextMenu menu = new ContextMenu();
            destination(menu, "health.goTo.sessions", () -> LockMonitorDialog.show(app, profile));
            monitor.reports().stream().filter(r -> r.id().equals("disk") || r.id().equals("files")).findFirst()
                    .ifPresent(r -> destination(menu, "health.goTo.files", () -> fetch(r, grid -> {
                        TableView<List<String>> table = table("health.goTo.files", List.of());
                        columns(table, grid.columns());
                        table.getItems().setAll(grid.rows());
                        ToolWindow.open(t("health.goTo.files"), new VBox(table), 700, 420);
                    })));
            if (session.plugin().eventSessions().isPresent()) {
                destination(menu, "health.goTo.events",
                        () -> deer.client.app.events.EventSessionsWindow.show(app, profile));
            }
            if (session.plugin().admin().queryPlans()
                    .map(deer.client.db.advisor.QueryPlans::readsMissingIndexes).orElse(false)) {
                destination(menu, "health.goTo.indexes", () -> deer.client.app.admin.MissingIndexesWindow.show(app,
                        profile, session.plugin(), sql -> { }));
            }
            return menu;
        }

        private void destination(ContextMenu menu, String key, Runnable open) {
            MenuItem item = new MenuItem(t(key));
            item.setOnAction(e -> open.run());
            menu.getItems().add(item);
        }

        private void threshold(String id, ThresholdWatch.Threshold value) {
            Map<String, ThresholdWatch.Threshold> next = new LinkedHashMap<>(choices.thresholds());
            if (value == null) {
                next.remove(id);
                watches.remove(id);
            } else {
                next.put(id, value);
                watches.put(id, new ThresholdWatch(value));
            }
            choose(new MonitorStore.Choices(choices.periodic(), choices.seconds(), next));
            sample();
        }

        Node waits() {
            Button now = button("health.readNow", this::sample);
            Button reset = button("health.waits.reset", () -> {
                board = new WaitBoard(monitor.sampledWaits());
                sample();
            });
            Label note = new Label(t(monitor.sampledWaits() ? "health.waits.sampled" : "health.waits.note"));
            note.setWrapText(true);
            VBox.setVgrow(waits, Priority.ALWAYS);
            return new VBox(8, flow(now, reset), note, waits);
        }

        private record Sample(Map<String, Double> values, Map<String, String> errors, Map<String, Double> waits,
                String start, String waitError) {}

        private void sample() {
            if (busy) {
                return;
            }
            busy = true;
            Fx.on(read(session, (c, p) -> {
                Map<String, Double> read = new LinkedHashMap<>();
                Map<String, String> errors = new LinkedHashMap<>();
                for (var i : monitor.indicators()) {
                    try {
                        Grid g = grid(c, i.sql(), 1);
                        read.put(i.id(), g.rows().isEmpty() ? Double.NaN
                                : StatsSeries.number(g.rows().getFirst().getFirst()));
                    } catch (SQLException e) {
                        errors.put(i.id(), i.permission() + ": " + e.getMessage());
                    }
                }
                Map<String, Double> waiting = new LinkedHashMap<>();
                String startedAt = "";
                String waitError = null;
                var report = monitor.waits().orElse(null);
                if (report != null) {
                    try {
                        for (var row : grid(c, report.sql(), MAX_ROWS).rows()) {
                            waiting.put(row.get(0), StatsSeries.number(row.get(1)));
                            startedAt = Objects.toString(row.get(2), "");
                        }
                    } catch (SQLException e) {
                        waitError = report.permission() + ": " + e.getMessage();
                    }
                }
                return new Sample(read, errors, waiting, startedAt, waitError);
            }), this::apply, e -> {
                busy = false;
                status.setText(Fx.message(e));
            });
        }

        private void apply(Sample s) {
            busy = false;
            long nanos = System.nanoTime();
            List<List<String>> rows = new ArrayList<>();
            Map<String, Double> kept = new LinkedHashMap<>();
            for (var i : monitor.indicators()) {
                String name = name("health.indicator.", i.id());
                double v = s.values().getOrDefault(i.id(), Double.NaN);
                if (i.counter() && !Double.isNaN(v)) {
                    v = rates.computeIfAbsent(i.id(), k -> new CounterRate()).add(v, nanos);
                }
                double value = v;
                ThresholdWatch watch = watches.get(i.id());
                if (watch != null) {
                    watch.add(value, Instant.now()).ifPresent(a -> alerts.getItems().addFirst(I18n.t(
                            a.started() ? "health.alert.start" : "health.alert.end", time(), name, number(a.value()),
                            number(a.limit()), t("health.alert.next"))));
                }
                if (!Double.isNaN(value)) {
                    kept.put(i.id(), value);
                    ServerDashboard.add(history.computeIfAbsent(i.id(), k -> new XYChart.Series<>()),
                            (nanos - begin) / 1e9, value);
                }
                String error = s.errors().get(i.id());
                rows.add(List.of(name, error != null ? t("health.notRun") : number(value),
                        watch == null ? "" : t(watch.threshold().above() ? "health.above" : "health.below") + " "
                                + number(watch.threshold().limit()),
                        error != null ? error : watch != null && watch.raised() ? t("health.exceeded") : ""));
            }
            values.getItems().setAll(rows);
            long at = System.currentTimeMillis();
            String id = profile.id();
            write(() -> store.append(id, at, kept));
            if (s.waitError() != null) {
                status.setText(s.waitError());
                return;
            }
            board.add(s.waits(), s.start());
            waits.getItems().setAll(board.waits().stream().map(w -> List.of(w.category(),
                    number(w.sinceStart() / 1000), number(w.interval() / 1000))).toList());
            status.setText(I18n.t("health.readAt", time()));
        }
    }

    private void choose(MonitorStore.Choices next) {
        choices = next;
        String id = profile.id();
        write(() -> store.save(id, next));
    }

    // ------------------------------------------------------------------ panoramica

    private Node overview() {
        Map<ConnectionProfile, CheckBox> boxes = new LinkedHashMap<>();
        VBox list = new VBox(4);
        for (ConnectionProfile p : app.sqlConnections()) {
            CheckBox box = new CheckBox(p.name());
            box.setSelected(p.id().equals(profile.id()));
            boxes.put(p, box);
            list.getChildren().add(box);
        }
        TableView<List<String>> table = table("health.tab.overview",
                List.of(t("health.col.connection"), t("health.col.state"), t("health.col.database"),
                        t("health.col.space"), t("health.col.sessions"), t("health.col.instance"),
                        t("health.col.lastError")));
        Button check = button("health.overview.check", () -> {
            table.getItems().clear();
            boxes.forEach((p, box) -> {
                if (box.isSelected()) {
                    inspect(p, o -> table.getItems().add(List.of(p.name(), o.state(), o.database(), o.space(),
                            o.sessions(), o.instance(), o.error())));
                }
            });
        });
        ScrollPane choose = new ScrollPane(list);
        choose.setPrefHeight(150);
        VBox.setVgrow(table, Priority.ALWAYS);
        return new VBox(8, choose, flow(check), table);
    }

    private void inspect(ConnectionProfile p, Consumer<Overview> done) {
        ServerMonitor engine;
        try {
            engine = app.connectionFactory().plugin(p).monitor();
        } catch (DatabaseException e) {
            done.accept(new Overview(t("health.state.error"), "", "", "", "", Fx.message(e)));
            return;
        }
        Fx.on(app.sessions().connect(p), s -> Fx.on(read(s, (c, plugin) -> {
            String space = single(c, engine.comparisons().stream().filter(r -> r.id().equals("space"))
                    .findFirst().orElse(null), true);
            var active = engine.indicators().stream().filter(i -> i.id().equals("sessions_active")).findFirst()
                    .map(i -> new ServerMonitor.Report(i.id(), i.sql(), i.permission())).orElse(null);
            return new Overview(t("health.state.ok"), s.databaseName(), space, single(c, active, false),
                    single(c, engine.instanceStatus().orElse(null), false), "");
        }), done, e -> done.accept(failed(engine, e))), e -> done.accept(failed(engine, e)));
    }

    private static Overview failed(ServerMonitor engine, Throwable error) {
        ServerMonitor.State state = ServerMonitor.State.ERROR;
        for (Throwable x = error; x != null && state == ServerMonitor.State.ERROR; x = x.getCause()) {
            if (x instanceof DatabaseException d) {
                state = engine.classify(d.sqlState(), d.vendorCode());
            } else if (x instanceof SQLException q) {
                state = engine.classify(q.getSQLState(), q.getErrorCode());
            }
        }
        String key = "health.state." + state.name().toLowerCase(java.util.Locale.ROOT);
        return new Overview(I18n.t(key), "", "", "", "", Fx.message(error));
    }

    /** Il primo valore, o la somma della seconda colonna; «non eseguito» se la query fallisce. */
    private static String single(Connection c, ServerMonitor.Report report, boolean sum) {
        if (report == null) {
            return "";
        }
        try {
            Grid g = grid(c, report.sql(), MAX_ROWS);
            if (sum) {
                return number(g.rows().stream().mapToDouble(r -> StatsSeries.number(r.get(1)))
                        .filter(d -> !Double.isNaN(d)).sum());
            }
            return g.rows().isEmpty() ? "" : Objects.toString(g.rows().getFirst().getFirst(), "");
        } catch (SQLException e) {
            return t("health.notRun") + " (" + report.permission() + ")";
        }
    }

    // ------------------------------------------------------------------ controlli

    private Node checks() {
        TableView<List<String>> table = table("health.tab.checks",
                List.of(t("health.col.check"), t("health.col.state"), t("health.col.object"), t("health.col.value"),
                        t("health.col.next"), t("health.col.change")));
        Label summary = new Label();
        summary.setWrapText(true);
        Button export = button("health.export", () -> export(table, I18n.t("health.report.title", profile.name())));
        export.setDisable(true);
        Button run = button("health.checks.run", () -> {
            status.setText(t("health.reading"));
            String id = profile.id();
            var reading = read(session, (c, p) -> HealthRun.run(c, monitor));
            Fx.on(reading.thenApplyAsync(report -> {
                try {
                    return Map.entry(report, HealthRun.store(store, id, report));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }), pair -> {
                HealthReport report = pair.getKey();
                var change = pair.getValue().map(report::since).orElse(null);
                table.getItems().setAll(rows(report, change));
                summary.setText(change == null ? t("health.checks.first")
                        : I18n.t("health.checks.change", pair.getValue().get().when(), change.added().size(),
                                change.resolved().size(), change.remaining().size()));
                export.setDisable(false);
                status.setText(I18n.t("health.readAt", time()));
            }, e -> status.setText(Fx.message(e)));
        });
        VBox.setVgrow(table, Priority.ALWAYS);
        return new VBox(8, flow(run, export), summary, table);
    }

    private static List<List<String>> rows(HealthReport report, HealthReport.Change change) {
        List<List<String>> out = new ArrayList<>();
        for (var r : report.results()) {
            String check = name("health.check.", r.check());
            String state = t(switch (r.status()) {
                case PASSED -> "health.passed";
                case FAILED -> "health.failed";
                case NOT_RUN -> "health.notRun";
            });
            if (r.problems().isEmpty()) {
                out.add(List.of(check, state, "", "",
                        r.status() == HealthReport.Status.NOT_RUN ? r.detail() : "", ""));
            }
            for (var p : r.problems()) {
                boolean added = change != null
                        && change.added().contains(new HealthReport.Finding(r.check(), p.object()));
                out.add(List.of(check, state, p.object(), p.value(), name("health.next.", r.check()),
                        change == null ? "" : t(added ? "health.new" : "health.remaining")));
            }
        }
        if (change != null) {
            for (var f : change.resolved()) {
                out.add(List.of(name("health.check.", f.check()), "", f.object(), "", "", t("health.resolved")));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ parametri e rapporti

    private Node reports() {
        List<ServerMonitor.Report> all = new ArrayList<>(monitor.parameters());
        all.addAll(monitor.reports());
        ComboBox<ServerMonitor.Report> choice = combo("health.tab.reports", all, r -> name("health.list.", r.id()));
        CheckBox changed = new CheckBox(t("health.nonDefault"));
        TextField search = field("health.search");
        TableView<List<String>> table = table("health.tab.reports", List.of());
        Grid[] last = {new Grid(List.of(), List.of())};
        boolean[] parameters = {false};
        Runnable filter = () -> {
            String needle = search.getText().strip().toLowerCase(java.util.Locale.ROOT);
            table.getItems().setAll(last[0].rows().stream()
                    .filter(r -> !parameters[0] || !changed.isSelected() || "1".equals(r.get(2)))
                    .filter(r -> needle.isEmpty() || r.stream().anyMatch(
                            v -> v != null && v.toLowerCase(java.util.Locale.ROOT).contains(needle)))
                    .toList());
        };
        changed.setOnAction(e -> filter.run());
        search.textProperty().addListener((o, a, b) -> filter.run());
        Button load = button("health.load", () -> {
            var report = choice.getValue();
            fetch(report, grid -> {
                last[0] = grid;
                parameters[0] = monitor.parameters().contains(report);
                columns(table, grid.columns());
                filter.run();
            });
        });
        Button export = button("health.export", () -> export(table, name("health.list.", choice.getValue().id())));
        load.setDisable(all.isEmpty());
        export.setDisable(all.isEmpty());
        VBox.setVgrow(table, Priority.ALWAYS);
        return new VBox(8, flow(choice, load, changed, search, export), table);
    }

    private void fetch(ServerMonitor.Report report, Consumer<Grid> done) {
        status.setText(t("health.reading"));
        Fx.on(read(session, (c, p) -> grid(c, report.sql(), MAX_ROWS)), grid -> {
            status.setText(I18n.t("health.rows", grid.rows().size()));
            done.accept(grid);
        }, e -> status.setText(t("health.notRun") + " (" + report.permission() + "): " + Fx.message(e)));
    }

    // ------------------------------------------------------------------ confronto

    private Node compare() {
        List<ServerMonitor.Report> all = new ArrayList<>(monitor.parameters());
        all.addAll(monitor.comparisons());
        ComboBox<ServerMonitor.Report> choice = combo("health.tab.compare", all, r -> name("health.list.", r.id()));
        List<ConnectionProfile> others = app.sqlConnections().stream()
                .filter(p -> !p.id().equals(profile.id()) && p.driverId().equals(profile.driverId())).toList();
        ComboBox<ConnectionProfile> other = combo("health.compare.other", others, ConnectionProfile::name);
        TableView<List<String>> table = table("health.tab.compare",
                List.of(t("health.col.object"), profile.name(), t("health.compare.other")));
        Button go = button("health.compare.run", () -> {
            var report = choice.getValue();
            ConnectionProfile second = other.getValue();
            status.setText(t("health.reading"));
            var left = read(session, (c, p) -> grid(c, report.sql(), MAX_ROWS));
            var right = app.sessions().connect(second)
                    .thenCompose(s -> read(s, (c, p) -> grid(c, report.sql(), MAX_ROWS)));
            Fx.on(left.thenCombine(right, (a, b) -> Tables.compare(Tables.keyed(a.rows()), Tables.keyed(b.rows()))),
                    differences -> {
                        table.getColumns().get(2).setText(second.name());
                        table.getItems().setAll(differences.stream().map(d -> List.of(d.key(),
                                Objects.toString(d.left(), t("health.missing")),
                                Objects.toString(d.right(), t("health.missing")))).toList());
                        status.setText(I18n.t("health.compare.count", differences.size()));
                    }, e -> status.setText(t("health.notRun") + " (" + report.permission() + "): " + Fx.message(e)));
        });
        go.setDisable(others.isEmpty() || all.isEmpty());
        Button export = button("health.export", () -> export(table, t("health.tab.compare")));
        VBox.setVgrow(table, Priority.ALWAYS);
        return new VBox(8, flow(choice, other, go, export), table);
    }

    // ------------------------------------------------------------------ registro

    private Node log() {
        ComboBox<ServerMonitor.ErrorLog> choice = combo("health.tab.log", monitor.errorLogs(),
                l -> name("health.log.", l.id()));
        Spinner<Integer> archive = new Spinner<>(0, 99, 0);
        A11y.name(archive, t("health.log.archive"));
        ComboBox<LogEntries.Severity> severity = combo("health.log.severity", List.of(LogEntries.Severity.values()),
                s -> name("health.severity.", s.name().toLowerCase(java.util.Locale.ROOT)));
        TextField from = field("health.log.from");
        TextField to = field("health.log.to");
        TextField search = field("health.search");
        CheckBox group = new CheckBox(t("health.log.group"));
        TableView<List<String>> table = table("health.tab.log", List.of(t("health.col.time"),
                t("health.log.severity"), t("health.col.message"), t("health.col.count")));
        List<LogEntries.Entry> entries = new ArrayList<>();
        Runnable filter = () -> {
            var shown = LogEntries.filter(entries, severity.getValue(), from.getText(), to.getText(),
                    search.getText());
            table.getItems().setAll((group.isSelected() ? LogEntries.grouped(shown) : shown).stream()
                    .map(e -> List.of(e.time(),
                            name("health.severity.", e.severity().name().toLowerCase(java.util.Locale.ROOT)),
                            e.message(), String.valueOf(e.count())))
                    .toList());
        };
        severity.setOnAction(e -> filter.run());
        group.setOnAction(e -> filter.run());
        for (TextField f : List.of(from, to, search)) {
            f.textProperty().addListener((o, a, b) -> filter.run());
        }
        Button load = button("health.load", () -> {
            var chosen = choice.getValue();
            String sql = chosen.sql().replace("{archive}", String.valueOf(Math.min(archive.getValue(),
                    chosen.archives())));
            status.setText(t("health.reading"));
            Fx.on(read(session, (c, p) -> LogEntries.read(grid(c, sql, 20_000).rows())), read -> {
                entries.clear();
                entries.addAll(read);
                filter.run();
                status.setText(I18n.t("health.rows", read.size()));
            }, e -> status.setText(t("health.notRun") + " (" + chosen.permission() + "): " + Fx.message(e)));
        });
        Label explanation = new Label();
        explanation.setWrapText(true);
        table.getSelectionModel().selectedItemProperty().addListener((o, a, row) -> {
            String code = row == null ? "" : LogEntries.code(row.get(2));
            String key = "health.explain." + code;
            explanation.setText(code.isEmpty() ? "" : I18n.t(key));
        });
        Button rotate = button("health.log.rotate", () -> {
            String sql = choice.getValue().rotate().orElseThrow();
            if (Fx.confirm(t("health.log.rotate"), I18n.t("health.log.rotate.confirm", profile.name(),
                    profile.environment(), sql))) {
                Fx.on(session.execute(sql, ExecutionOptions.DEFAULT.confirm()),
                        r -> status.setText(t("health.log.rotated")), e -> status.setText(Fx.message(e)));
            }
        });
        Runnable enable = () -> {
            var chosen = choice.getValue();
            load.setDisable(chosen == null);
            archive.setDisable(chosen == null || chosen.archives() == 0);
            rotate.setDisable(chosen == null || chosen.rotate().isEmpty() || profile.readOnly());
        };
        choice.setOnAction(e -> enable.run());
        enable.run();
        VBox.setVgrow(table, Priority.ALWAYS);
        return new VBox(8, flow(choice, new Label(t("health.log.archive")), archive, load, rotate),
                flow(severity, from, to, search, group), table);
    }

    // ------------------------------------------------------------------ pezzi comuni

    private void export(TableView<List<String>> table, String title) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(t("health.export"));
        chooser.setInitialFileName("report.html");
        chooser.getExtensionFilters().addAll(new FileChooser.ExtensionFilter("HTML", "*.html"),
                new FileChooser.ExtensionFilter("CSV", "*.csv"));
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, table.getScene().getWindow());
        if (file == null) {
            return;
        }
        List<String> columns = table.getColumns().stream().map(TableColumn::getText).toList();
        List<List<String>> rows = List.copyOf(table.getItems());
        write(() -> Files.writeString(file.toPath(), file.getName().endsWith(".csv") ? Tables.csv(columns, rows)
                : Tables.html(title, columns, rows), StandardCharsets.UTF_8));
    }

    @FunctionalInterface
    private interface Writing {
        void run() throws IOException;
    }

    private void write(Writing writing) {
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                writing.run();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }), done -> { }, e -> status.setText(Fx.message(e)));
    }

    private static Grid grid(Connection c, String sql, int max) throws SQLException {
        try (var st = c.createStatement()) {
            st.setMaxRows(max);
            st.setQueryTimeout(30);
            try (var rs = st.executeQuery(sql)) {
                var md = rs.getMetaData();
                List<String> columns = new ArrayList<>();
                for (int i = 1; i <= md.getColumnCount(); i++) {
                    columns.add(md.getColumnLabel(i));
                }
                List<List<String>> rows = new ArrayList<>();
                while (rows.size() < max && rs.next()) {
                    List<String> row = new ArrayList<>();
                    for (int i = 1; i <= columns.size(); i++) {
                        row.add(rs.getString(i));
                    }
                    rows.add(row);
                }
                return new Grid(columns, rows);
            }
        }
    }

    private static <T> CompletableFuture<T> read(DatabaseSession s, MetadataService.ConnectionWork<T> work) {
        try {
            return s.metadata().read(work);
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private static String t(String key) {
        return I18n.t(key);
    }

    private static String name(String prefix, String id) {
        String key = prefix + id;
        return I18n.t(key);
    }

    private static String time() {
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
    }

    private static String number(double v) {
        return Double.isNaN(v) ? "—" : v == Math.rint(v) ? String.valueOf((long) v) : String.format("%.2f", v);
    }

    private static Tab tab(String key, Node content) {
        VBox box = new VBox(content);
        VBox.setVgrow(content, Priority.ALWAYS);
        box.setPadding(new Insets(8));
        return new Tab(I18n.t(key), box);
    }

    private static ScrollPane scroll(Node content) {
        ScrollPane pane = new ScrollPane(content);
        pane.setFitToWidth(true);
        return pane;
    }

    private static FlowPane flow(Node... nodes) {
        FlowPane pane = new FlowPane(8, 6, nodes);
        pane.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        return pane;
    }

    private static Button button(String key, Runnable action) {
        Button b = new Button(I18n.t(key));
        b.setOnAction(e -> action.run());
        return b;
    }

    private static TextField field(String key) {
        TextField f = A11y.name(new TextField(), I18n.t(key));
        f.setPromptText(I18n.t(key));
        return f;
    }

    private static <T> ComboBox<T> combo(String key, List<T> items,
            java.util.function.Function<T, String> label) {
        ComboBox<T> box = A11y.name(new ComboBox<>(FXCollections.observableArrayList(items)), I18n.t(key));
        box.setConverter(new StringConverter<T>() {
            @Override
            public String toString(T item) {
                return item == null ? "" : label.apply(item);
            }

            @Override
            public T fromString(String text) {
                return null;
            }
        });
        box.getSelectionModel().selectFirst();
        return box;
    }

    private static TableView<List<String>> table(String key, List<String> columns) {
        TableView<List<String>> table = A11y.name(new TableView<>(), I18n.t(key));
        table.setPrefHeight(260);
        columns(table, columns);
        return table;
    }

    private static void columns(TableView<List<String>> table, List<String> names) {
        table.getColumns().clear();
        for (int i = 0; i < names.size(); i++) {
            int index = i;
            TableColumn<List<String>, String> column = new TableColumn<>(names.get(i));
            column.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().get(index)));
            column.setPrefWidth(150);
            table.getColumns().add(column);
        }
    }
}
