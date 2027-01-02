package deer.client.app.admin;

import deer.client.analysis.querystats.LiteralMasker;
import deer.client.analysis.querystats.QueryComparison;
import deer.client.analysis.querystats.QueryStatsSettings;
import deer.client.analysis.querystats.QueryStatsStore;
import deer.client.analysis.querystats.QueryTimeline;
import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.automation.Automation;
import deer.client.app.automation.QueryStats;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.DatabaseException;
import deer.client.db.admin.QueryHistory;
import java.io.IOException;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * Le query nel tempo: si scelgono due periodi e si vede che cosa è peggiorato, che cosa è nuovo, che cosa ha
 * cambiato piano. Legge le fotografie locali o, a richiesta, la storia che il server conserva.
 */
public final class QueryHistoryWindow {
    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
            .withZone(ZONE);

    private final AppContext app;
    private final ConnectionProfile profile;
    private final DatabasePlugin plugin;
    private final Consumer<String> openInEditor;
    private final Automation automation;
    private final QueryStats stats;
    private final Stage stage;
    private final CheckBox enabled = new CheckBox(I18n.t("queryhistory.enabled"));
    private final Spinner<Integer> minutes = spinner(5, 1440, 60, "queryhistory.minutes");
    private final Spinner<Integer> days = spinner(1, 365, 30, "queryhistory.days");
    private final Spinner<Integer> megabytes = spinner(1, 1000, 50, "queryhistory.megabytes");
    private final CheckBox server = new CheckBox(I18n.t("queryhistory.server"));
    private final DatePicker fromBefore = picker("queryhistory.beforeFrom");
    private final DatePicker toBefore = picker("queryhistory.beforeTo");
    private final DatePicker fromAfter = picker("queryhistory.afterFrom");
    private final DatePicker toAfter = picker("queryhistory.afterTo");
    private final TabPane lists = new TabPane();
    private final List<TableView<QueryComparison.Change>> tables = new ArrayList<>();
    private final LineChart<Number, Number> mean = chart("queryhistory.chartMean");
    private final LineChart<Number, Number> runs = chart("queryhistory.chartRuns");
    private final Label status = new Label();
    private final Label holes = new Label();
    private Result shown;
    private QueryComparison.Change selected;

    private record Result(QueryComparison comparison, QueryTimeline whole, Map<String, String> texts, Instant origin) {}

    private record Period(Instant from, Instant to) {}

