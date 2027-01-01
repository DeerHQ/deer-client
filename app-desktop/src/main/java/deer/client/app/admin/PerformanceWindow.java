package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.history.Comparison;
import deer.client.db.history.Interval;
import deer.client.db.history.PerformanceHistory;
import deer.client.db.history.PerformanceHistory.Dimension;
import deer.client.db.history.PerformanceHistory.Source;
import deer.client.db.history.Snapshot;
import deer.client.engine.TextRows;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * La storia delle prestazioni: la linea del tempo delle fotografie, da cui si sceglie un intervallo, e
 * per l'intervallo il rapporto, il confronto, l'attività delle sessioni e le diagnosi.
 */
public final class PerformanceWindow {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final HistorySession session;
    private final HistoryChoices choices;
    private final Consumer<String> openInEditor;
    private final Stage stage;

    private final Label sourceLabel = new Label();
    private final Label status = new Label();
    private final HBox timeline = new HBox(1);
    private final ComboBox<Snapshot> from = A11y.name(new ComboBox<>(), I18n.t("perf.from"));
    private final ComboBox<Snapshot> to = A11y.name(new ComboBox<>(), I18n.t("perf.to"));
    private final TabPane tabs = new TabPane();
    private final TextArea report = area("perf.report");
    private final TextArea plan = area("perf.plan");
    private final TableView<List<String>> comparison = table("perf.compare", "perf.col.category", "perf.col.name",
            "perf.col.first", "perf.col.second", "perf.col.delta");
    private final TableView<List<String>> activity = table("perf.activity", "perf.col.value", "perf.col.detail",
            "perf.col.samples", "perf.col.share");
    private final TableView<List<String>> findings = table("perf.findings", "perf.col.impact", "perf.col.type",
            "perf.col.cause", "perf.col.proposal");
    private final ComboBox<Dimension> dimension = A11y.name(new ComboBox<>(), I18n.t("perf.dimension"));
    private final Map<Dimension, String> filters = new LinkedHashMap<>();
    private final Label filterLabel = new Label();
    private final Label reference = new Label();
    private final Button snapshot = new Button(I18n.t("perf.snapshot"));
    private final Button analyze = new Button(I18n.t("perf.analyze"));
    private final Button baseline = new Button(I18n.t("perf.baseline"));
    private final Tab activityTab;
    private final Tab findingsTab;
    private Interval first;
    private List<Snapshot> snapshots = List.of();
    private Dimension shownDimension = Dimension.WAIT;
    private CompletableFuture<?> last = CompletableFuture.completedFuture(null);

    private PerformanceWindow(AppContext app, ConnectionProfile profile, PerformanceHistory history,
            BiFunction<String, Integer, CompletableFuture<TextRows>> runner, Consumer<String> openInEditor) {
        this.app = app;
        this.profile = profile;
        this.session = new HistorySession(history, runner);
        this.choices = new HistoryChoices(app.platform().directories().config());
        this.openInEditor = openInEditor;

        Button source = button("perf.source.change", this::ask);
        Button refresh = button("tools.refresh", this::loadSnapshots);
        snapshot.setOnAction(e -> run("perf.snapshot", session.history().createSnapshot(session.source()),
                this::loadSnapshots));
        analyze.setOnAction(e -> interval().ifPresent(i -> run("perf.analyze",
                session.history().analyze(session.source(), i), () -> loadFindings())));
        baseline.setOnAction(e -> interval().ifPresent(this::protect));
        sourceLabel.getStyleClass().add("object-form-title");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox top = new HBox(8, sourceLabel, spacer, source, refresh, snapshot, baseline);
        top.setAlignment(Pos.CENTER_LEFT);

        timeline.setAlignment(Pos.BOTTOM_LEFT);
        timeline.setMinHeight(90);
        timeline.setPrefHeight(90);
        timeline.setOnMousePressed(e -> drag(e.getX(), true));
        timeline.setOnMouseDragged(e -> drag(e.getX(), false));
        A11y.name(timeline, I18n.t("perf.timeline"));
        from.setConverter(converter());
        to.setConverter(converter());
        from.valueProperty().addListener((o, a, b) -> paint());
        to.valueProperty().addListener((o, a, b) -> paint());
        HBox range = new HBox(8, new Label(I18n.t("perf.from")), from, new Label(I18n.t("perf.to")), to);
        range.setAlignment(Pos.CENTER_LEFT);

        dimension.getItems().setAll(Dimension.values());
        dimension.setValue(Dimension.WAIT);
        dimension.setConverter(new StringConverter<>() {
            @Override
            public String toString(Dimension d) {
                if (d == null) {
                    return "";
                }
                String key = "perf.dimension." + d.name().toLowerCase(Locale.ROOT);
                return I18n.t(key);
            }

            @Override
            public Dimension fromString(String s) {
                return null;
            }
        });
        Label samples = new Label(I18n.t("perf.samples"));
        samples.setWrapText(true);
        samples.getStyleClass().add("muted");
        VBox activityBox = box(new HBox(8, dimension, button("perf.load", this::loadActivity),
                button("perf.filter", this::filter), button("perf.filter.clear", this::clearFilters),
                button("perf.planOfQuery", this::loadPlan)), filterLabel, samples, activity, plan);

        Tab reportTab = tab("perf.report", box(new HBox(8, button("perf.load", this::loadReport),
                button("perf.save", this::save)), report));
        Tab compareTab = tab("perf.compare", box(new HBox(8, button("perf.compare.first", this::keepFirst),
                button("perf.compare.run", this::compare)), reference, comparison));
        activityTab = tab("perf.activity", activityBox);
        findingsTab = tab("perf.findings", box(new HBox(8, button("perf.load", this::loadFindings), analyze),
                findings));
        tabs.getTabs().setAll(reportTab, compareTab);
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);

