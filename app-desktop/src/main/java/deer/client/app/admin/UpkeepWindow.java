package deer.client.app.admin;

import deer.client.analysis.composite.CompositeStore;
import deer.client.analysis.composite.CompositeTask;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.automation.Automation;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.admin.MaintenancePlan;
import deer.client.db.admin.Upkeep;
import deer.client.db.admin.UpkeepAdvice;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.cell.CheckBoxListCell;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * La manutenzione che parte da una misura: indici, statistiche, compressione,
 * controlli di integrità e piano. All'apertura non si legge niente; ogni
 * istruzione che modifica passa da {@link AdminRunDialog}.
 */
public final class UpkeepWindow {
    /** Una lettura sul server, con l'istruzione da poter interrompere. */
    @FunctionalInterface
    private interface Read<T> {
        T on(Connection connection, Consumer<Statement> running) throws SQLException;
    }

    /** Un passo del piano nell'elenco, con la sua spunta. */
    private record Choice(MaintenancePlan.Step step, javafx.beans.property.BooleanProperty on) {}

    private record Row(Upkeep.IndexHealth index, UpkeepAdvice.Advice advice) {}

    private final AppContext app;
    private final ConnectionProfile profile;
    private final Upkeep upkeep;
    private final Consumer<String> editor;
    private final Stage stage = new Stage();
    private final TextField schema = new TextField();
    private final TextField table = new TextField();
    private final Label status = new Label();
    private final Button stop = new Button(I18n.t("admin.run.stop"));
    private final AtomicReference<Statement> running = new AtomicReference<>();
    private final List<Node> actions = new ArrayList<>();

    private final TextField minPages = number(UpkeepAdvice.Thresholds.DEFAULT.minPages());
    private final TextField minReads = number(UpkeepAdvice.Thresholds.DEFAULT.minReads());
    private final TextField reorganizeAt = number((long) UpkeepAdvice.Thresholds.DEFAULT.reorganizeAt());
    private final TextField rebuildAt = number((long) UpkeepAdvice.Thresholds.DEFAULT.rebuildAt());
    private final TextField stalePercent = number(20);
    private final TextField staleDays = number(30);
    private final ListView<Choice> steps = new ListView<>();
    private final TextField minutes = number(60);
    private final TextField excluded = new TextField();
    private final TextField historyDays = number(30);

    private UpkeepWindow(AppContext app, ConnectionProfile profile, Upkeep upkeep, Consumer<String> editor) {
        this.app = app;
        this.profile = profile;
        this.upkeep = upkeep;
        this.editor = editor;
    }

    /** Apre la finestra sullo schema e sulla tabella dati, o sul database se sono vuoti. */
    public static UpkeepWindow show(AppContext app, ConnectionProfile profile, String schema, String table,
            Consumer<String> editor) {
        Upkeep upkeep = RoleEditor.plugin(app, profile).orElseThrow().admin().upkeep().orElseThrow();
        UpkeepWindow w = new UpkeepWindow(app, profile, upkeep, editor);
        w.build(schema == null ? "" : schema, table == null ? "" : table);
        return w;
    }

    public Stage stage() {
        return stage;
    }

    private void build(String s, String t) {
        schema.setText(s);
        table.setText(t);
        TabPane tabs = new TabPane(tab("upkeep.tab.indexes", indexes()), tab("upkeep.tab.statistics", statistics()),
                tab("upkeep.tab.compression", compression()), tab("upkeep.tab.checks", checks()),
                tab("upkeep.tab.plan", plan()));
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        VBox.setVgrow(tabs, Priority.ALWAYS);
        stop.setDisable(true);
        stop.setOnAction(e -> cancel());
        status.setWrapText(true);
        VBox root = new VBox(8, new FlowPane(8, 6, field("upkeep.schema", schema), field("upkeep.table", table)), tabs,
                new HBox(8, stop, status));
        root.setPadding(new Insets(10));
        Scene scene = new Scene(root, 960, 640);
        scene.getStylesheets().addAll(Fx.mainWindow() == null ? List.of()
                : Fx.mainWindow().getScene().getStylesheets());
        stage.setScene(scene);
        stage.setTitle(I18n.t("upkeep.title", profile.name()));
        stage.setOnHidden(e -> cancel());
        stage.show();
    }

    // ------------------------------------------------------------------ indici