    private QueryHistoryWindow(AppContext app, ConnectionProfile profile, DatabasePlugin plugin,
            Consumer<String> openInEditor) {
        this.app = app;
        this.profile = profile;
        this.plugin = plugin;
        this.openInEditor = openInEditor;
        this.automation = Automation.of(app);
        this.stats = automation.queryStats();
        QueryHistory history = plugin.admin().queryHistory().orElseThrow();

        Label onlyOpen = wrapped(I18n.t("queryhistory.onlyWhileOpen"));
        Button now = new Button(I18n.t("queryhistory.takeNow"));
        now.setOnAction(e -> takeNow());
        Button delete = new Button(I18n.t("queryhistory.deleteAll"));
        delete.setOnAction(e -> deleteAll());
        enabled.setDisable(true);
        enabled.setOnAction(e -> {
            boolean on = enabled.isSelected();
            report(automation.files().submit(() -> {
                stats.settings().setEnabled(profile.id(), on);
                return null;
            }));
        });
        FlowPane collect = new FlowPane(8, 6, enabled, new Label(I18n.t("queryhistory.minutes")), minutes,
                new Label(I18n.t("queryhistory.days")), days, new Label(I18n.t("queryhistory.megabytes")), megabytes,
                now, delete);
        // AWR chiede una licenza: dove la policy la vieta resta la storia locale.
        server.setVisible(!history.serverHistorySql().isEmpty()
                && !(history.serverHistoryLicensed() && app.policy().forbidLicensedDiagnostics()));
        server.setManaged(server.isVisible());
        Label notice = wrapped(ExplanationTexts.text(history.serverHistoryNotice()));
        notice.visibleProperty().bind(server.selectedProperty());
        notice.managedProperty().bind(server.selectedProperty());

        ChoiceBox<String> preset = A11y.name(new ChoiceBox<>(), I18n.t("queryhistory.preset"));
        preset.getItems().addAll(I18n.t("queryhistory.presetYesterday"), I18n.t("queryhistory.presetToday"),
                I18n.t("queryhistory.presetWeek"));
        preset.getSelectionModel().selectedIndexProperty().addListener((o, a, i) -> apply(i.intValue()));
        preset.getSelectionModel().select(0);
        Button compare = new Button(I18n.t("queryhistory.compare"));
        compare.getStyleClass().add("accent");
        compare.setOnAction(e -> compare());
        FlowPane periods = new FlowPane(8, 6, preset, new Label(I18n.t("queryhistory.before")), fromBefore, toBefore,
                new Label(I18n.t("queryhistory.after")), fromAfter, toAfter, server, compare);

        for (String key : List.of("queryhistory.worse", "queryhistory.added", "queryhistory.planChanged",
                "queryhistory.moreRuns")) {
            TableView<QueryComparison.Change> table = table(key);
            tables.add(table);
            Tab tab = new Tab(I18n.t(key), table);
            tab.setClosable(false);
            lists.getTabs().add(tab);
        }
        plugin.admin().serverQueryHistory().ifPresent(h -> lists.getTabs().add(new MetricRegressionTab(app, profile,
                h, this::periodBounds).tab(openInEditor)));
        Button open = new Button(I18n.t("object.openInEditor"));
        open.setOnAction(e -> selectedText().ifPresent(q -> openInEditor.accept(q + "\n")));
        Button explain = new Button(I18n.t("admin.slow.explain"));
        explain.setOnAction(e -> selectedText().ifPresent(q -> openInEditor.accept(
                String.join(";\n", plugin.explain(q, false)) + ";\n")));
        Button advise = new Button(I18n.t("advisor.slow.advise"));
        advise.setDisable(plugin.admin().queryPlans().isEmpty());
        advise.setOnAction(e -> selectedText().ifPresent(q -> QueryAdvisorPane.show(app, profile, plugin, q, q,
                openInEditor, null)));
        HBox charts = new HBox(8, mean, runs);
        HBox.setHgrow(mean, Priority.ALWAYS);
        HBox.setHgrow(runs, Priority.ALWAYS);
        VBox root = new VBox(8, onlyOpen, collect, periods, notice, status, lists, new HBox(8, open, explain, advise),
                charts, holes);
        root.setPadding(new Insets(10));
        status.setWrapText(true);
        holes.setWrapText(true);
        holes.getStyleClass().add("muted");
        VBox.setVgrow(lists, Priority.ALWAYS);
        stage = AdminWindows.open(I18n.t("queryhistory.title", profile.name()), root, 1060, 760);
        load();
    }

    public static QueryHistoryWindow show(AppContext app, ConnectionProfile profile, DatabasePlugin plugin,
            Consumer<String> openInEditor) {
        return new QueryHistoryWindow(app, profile, plugin, openInEditor);
    }

    public Stage stage() {
        return stage;
    }

    private void load() {
        Fx.on(automation.files().submit(() -> stats.settings().read()), d -> {
            enabled.setSelected(d.enabled().contains(profile.id()));
            enabled.setDisable(false);
            minutes.getValueFactory().setValue(d.minutes());
            days.getValueFactory().setValue(d.days());
            megabytes.getValueFactory().setValue(d.megabytes());
            for (Spinner<Integer> s : List.of(minutes, days, megabytes)) {
                s.valueProperty().addListener((o, a, v) -> saveLimits());
            }
        }, e -> status.setText(I18n.t("queryhistory.failed", Fx.message(e))));
    }