        status.setWrapText(true);
        status.getStyleClass().add("muted");
        VBox root = new VBox(8, top, timeline, range, tabs, status);
        root.setPadding(new Insets(12));
        VBox.setVgrow(tabs, Priority.ALWAYS);
        stage = AdminWindows.open(I18n.t("perf.title") + " — " + profile.name(), root, 900, 700);
        enable();
    }

    /** Apre la finestra: usa la fonte già scelta per la connessione, o la chiede. */
    public static PerformanceWindow show(AppContext app, ConnectionProfile profile, PerformanceHistory history,
            Consumer<String> openInEditor) {
        PerformanceWindow w = new PerformanceWindow(app, profile, history,
                (sql, max) -> app.sessions().connect(profile).thenCompose(s -> {
                    try {
                        return s.metadata().query(sql, max);
                    } catch (deer.client.db.DatabaseException e) {
                        return CompletableFuture.failedFuture(e);
                    }
                }), openInEditor);
        Fx.on(app.inBackground(() -> java.util.Optional.ofNullable(w.choices.get(profile.id()))), saved -> {
            w.session.choose(saved.orElse(null), app.policy().forbidLicensedDiagnostics());
            if (w.session.source() == null) {
                w.ask();
            } else {
                w.enable();
                w.loadSnapshots();
            }
        }, e -> w.failed(e));
        return w;
    }

    /** Con letture finte e la fonte già data, per le prove. */
    public static PerformanceWindow preview(AppContext app, ConnectionProfile profile, PerformanceHistory history,
            BiFunction<String, Integer, CompletableFuture<TextRows>> runner, Source source) {
        PerformanceWindow w = new PerformanceWindow(app, profile, history, runner, sql -> {});
        w.session.choose(source, false);
        w.enable();
        w.loadSnapshots();
        return w;
    }

    public Stage stage() {
        return stage;
    }

    /** L'ultima lettura avviata, per le prove. */
    public CompletableFuture<?> lastLoad() {
        return last;
    }

    public int snapshotCount() {
        return snapshots.size();
    }

    private void ask() {
        boolean forbidden = app.policy().forbidLicensedDiagnostics();
        ButtonType yes = new ButtonType(I18n.t("perf.license.yes"), ButtonBar.ButtonData.OTHER);
        ButtonType no = new ButtonType(I18n.t("perf.license.no"), ButtonBar.ButtonData.OTHER);
        ButtonType revoke = new ButtonType(I18n.t("perf.license.revoke"), ButtonBar.ButtonData.OTHER);
        String question = forbidden ? I18n.t("perf.license.forbidden")
                : ExplanationTexts.text(session.history().licenseQuestion());
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, question, no, ButtonType.CANCEL);
        if (!forbidden) {
            alert.getButtonTypes().add(0, yes);
        }
        if (session.source() != null) {
            alert.getButtonTypes().add(revoke);
        }
        alert.setTitle(I18n.t("perf.license.title"));
        alert.setHeaderText(profile.name());
        alert.initOwner(stage);
        ButtonType answer = alert.showAndWait().orElse(ButtonType.CANCEL);
        if (answer == ButtonType.CANCEL) {
            return;
        }
        Source chosen = answer == yes ? Source.LICENSED : answer == no ? Source.FREE : null;
        session.choose(chosen, forbidden);
        Fx.on(app.inBackground(() -> {
            choices.set(profile.id(), chosen);
            return chosen;
        }), x -> {}, this::failed);
        clear();
        enable();
        if (chosen != null) {
            loadSnapshots();
        }
    }

    private void clear() {
        snapshots = List.of();
        from.getItems().clear();
        to.getItems().clear();
        timeline.getChildren().clear();
        report.clear();
        plan.clear();
        comparison.getItems().clear();
        activity.getItems().clear();
        findings.getItems().clear();
        filters.clear();
        first = null;
        reference.setText("");
        filterLabel.setText("");
        status.setText("");
    }

    private void enable() {
        Source source = session.source();
        boolean licensed = source == Source.LICENSED;
        sourceLabel.setText(source == null ? I18n.t("perf.source.none")
                : I18n.t("perf.source", ExplanationTexts.text(session.history().name(source))));
        tabs.setDisable(source == null);
        if (licensed && !tabs.getTabs().contains(activityTab)) {
            tabs.getTabs().addAll(activityTab, findingsTab);
        } else if (!licensed) {
            tabs.getTabs().removeAll(activityTab, findingsTab);
        }
        boolean writable = !profile.readOnly();
        show(snapshot, writable && source != null);
        show(analyze, writable && licensed);
        show(baseline, writable && licensed);
    }

    private static void show(Button b, boolean visible) {
        b.setVisible(visible);
        b.setManaged(visible);
    }

    private void loadSnapshots() {
        if (session.source() == null) {
            return;
        }
        Source source = session.source();
        read(session.read(session.history()::snapshotsSql), rows -> {
            snapshots = Snapshot.parse(rows.rows());
            from.getItems().setAll(snapshots);
            to.getItems().setAll(snapshots);
            if (snapshots.size() < 2) {
                status.setText(ExplanationTexts.text(session.history().missing(source)));
            } else {
                status.setText(I18n.t("perf.count", snapshots.size()));
                to.setValue(snapshots.getLast());
                from.setValue(snapshots.get(snapshots.size() - 2));
            }
            bars();
        });
    }

    private void bars() {
        timeline.getChildren().clear();
        double[] load = new double[snapshots.size()];
        double max = 0;
        for (int i = 1; i < load.length; i++) {
            load[i] = snapshots.get(i).activeSessionsSince(snapshots.get(i - 1));
            max = Math.max(max, load[i]);
        }
        for (int i = 0; i < load.length; i++) {
            Snapshot s = snapshots.get(i);
            boolean restart = i > 0 && s.restartedSince(snapshots.get(i - 1));
            Region bar = new Region();
            bar.setMinHeight(3);
            bar.setPrefHeight(3 + (max == 0 ? 0 : load[i] / max * 80));
            bar.setMaxHeight(Region.USE_PREF_SIZE);
            bar.setMinWidth(0);
            bar.setPrefWidth(8);
            HBox.setHgrow(bar, Priority.ALWAYS);
            Tooltip.install(bar, new Tooltip(restart ? I18n.t("perf.bar.restart", s.timeText())
                    : I18n.t("perf.bar", s.timeText(), String.format(Locale.ROOT, "%.2f", load[i]))));
            bar.setUserData(restart);
            timeline.getChildren().add(bar);
        }
        paint();
    }

    private void paint() {
        Snapshot a = from.getValue();
        Snapshot b = to.getValue();
        for (int i = 0; i < timeline.getChildren().size() && i < snapshots.size(); i++) {
            var bar = timeline.getChildren().get(i);
            long id = snapshots.get(i).id();
            boolean selected = a != null && b != null && id > a.id() && id <= b.id();
            String colour = Boolean.TRUE.equals(bar.getUserData()) ? "-dc-red"
                    : selected ? "-dc-accent" : "-dc-border-strong";
            bar.setStyle("-fx-background-color: " + colour + ";");
        }
    }

    /** Il trascinamento: la pressione fissa l'inizio, lo spostamento la fine. */
    private double anchor;

    private void drag(double x, boolean press) {
        if (snapshots.size() < 2 || timeline.getWidth() <= 0) {
            return;
        }
        if (press) {
            anchor = x;
        }
        int a = index(Math.min(anchor, x));
        int b = index(Math.max(anchor, x));
        // La barra di una fotografia è il tempo che la precede: si parte dalla fotografia prima.
        from.setValue(snapshots.get(Math.max(0, Math.min(a - 1, snapshots.size() - 2))));
        to.setValue(snapshots.get(Math.max(1, b)));
    }

    private int index(double x) {
        return (int) Math.max(0, Math.min(snapshots.size() - 1, x / timeline.getWidth() * snapshots.size()));
    }

    /** L'intervallo scelto; se non ne è uno, la riga di stato dice perché. */
    private java.util.Optional<Interval> interval() {
        Snapshot a = from.getValue();
        Snapshot b = to.getValue();
        if (a == null || b == null || a.id() >= b.id()) {
            status.setText(I18n.t("perf.interval.choose"));
            return java.util.Optional.empty();
        }
        java.util.Optional<Interval> out = Interval.of(a, b);
        if (out.isEmpty()) {
            status.setText(I18n.t("perf.interval.restart", b.startup().toString().replace('T', ' ')));
        }
        return out;
    }

    private void loadReport() {
        interval().ifPresent(i -> {
            Source source = session.source();
            if (session.history().reportSql(source, i).isEmpty()) {
                read(session.read(s -> session.history().metricsSql(s, i)),
                        rows -> report.setText(composed(source, i, rows.rows())));
            } else {
                read(session.read(s -> session.history().reportSql(s, i)), rows -> report.setText(lines(rows)));
            }
        });
    }

    /** Il rapporto dai totali, per la fonte che non ne scrive uno. */
    private String composed(Source source, Interval i, List<List<String>> rows) {
        StringBuilder out = new StringBuilder(I18n.t("perf.source",
                ExplanationTexts.text(session.history().name(source)))).append('\n')
                .append(i.begin().timeText()).append(" — ").append(i.end().timeText()).append(" (")
                .append(i.seconds()).append(" s)\n");
        String category = "";
        for (List<String> r : rows) {
            if (!category.equals(r.get(0))) {
                category = r.get(0);
                out.append('\n').append(category(category)).append('\n');
            }
            out.append(String.format(Locale.ROOT, "  %-64s %16.2f%n", r.get(1), Double.parseDouble(r.get(2))));
        }
        return out.toString();
    }

    private static String category(String code) {
        String key = "perf.category." + code.toLowerCase(Locale.ROOT);
        return I18n.t(key);
    }

    private void keepFirst() {
        interval().ifPresent(i -> {
            first = i;
            reference.setText(I18n.t("perf.compare.kept", i.begin().timeText(), i.end().timeText()));
        });
    }

    private void compare() {
        if (first == null) {
            status.setText(I18n.t("perf.compare.none"));
            return;
        }
        Interval a = first;
        interval().ifPresent(b -> read(session.read(s -> session.history().metricsSql(s, a)),
                x -> read(session.read(s -> session.history().metricsSql(s, b)), y -> comparison.getItems().setAll(
                        Comparison.of(x.rows(), a.seconds(), y.rows(), b.seconds()).stream()
                                .map(d -> List.of(category(d.category()), d.name(), number(d.first()),
                                        number(d.second()), number(d.delta())))
                                .toList()))));
    }

    private static String number(double v) {
        return String.format(Locale.ROOT, "%.4f", v);
    }

    private void loadActivity() {
        interval().ifPresent(i -> {
            Dimension d = dimension.getValue();
            read(session.read(s -> session.history().activitySql(s, i, d, filters)), rows -> {
                shownDimension = d;
                double total = rows.rows().stream().mapToDouble(r -> Double.parseDouble(r.get(2))).sum();
                activity.getItems().setAll(rows.rows().stream().map(r -> List.of(text(r.get(0)), text(r.get(1)),
                        r.get(2), String.format(Locale.ROOT, "%.1f%%", Double.parseDouble(r.get(2)) * 100 / total)))
                        .toList());
            });
        });
    }

    /** Tiene solo l'attività della riga scelta, e passa alla dimensione successiva. */
    private void filter() {
        List<String> row = activity.getSelectionModel().getSelectedItem();
        if (row == null || row.getFirst().isEmpty()) {
            return;
        }
        filters.put(shownDimension, row.getFirst());
        Dimension[] all = Dimension.values();
        for (Dimension d : all) {
            if (!filters.containsKey(d)) {
                dimension.setValue(d);
                break;
            }
        }
        showFilters();
        loadActivity();
    }

    private void clearFilters() {
        filters.clear();
        showFilters();
        loadActivity();
    }

    private void showFilters() {
        filterLabel.setText(String.join(" · ", filters.entrySet().stream()
                .map(e -> dimension.getConverter().toString(e.getKey()) + " = " + e.getValue()).toList()));
    }

    private void loadPlan() {
        List<String> row = activity.getSelectionModel().getSelectedItem();
        String key = shownDimension == Dimension.QUERY && row != null ? row.getFirst()
                : filters.get(Dimension.QUERY);
        if (key == null || key.startsWith("-/") || key.endsWith("/0")) {
            status.setText(I18n.t("perf.plan.choose"));
            return;
        }
        interval().ifPresent(i -> read(session.read(s -> session.history().planSql(s, i, key)),
                rows -> plan.setText(lines(rows))));
    }

    private void loadFindings() {
        interval().ifPresent(i -> read(session.read(s -> session.history().findingsSql(s, i)), rows -> {
            findings.getItems().setAll(rows.rows().stream()
                    .map(r -> r.stream().map(PerformanceWindow::text).toList()).toList());
            if (rows.rows().isEmpty()) {
                status.setText(I18n.t("perf.findings.none"));
            }
        }));
    }

    private void protect(Interval i) {
        TextInputDialog ask = new TextInputDialog();
        ask.setTitle(I18n.t("perf.baseline"));
        ask.setHeaderText(null);
        ask.setContentText(I18n.t("perf.baseline.name"));
        ask.initOwner(stage);
        ask.showAndWait().map(String::strip).filter(n -> !n.isEmpty()).ifPresent(name -> run("perf.baseline",
                session.history().createBaseline(session.source(), i, name), () -> {}));
    }

    /** Il comando si vede nella finestra di esecuzione e parte solo dopo la conferma. */
    private void run(String titleKey, String sql, Runnable done) {
        AdminRunDialog.show(app, profile, AdminRunDialog.Request.of(I18n.t(titleKey), profile.name(), List.of(sql)),
                openInEditor, done);
    }

    private void save() {
        if (report.getText().isEmpty()) {
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName("report.txt");
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, stage);
        if (file != null) {
            String content = report.getText();
            Fx.on(app.inBackground(() -> {
                try {
                    return Files.writeString(file.toPath(), content);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }), p -> status.setText(I18n.t("perf.saved", file.getName())), this::failed);
        }
    }

    private void read(CompletableFuture<TextRows> work, Consumer<TextRows> ok) {
        status.setText(I18n.t("admin.grants.loading"));
        last = work;
        Fx.on(work, rows -> {
            status.setText("");
            ok.accept(rows);
        }, this::failed);
    }

    private void failed(Throwable e) {
        String missing = session.source() == null ? ""
                : "\n" + ExplanationTexts.text(session.history().missing(session.source()));
        status.setText(I18n.t("perf.failed", Fx.message(e)) + missing);
    }

    private static String lines(TextRows rows) {
        return String.join("\n", rows.rows().stream().map(r -> text(r.getFirst())).toList());
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    private static Button button(String key, Runnable action) {
        Button b = new Button(I18n.t(key));
        b.setOnAction(e -> action.run());
        return b;
    }

    private static TextArea area(String nameKey) {
        TextArea a = new TextArea();
        a.setEditable(false);
        a.getStyleClass().add("mono");
        A11y.name(a, I18n.t(nameKey));
        return a;
    }

    private static TableView<List<String>> table(String nameKey, String... columnKeys) {
        TableView<List<String>> t = A11y.name(new TableView<>(), I18n.t(nameKey));
        t.setPlaceholder(new Label(I18n.t("perf.empty")));
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        for (int i = 0; i < columnKeys.length; i++) {
            int index = i;
            TableColumn<List<String>, String> c = new TableColumn<>(I18n.t(columnKeys[i]));
            c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(cd.getValue().get(index)));
            t.getColumns().add(c);
        }
        return t;
    }

    private static VBox box(javafx.scene.Node... children) {
        VBox box = new VBox(6, children);
        box.setPadding(new Insets(8, 0, 0, 0));
        VBox.setVgrow(children[children.length - 1], Priority.ALWAYS);
        for (var c : children) {
            if (c instanceof TableView<?>) {
                VBox.setVgrow(c, Priority.ALWAYS);
            }
        }
        return box;
    }

    private static Tab tab(String key, javafx.scene.Node content) {
        return new Tab(I18n.t(key), content);
    }

    private static StringConverter<Snapshot> converter() {
        return new StringConverter<>() {
            @Override
            public String toString(Snapshot s) {
                return s == null ? "" : s.timeText() + " (" + s.id() + ")";
            }

            @Override
            public Snapshot fromString(String text) {
                return null;
            }
        };
    }
}