    private Node indexes() {
        TableView<Row> rows = new TableView<>();
        column(rows, "upkeep.col.table", r -> r.index().schema() + "." + r.index().table());
        column(rows, "upkeep.col.index", r -> r.index().heap() ? I18n.t("upkeep.heap") : r.index().index());
        column(rows, "upkeep.col.pages", r -> String.valueOf(r.index().pages()));
        column(rows, "upkeep.col.fragmentation", r -> percent(r.index().fragmentation()));
        column(rows, "upkeep.col.density", r -> r.index().density() < 0 ? "" : percent(r.index().density()));
        column(rows, "upkeep.col.reads", r -> String.valueOf(r.index().reads()));
        column(rows, "upkeep.col.action", r -> {
            String key = "upkeep.action." + r.advice().action().name();
            return r.index().resumable() == Upkeep.Resumable.PAUSED ? I18n.t("upkeep.paused") : I18n.t(key);
        });
        column(rows, "upkeep.col.reason", r -> {
            String key = "upkeep.reason." + r.advice().reason().name();
            return I18n.t(key);
        });
        rows.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);

        ComboBox<Upkeep.Depth> depth = combo(Upkeep.Depth.values(), "upkeep.depth.");
        depth.getSelectionModel().selectFirst();
        CheckBox online = new CheckBox("ONLINE");
        CheckBox resumable = new CheckBox("RESUMABLE");
        TextField fill = new TextField();
        fill.setPrefColumnCount(4);
        online.setDisable(true);
        resumable.setDisable(true);
        resumable.selectedProperty().addListener((o, a, b) -> {
            if (b) {
                online.setSelected(true);
            }
        });
        Button measure = button("upkeep.measure", () -> {
            if (depth.getValue() != Upkeep.Depth.LIGHT
                    && !Fx.confirm(I18n.t("upkeep.cost.title"), I18n.t("upkeep.cost.text"))) {
                return;
            }
            UpkeepAdvice.Thresholds t = thresholds();
            String s = schema.getText().strip();
            String tb = table.getText().strip();
            Upkeep.Depth d = depth.getValue();
            read((c, run) -> new Object[] {upkeep.features(c), upkeep.indexes(c, s, tb, d, run)}, result -> {
                Upkeep.Features features = (Upkeep.Features) result[0];
                online.setDisable(!features.online());
                resumable.setDisable(!features.resumable());
                @SuppressWarnings("unchecked")
                List<Upkeep.IndexHealth> found = (List<Upkeep.IndexHealth>) result[1];
                rows.getItems().setAll(found.stream().map(i -> new Row(i, UpkeepAdvice.advise(i, t))).toList());
                status.setText(I18n.t("upkeep.found", found.size()));
            });
        });
        Function<Upkeep.IndexHealth, String> rebuild = i -> upkeep.rebuildSql(i, new Upkeep.Rebuild(
                online.isSelected(), resumable.isSelected(), (int) parse(fill, 0)));
        Button apply = change("upkeep.applyAdvice", () -> {
            List<Row> chosen = rows.getSelectionModel().getSelectedItems().isEmpty() ? rows.getItems()
                    : rows.getSelectionModel().getSelectedItems();
            run("upkeep.applyAdvice", chosen.stream()
                    .filter(r -> r.advice().action() != UpkeepAdvice.Action.LEAVE)
                    .map(r -> r.advice().action() == UpkeepAdvice.Action.REBUILD ? rebuild.apply(r.index())
                            : upkeep.reorganizeSql(r.index()))
                    .toList());
        });
        Button disable = change("upkeep.disable", () -> {
            List<Upkeep.IndexHealth> chosen = selected(rows);
            if (chosen.stream().anyMatch(Upkeep.IndexHealth::holdsData)
                    && !Fx.confirm(I18n.t("upkeep.disable"), I18n.t("upkeep.disableData"))) {
                return;
            }
            run("upkeep.disable", chosen.stream().filter(i -> !i.heap()).map(upkeep::disableSql).toList());
        });
        FlowPane buttons = new FlowPane(8, 6, apply,
                change("upkeep.rebuild", () -> run("upkeep.rebuild", selected(rows).stream().map(rebuild).toList())),
                change("upkeep.reorganize", () -> run("upkeep.reorganize",
                        selected(rows).stream().filter(i -> !i.heap()).map(upkeep::reorganizeSql).toList())),
                disable,
                change("upkeep.pause", () -> run("upkeep.pause",
                        selected(rows).stream().map(upkeep::pauseSql).toList())),
                change("upkeep.resume", () -> run("upkeep.resume",
                        selected(rows).stream().map(upkeep::resumeSql).toList())),
                change("upkeep.abort", () -> run("upkeep.abort",
                        selected(rows).stream().map(upkeep::abortSql).toList())));
        FlowPane top = new FlowPane(8, 6, field("upkeep.depth", depth), measure, field("upkeep.minPages", minPages),
                field("upkeep.minReads", minReads), field("upkeep.reorganizeAt", reorganizeAt),
                field("upkeep.rebuildAt", rebuildAt));
        return page(top, rows, new FlowPane(8, 6, online, resumable, field("upkeep.fillFactor", fill)), buttons);
    }

    // ------------------------------------------------------------------ statistiche

    private Node statistics() {
        TableView<Upkeep.Statistic> rows = new TableView<>();
        column(rows, "upkeep.col.table", s -> s.schema() + "." + s.table());
        column(rows, "upkeep.col.statistic", Upkeep.Statistic::name);
        column(rows, "upkeep.col.columns", Upkeep.Statistic::columns);
        column(rows, "upkeep.col.updated", Upkeep.Statistic::updated);
        column(rows, "upkeep.col.age", s -> s.ageDays() < 0 ? "" : String.valueOf(s.ageDays()));
        column(rows, "upkeep.col.rows", s -> String.valueOf(s.rows()));
        column(rows, "upkeep.col.sampled", s -> String.valueOf(s.sampled()));
        column(rows, "upkeep.col.modifications", s -> String.valueOf(s.modifications()));
        column(rows, "upkeep.col.stale", s -> UpkeepAdvice.stale(s, (int) parse(stalePercent, 20),
                (int) parse(staleDays, 30)) ? I18n.t("upkeep.stale") : "");
        rows.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        CheckBox onlyStale = new CheckBox(I18n.t("upkeep.onlyStale"));
        CheckBox fullScan = new CheckBox("FULLSCAN");
        TextArea histogram = output("upkeep.histogram");
        Button load = button("upkeep.read", () -> {
            String s = schema.getText().strip();
            String tb = table.getText().strip();
            int percent = (int) parse(stalePercent, 20);
            int days = (int) parse(staleDays, 30);
            boolean only = onlyStale.isSelected();
            read((c, run) -> upkeep.statistics(c, s, tb, run), found -> {
                rows.getItems().setAll(found.stream()
                        .filter(x -> !only || UpkeepAdvice.stale(x, percent, days)).toList());
                status.setText(I18n.t("upkeep.found", rows.getItems().size()));
            });
        });
        Button show = button("upkeep.histogram", () -> {
            Upkeep.Statistic x = rows.getSelectionModel().getSelectedItem();
            if (x != null) {
                read((c, run) -> upkeep.histogram(c, x, run), lines -> histogram.setText(
                        String.join("\n", lines.stream().map(l -> String.join("\t", l)).toList())));
            }
        });
        TextField name = new TextField();
        TextField columns = new TextField();
        Button create = change("upkeep.createStatistic", () -> {
            List<String> list = split(columns.getText());
            if (!schema.getText().isBlank() && !table.getText().isBlank() && !name.getText().isBlank()
                    && !list.isEmpty()) {
                run("upkeep.createStatistic", List.of(upkeep.createStatisticsSql(schema.getText().strip(),
                        table.getText().strip(), name.getText().strip(), list)));
            } else {
                status.setText(I18n.t("upkeep.needStatistic"));
            }
        });
        FlowPane buttons = new FlowPane(8, 6,
                change("upkeep.updateStatistic", () -> run("upkeep.updateStatistic",
                        rows.getSelectionModel().getSelectedItems().stream()
                                .map(x -> upkeep.updateStatisticsSql(x, fullScan.isSelected())).toList())),
                fullScan, show,
                change("upkeep.dropStatistic", () -> run("upkeep.dropStatistic",
                        rows.getSelectionModel().getSelectedItems().stream().filter(x -> !x.ofIndex())
                                .map(upkeep::dropStatisticsSql).toList())));
        return page(new FlowPane(8, 6, load, field("upkeep.stalePercent", stalePercent),
                field("upkeep.staleDays", staleDays), onlyStale), rows, buttons,
                new FlowPane(8, 6, field("upkeep.name", name), field("upkeep.columns", columns), create), histogram);
    }

    // ------------------------------------------------------------------ compressione

    private Node compression() {
        TableView<Upkeep.Estimate> rows = new TableView<>();
        column(rows, "upkeep.col.index", e -> e.index().isEmpty() ? "heap" : e.index());
        column(rows, "upkeep.col.currentSize", e -> String.valueOf(e.currentKb()));
        column(rows, "upkeep.col.estimatedSize", e -> String.valueOf(e.estimatedKb()));
        rows.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        ComboBox<Upkeep.Compression> kind = combo(Upkeep.Compression.values(), "upkeep.compression.");
        kind.getSelectionModel().selectFirst();
        // Lo schema e la tabella della stima: l'applicazione vale per quelli, non per ciò che si scrive dopo.
        String[] of = new String[3];
        Button estimate = button("upkeep.estimate", () -> {
            String s = schema.getText().strip();
            String tb = table.getText().strip();
            if (s.isEmpty() || tb.isEmpty()) {
                status.setText(I18n.t("upkeep.needTable"));
                return;
            }
            Upkeep.Compression k = kind.getValue();
            read((c, run) -> {
                Upkeep.Features f = upkeep.features(c);
                boolean offered = k == Upkeep.Compression.COLUMNSTORE_ARCHIVE ? f.archive() : f.compression();
                return offered ? upkeep.estimate(c, s, tb, k, run) : null;
            }, found -> {
                if (found == null) {
                    status.setText(I18n.t("upkeep.unavailable"));
                    return;
                }
                of[0] = s;
                of[1] = tb;
                of[2] = k.name();
                rows.getItems().setAll(found);
                status.setText(I18n.t("upkeep.found", found.size()));
            });
        });
        kind.valueProperty().addListener((o, a, b) -> rows.getItems().clear());
        Button apply = change("upkeep.compress", () -> run("upkeep.compress",
                rows.getSelectionModel().getSelectedItems().stream()
                        .map(e -> upkeep.compressSql(of[0], of[1], e, Upkeep.Compression.valueOf(of[2]))).toList()));
        Label note = new Label(I18n.t("upkeep.estimateNote"));
        note.setWrapText(true);
        return page(new FlowPane(8, 6, field("upkeep.compression", kind), estimate), rows, note, apply);
    }

    // ------------------------------------------------------------------ controlli

    private Node checks() {
        ComboBox<Upkeep.Check> kind = combo(Upkeep.Check.values(), "upkeep.check.");
        kind.getSelectionModel().selectFirst();
        Label outcome = new Label();
        outcome.setWrapText(true);
        TextArea raw = output("upkeep.serverOutput");
        VBox.setVgrow(raw, Priority.ALWAYS);
        Button start = button("upkeep.runCheck", () -> {
            Upkeep.Check check = kind.getValue();
            String s = schema.getText().strip();
            String tb = check.acceptsTable() ? table.getText().strip() : "";
            if (check.needsTable() && tb.isEmpty() || !tb.isEmpty() && s.isEmpty()) {
                status.setText(I18n.t("upkeep.needTable"));
                return;
            }
            outcome.setText("");
            raw.clear();
            read((c, run) -> upkeep.check(c, check, s, tb, run), result -> {
                raw.setText(result.sql() + "\n\n" + result.output());
                if (result.problems().isEmpty()) {
                    outcome.setText(I18n.t("upkeep.check.ok"));
                } else {
                    String objects = String.join(", ", result.problems().stream().map(Upkeep.Problem::object)
                            .filter(x -> !x.isEmpty()).distinct().toList());
                    String key = check == Upkeep.Check.CONSTRAINTS ? "upkeep.check.violations"
                            : check == Upkeep.Check.IDENTITY ? "upkeep.check.identityLow" : "upkeep.check.errors";
                    outcome.setText(I18n.t(key, result.problems().size(), objects.isEmpty() ? "-" : objects));
                }
                status.setText("");
            });
        });
        VBox box = new VBox(8, new FlowPane(8, 6, field("upkeep.check", kind), start), outcome, raw);
        box.setPadding(new Insets(8));
        return box;
    }

    // ------------------------------------------------------------------ piano

    private Node plan() {
        for (MaintenancePlan.Step step : MaintenancePlan.Step.values()) {
            steps.getItems().add(new Choice(step, new javafx.beans.property.SimpleBooleanProperty(
                    step != MaintenancePlan.Step.HISTORY && step != MaintenancePlan.Step.BACKUP)));
        }
        steps.setCellFactory(CheckBoxListCell.forListView(Choice::on, new StringConverter<>() {
            @Override
            public String toString(Choice c) {
                String key = c == null ? "" : "upkeep.step." + c.step().name();
                return c == null ? "" : I18n.t(key);
            }

            @Override
            public Choice fromString(String s) {
                return null;
            }
        }));
        steps.setPrefHeight(120);
        A11y.name(steps, I18n.t("upkeep.steps"));
        // La spunta funziona anche da tastiera.
        steps.setOnKeyPressed(e -> {
            Choice c = steps.getSelectionModel().getSelectedItem();
            if (c != null && e.getCode() == javafx.scene.input.KeyCode.SPACE) {
                c.on().set(!c.on().get());
            }
        });
        TextField name = new TextField(I18n.t("upkeep.planName"));
        Button job = change("upkeep.saveJob", () -> {
            String script = planScript();
            String jobName = name.getText().strip();
            read((c, run) -> upkeep.features(c).jobs() ? c.getCatalog() : null, database -> {
                if (database == null) {
                    status.setText(I18n.t("upkeep.unavailable"));
                } else {
                    run("upkeep.saveJob", upkeep.jobSql(jobName, database, script));
                }
            });
        });
        FlowPane save = new FlowPane(8, 6, field("upkeep.name", name),
                button("upkeep.openScript", () -> editor.accept(planScript())),
                button("upkeep.saveScript", () -> saveScript(null)),
                button("upkeep.saveTask", () -> saveScript(name.getText().strip())), job);
        VBox box = new VBox(8, new Label(I18n.t("upkeep.steps")), steps,
                new FlowPane(8, 6, button("upkeep.up", () -> move(-1)), button("upkeep.down", () -> move(1))),
                new FlowPane(8, 6, field("upkeep.minutes", minutes), field("upkeep.excluded", excluded),
                        field("upkeep.historyDays", historyDays)),
                save);
        box.setPadding(new Insets(8));
        return box;
    }

    private void move(int by) {
        int from = steps.getSelectionModel().getSelectedIndex();
        int to = from + by;
        if (from >= 0 && to >= 0 && to < steps.getItems().size()) {
            Choice c = steps.getItems().remove(from);
            steps.getItems().add(to, c);
            steps.getSelectionModel().select(to);
        }
    }

    /** Lo script del piano com'è composto adesso: lo stesso per file, attività e job. */
    public String planScript() {
        return upkeep.planScript(new MaintenancePlan(
                steps.getItems().stream().filter(c -> c.on().get()).map(Choice::step).toList(), thresholds(),
                (int) parse(stalePercent, 20), (int) parse(staleDays, 30), (int) parse(minutes, 0),
                split(excluded.getText()), (int) parse(historyDays, 30)));
    }

    /** Salva lo script in un file e, con un nome, anche l'attività composta che lo esegue. */
    private void saveScript(String task) {
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName("maintenance.sql");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("SQL", "*.sql"));
        File file = FileDialogs.save(FileDialogs.Kind.SCRIPT, chooser, stage);
        if (file == null) {
            return;
        }
        String script = planScript();
        CompositeStore store = task == null ? null : Automation.of(app).composites();
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                Files.writeString(file.toPath(), script);
                if (store != null) {
                    store.save(null, new CompositeTask(task,
                            List.of(CompositeTask.Step.script(profile.id(), file.getAbsolutePath(), false))));
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }), ok -> status.setText(I18n.t("upkeep.saved", file.getName())),
                e -> status.setText(Fx.message(e.getCause() instanceof IOException io ? io : e)));
    }

    // ------------------------------------------------------------------ comune

    private UpkeepAdvice.Thresholds thresholds() {
        var d = UpkeepAdvice.Thresholds.DEFAULT;
        return new UpkeepAdvice.Thresholds((long) parse(minPages, d.minPages()), (long) parse(minReads, d.minReads()),
                parse(reorganizeAt, d.reorganizeAt()), parse(rebuildAt, d.rebuildAt()));
    }

    private <T> void read(Read<T> read, Consumer<T> done) {
        busy(true);
        status.setText(I18n.t("upkeep.reading"));
        Fx.on(app.sessions().connect(profile).thenCompose(s -> s.readAside(c -> {
            try {
                return read.on(c, running::set);
            } finally {
                running.set(null);
            }
        })), result -> {
            busy(false);
            status.setText("");
            done.accept(result);
        }, e -> {
            busy(false);
            status.setText(Fx.message(e));
        });
    }

    private void busy(boolean now) {
        stop.setDisable(!now);
        actions.forEach(n -> n.setDisable(now || Boolean.TRUE.equals(n.getUserData()) && profile.readOnly()));
    }

    /** L'annullamento va al server: non si aspetta sul thread dell'interfaccia. */
    private void cancel() {
        Statement st = running.get();
        if (st != null) {
            Thread.ofVirtual().start(() -> {
                try {
                    st.cancel();
                } catch (SQLException ignored) {
                    // Il driver non sa interrompere: la lettura finisce da sé.
                }
            });
        }
    }

    /** Anteprima, conferma ed esecuzione di ciò che modifica. */
    private void run(String titleKey, List<String> sql) {
        if (sql.isEmpty()) {
            status.setText(I18n.t("upkeep.nothing"));
            return;
        }
        String title = I18n.t(titleKey);
        AdminRunDialog.show(app, profile, AdminRunDialog.Request.of(title, I18n.t("upkeep.runHeader"), sql), editor,
                null);
    }

    private Button button(String key, Runnable action) {
        Button b = new Button(I18n.t(key));
        b.setOnAction(e -> action.run());
        actions.add(b);
        return b;
    }

    /** Un pulsante che modifica: spento sulle connessioni in sola lettura. */
    private Button change(String key, Runnable action) {
        Button b = button(key, action);
        b.setUserData(Boolean.TRUE);
        b.setDisable(profile.readOnly());
        return b;
    }

    private static List<Upkeep.IndexHealth> selected(TableView<Row> rows) {
        return rows.getSelectionModel().getSelectedItems().stream().map(Row::index).toList();
    }

    private static <T> void column(TableView<T> table, String key, Function<T, String> value) {
        TableColumn<T, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(d -> new ReadOnlyStringWrapper(value.apply(d.getValue())));
        table.getColumns().add(c);
        A11y.name(table, I18n.t("upkeep.results"));
    }

    private static <T extends Enum<T>> ComboBox<T> combo(T[] values, String prefix) {
        ComboBox<T> box = new ComboBox<>();
        box.getItems().setAll(values);
        box.setConverter(new StringConverter<>() {
            @Override
            public String toString(T value) {
                String key = value == null ? "" : prefix + value.name();
                return value == null ? "" : I18n.t(key);
            }

            @Override
            public T fromString(String s) {
                return null;
            }
        });
        return box;
    }

    private static Node field(String key, javafx.scene.control.Control control) {
        Label label = new Label(I18n.t(key));
        label.setLabelFor(control);
        A11y.name(control, label.getText());
        return new HBox(4, label, control);
    }

    private static TextArea output(String key) {
        TextArea area = new TextArea();
        area.setEditable(false);
        area.getStyleClass().add("mono");
        area.setPrefRowCount(6);
        A11y.name(area, I18n.t(key));
        return area;
    }

    private static Node page(Node top, TableView<?> table, Node... below) {
        VBox box = new VBox(8, top, table);
        box.getChildren().addAll(below);
        box.setPadding(new Insets(8));
        VBox.setVgrow(table, Priority.ALWAYS);
        return box;
    }

    private static Tab tab(String key, Node content) {
        return new Tab(I18n.t(key), content);
    }

    private static TextField number(long value) {
        TextField f = new TextField(String.valueOf(value));
        f.setPrefColumnCount(5);
        return f;
    }

    private static double parse(TextField field, double otherwise) {
        try {
            return Math.max(0, Double.parseDouble(field.getText().strip().replace(',', '.')));
        } catch (NumberFormatException e) {
            return otherwise;
        }
    }

    private static List<String> split(String text) {
        return java.util.Arrays.stream(text.split(",")).map(String::strip).filter(x -> !x.isEmpty()).toList();
    }

    private static String percent(double value) {
        return String.format(java.util.Locale.ROOT, "%.1f %%", value);
    }
}