    private void saveLimits() {
        int m = minutes.getValue();
        int d = days.getValue();
        int mb = megabytes.getValue();
        report(automation.files().submit(() -> {
            stats.settings().setLimits(m, d, mb);
            return null;
        }));
    }

    private void report(CompletableFuture<?> work) {
        Fx.on(work, x -> { }, e -> status.setText(I18n.t("queryhistory.failed", Fx.message(e))));
    }

    private void takeNow() {
        status.setText(I18n.t("admin.grants.loading"));
        Fx.on(app.sessions().connect(profile).thenCompose(stats::take),
                done -> status.setText(I18n.t(done ? "queryhistory.taken" : "queryhistory.notTaken")),
                e -> status.setText(I18n.t("queryhistory.failed", Fx.message(e))));
    }

    private void deleteAll() {
        Alert ask = new Alert(Alert.AlertType.CONFIRMATION, I18n.t("queryhistory.deleteAsk"), ButtonType.OK,
                ButtonType.CANCEL);
        ask.initOwner(stage);
        ask.setHeaderText(null);
        if (ask.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) {
            return;
        }
        Fx.on(automation.files().submit(() -> {
            stats.store().deleteAll();
            return null;
        }), x -> {
            shown = null;
            tables.forEach(t -> t.getItems().clear());
            plot(null);
            status.setText(I18n.t("queryhistory.deleted"));
        }, e -> status.setText(I18n.t("queryhistory.failed", Fx.message(e))));
    }

    private void apply(int preset) {
        LocalDate today = LocalDate.now();
        LocalDate day = preset == 1 ? today : today.minusDays(1);
        int length = preset == 2 ? 7 : 1;
        int earlier = preset == 1 ? 1 : 7;
        fromAfter.setValue(day.minusDays(length - 1L));
        toAfter.setValue(day);
        fromBefore.setValue(fromAfter.getValue().minusDays(earlier));
        toBefore.setValue(day.minusDays(earlier));
    }

    private Period period(DatePicker from, DatePicker to) {
        return new Period(from.getValue().atStartOfDay(ZONE).toInstant(),
                to.getValue().plusDays(1).atStartOfDay(ZONE).toInstant());
    }

    private List<Instant> periodBounds() {
        if (fromBefore.getValue() == null || toBefore.getValue() == null || fromAfter.getValue() == null
                || toAfter.getValue() == null) {
            return List.of();
        }
        Period before = period(fromBefore, toBefore);
        Period after = period(fromAfter, toAfter);
        return List.of(before.from(), before.to(), after.from(), after.to());
    }

    private void compare() {
        if (fromBefore.getValue() == null || toBefore.getValue() == null || fromAfter.getValue() == null
                || toAfter.getValue() == null) {
            return;
        }
        Period before = period(fromBefore, toBefore);
        Period after = period(fromAfter, toAfter);
        status.setText(I18n.t("admin.grants.loading"));
        CompletableFuture<Result> work = server.isSelected() ? fromServer(before, after) : fromFile(before, after);
        Fx.on(work, r -> {
            shown = r;
            QueryComparison c = r.comparison();
            List<List<QueryComparison.Change>> all = List.of(c.worse(), c.added(), c.planChanged(), c.moreRuns());
            for (int i = 0; i < all.size(); i++) {
                tables.get(i).getItems().setAll(all.get(i));
            }
            plot(null);
            status.setText(I18n.t(r.whole().samples().isEmpty() ? "queryhistory.noData" : "queryhistory.compared"));
        }, e -> status.setText(I18n.t("queryhistory.failed", Fx.message(e))));
    }

    private CompletableFuture<Result> fromFile(Period before, Period after) {
        return automation.files().submit(() -> {
            Duration gap = Duration.ofSeconds(stats.settings().read().minutes() * 150L);
            Instant start = min(before.from(), after.from());
            Instant end = max(before.to(), after.to());
            QueryStatsStore store = stats.store();
            List<QueryTimeline.Snapshot> all = store.snapshots(profile.id(), start.minus(gap), end.plus(gap));
            return new Result(QueryComparison.of(QueryTimeline.of(all, gap, before.from(), before.to()),
                    QueryTimeline.of(all, gap, after.from(), after.to())),
                    QueryTimeline.of(all, gap, start, end), store.texts(profile.id()), start);
        });
    }

    private CompletableFuture<Result> fromServer(Period before, Period after) {
        QueryHistory h = plugin.admin().queryHistory().orElseThrow();
        Map<String, String> texts = new java.util.concurrent.ConcurrentHashMap<>();
        Duration gap = Duration.ofHours(3);
        Instant start = min(before.from(), after.from());
        return app.sessions().connect(profile).thenCompose(session -> {
            try {
                var metadata = session.metadata();
                Function<Period, CompletableFuture<List<QueryTimeline.Sample>>> read = p -> metadata
                        .query(h.serverHistory(p.from().getEpochSecond(), p.to().getEpochSecond()), 100_000)
                        .thenApply(rows -> rows.rows().stream().filter(r -> r.get(2) != null).map(r -> {
                            String masked = LiteralMasker.mask(r.get(2), plugin.flavor());
                            String hash = QueryStatsStore.hash(QueryStats.text(r.get(6)), masked);
                            texts.put(hash, masked);
                            return new QueryTimeline.Sample(
                                    Instant.ofEpochSecond((long) QueryStats.number(r.get(0))), hash,
                                    QueryStats.text(r.get(7)), (long) QueryStats.number(r.get(3)),
                                    QueryStats.number(r.get(4)));
                        }).toList());
                return read.apply(before).thenCompose(a -> read.apply(after).thenApply(b -> {
                    List<QueryTimeline.Sample> all = new ArrayList<>(a);
                    b.stream().filter(s -> !all.contains(s)).forEach(all::add);
                    return new Result(QueryComparison.of(QueryTimeline.ofServer(a, gap),
                            QueryTimeline.ofServer(b, gap)), QueryTimeline.ofServer(all, gap), texts, start);
                }));
            } catch (DatabaseException e) {
                throw new CompletionException(e);
            }
        });
    }

    private static Instant min(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }

    private static Instant max(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }

    private java.util.Optional<String> selectedText() {
        return shown == null || selected == null ? java.util.Optional.empty()
                : java.util.Optional.ofNullable(shown.texts().get(selected.query()));
    }

    /** Durata media ed esecuzioni della query scelta; le linee si interrompono dove mancano dati. */
    private void plot(QueryComparison.Change change) {
        selected = change;
        mean.getData().clear();
        runs.getData().clear();
        holes.setText("");
        if (shown == null) {
            return;
        }
        QueryTimeline whole = shown.whole();
        List<String> notes = new ArrayList<>();
        whole.restarts().forEach(at -> notes.add(I18n.t("queryhistory.restart", WHEN.format(at))));
        whole.gaps().forEach(g -> notes.add(I18n.t("queryhistory.gap", WHEN.format(g.from()), WHEN.format(g.to()))));
        holes.setText(String.join(" · ", notes));
        if (change == null) {
            return;
        }
        TreeMap<Instant, double[]> points = new TreeMap<>();
        whole.samples().stream().filter(s -> s.query().equals(change.query())).forEach(s -> {
            double[] v = points.computeIfAbsent(s.at(), k -> new double[2]);
            v[0] += s.calls();
            v[1] += s.totalMillis();
        });
        XYChart.Series<Number, Number> m = null;
        XYChart.Series<Number, Number> r = null;
        Instant last = null;
        for (var p : points.entrySet()) {
            Instant from = last;
            Instant at = p.getKey();
            boolean broken = from == null
                    || whole.gaps().stream().anyMatch(g -> !g.to().isAfter(at) && !g.from().isBefore(from))
                    || whole.restarts().stream().anyMatch(x -> x.isAfter(from) && !x.isAfter(at));
            if (broken) {
                m = series(mean, I18n.t("queryhistory.chartMean"));
                r = series(runs, I18n.t("queryhistory.chartRuns"));
            }
            double hours = Duration.between(shown.origin(), at).toMinutes() / 60.0;
            m.getData().add(new XYChart.Data<>(hours, p.getValue()[1] / p.getValue()[0]));
            r.getData().add(new XYChart.Data<>(hours, p.getValue()[0]));
            last = at;
        }
        for (Instant at : whole.restarts()) {
            double hours = Duration.between(shown.origin(), at).toMinutes() / 60.0;
            series(mean, I18n.t("queryhistory.restartMark")).getData().add(new XYChart.Data<>(hours, 0));
            series(runs, I18n.t("queryhistory.restartMark")).getData().add(new XYChart.Data<>(hours, 0));
        }
    }

    private static XYChart.Series<Number, Number> series(LineChart<Number, Number> chart, String name) {
        XYChart.Series<Number, Number> s = new XYChart.Series<>();
        s.setName(name);
        chart.getData().add(s);
        return s;
    }

    private LineChart<Number, Number> chart(String key) {
        NumberAxis x = new NumberAxis();
        x.setForceZeroInRange(false);
        x.setTickLabelFormatter(new StringConverter<>() {
            @Override
            public String toString(Number hours) {
                return shown == null ? "" : WHEN.format(shown.origin().plusSeconds(
                        (long) (hours.doubleValue() * 3600)));
            }

            @Override
            public Number fromString(String text) {
                return 0;
            }
        });
        LineChart<Number, Number> chart = A11y.name(new LineChart<>(x, new NumberAxis()), I18n.t(key));
        chart.setTitle(I18n.t(key));
        chart.setLegendVisible(false);
        chart.setAnimated(false);
        chart.setPrefHeight(220);
        return chart;
    }

    private TableView<QueryComparison.Change> table(String key) {
        TableView<QueryComparison.Change> t = A11y.name(new TableView<>(), I18n.t(key));
        column(t, "admin.slow.query", 420, c -> shown == null ? ""
                : SlowQueriesPane.preview(shown.texts().getOrDefault(c.query(), "")));
        column(t, "queryhistory.callsBefore", 110, c -> String.valueOf(c.callsBefore()));
        column(t, "queryhistory.meanBefore", 130, c -> QueryAdvisorPane.number(c.meanBefore()));
        column(t, "queryhistory.callsAfter", 110, c -> String.valueOf(c.callsAfter()));
        column(t, "queryhistory.meanAfter", 130, c -> QueryAdvisorPane.number(c.meanAfter()));
        column(t, "queryhistory.difference", 110, c -> QueryAdvisorPane.number(c.difference()));
        t.getSelectionModel().selectedItemProperty().addListener((o, a, c) -> {
            if (c != null) {
                plot(c);
            }
        });
        return t;
    }

    private static void column(TableView<QueryComparison.Change> table, String key, double width,
            Function<QueryComparison.Change, String> value) {
        TableColumn<QueryComparison.Change, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        c.setSortable(false);
        c.setPrefWidth(width);
        table.getColumns().add(c);
    }

    private static Spinner<Integer> spinner(int min, int max, int value, String key) {
        Spinner<Integer> s = A11y.name(new Spinner<>(min, max, value), I18n.t(key));
        s.setPrefWidth(85);
        return s;
    }

    private static DatePicker picker(String key) {
        DatePicker p = A11y.name(new DatePicker(), I18n.t(key));
        p.setPrefWidth(130);
        return p;
    }

    private static Label wrapped(String text) {
        Label l = new Label(text);
        l.setWrapText(true);
        l.getStyleClass().add("muted");
        return l;
    }
}
