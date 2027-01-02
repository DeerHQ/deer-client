package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.admin.AdminStatement;
import deer.client.db.jobs.JobRun;
import deer.client.db.jobs.JobSpec;
import deer.client.db.jobs.Schedules;
import deer.client.db.jobs.ServerJob;
import deer.client.db.jobs.ServerJobs;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * I job che girano nel server (non le attività dell'app): elenco con il
 * perché non partono, storia passo per passo, comandi, modulo, script e
 * sovrapposizioni. Ogni comando passa dall'anteprima di {@link AdminRunDialog}.
 */
public final class ServerJobsWindow {
    /** Quanto avanti si guarda per le sovrapposizioni. */
    private static final int RUNS_PER_JOB = 50;

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss VV");
    private static ServerJobsWindow last;

    private final AppContext app;
    private final ConnectionProfile profile;
    private final ServerJobs jobs;
    private final Consumer<String> openInEditor;
    private final ObservableList<ServerJob> all = FXCollections.observableArrayList();
    private final TableView<ServerJob> table = new TableView<>();
    private final TableView<JobRun> history = new TableView<>();
    private final TextArea detail = new TextArea();
    private final TextArea script = new TextArea();
    private final TextArea overlaps = new TextArea();
    private final Label notices = new Label();
    private final Label status = new Label();
    private final TabPane tabs = new TabPane();
    private List<String> steps = List.of();
    private Stage stage;

    private ServerJobsWindow(AppContext app, ConnectionProfile profile, ServerJobs jobs,
            Consumer<String> openInEditor) {
        this.app = app;
        this.profile = profile;
        this.jobs = jobs;
        this.openInEditor = openInEditor;
    }

    /** Apre la finestra dei job di una connessione. */
    public static ServerJobsWindow show(AppContext app, ConnectionProfile profile, ServerJobs jobs,
            Consumer<String> openInEditor) {
        last = new ServerJobsWindow(app, profile, jobs, openInEditor);
        last.build();
        last.refresh();
        return last;
    }

    /** L'ultima finestra aperta, per le prove. */
    public static ServerJobsWindow last() {
        return last;
    }

    public Stage stage() {
        return stage;
    }

    /** I job mostrati, per le prove. */
    public List<ServerJob> shown() {
        return List.copyOf(table.getItems());
    }

    private void build() {
        A11y.name(table, I18n.t("jobs.menu"));
        A11y.name(history, I18n.t("jobs.history"));
        A11y.name(detail, I18n.t("jobs.message"));
        A11y.name(script, I18n.t("jobs.script"));
        A11y.name(overlaps, I18n.t("jobs.overlaps"));
        column(table, "objects.name", ServerJob::name, 220);
        column(table, "jobs.state", j -> I18n.t(j.running() ? "jobs.outcome.RUNNING"
                : j.enabled() ? "jobs.enabled" : "jobs.disabled"), 90);
        column(table, "jobs.lastOutcome", j -> outcome(j.lastOutcome()), 100);
        column(table, "jobs.lastRun", j -> when(j.lastRun()), 190);
        column(table, "jobs.duration", j -> duration(j.lastDuration()), 80);
        column(table, "jobs.nextRun", j -> when(j.nextRun()), 190);
        column(table, "jobs.owner", ServerJob::owner, 110);
        column(table, "jobs.category", ServerJob::category, 130);
        column(table, "jobs.failures", j -> j.recentFailures() == 0 ? "" : String.valueOf(j.recentFailures()), 60);
        column(table, "jobs.why", ServerJobsWindow::why, 320);
        column(history, "jobs.step", r -> r.step() == 0 ? I18n.t("jobs.wholeRun") : r.stepName(), 220);
        column(history, "jobs.lastOutcome", r -> outcome(r.outcome()), 100);
        column(history, "jobs.lastRun", r -> when(r.started()), 190);
        column(history, "jobs.duration", r -> duration(r.duration()), 80);
        column(history, "jobs.node", JobRun::node, 130);
        column(history, "jobs.message", JobRun::message, 360);
        table.setPlaceholder(new Label(I18n.t("jobs.empty")));
        history.setPlaceholder(new Label(I18n.t("jobs.noHistory")));

        FilteredList<ServerJob> filtered = new FilteredList<>(all);
        SortedList<ServerJob> sorted = new SortedList<>(filtered);
        sorted.comparatorProperty().bind(table.comparatorProperty());
        table.setItems(sorted);
        TextField filter = A11y.name(new TextField(), I18n.t("jobs.filter"));
        filter.setPromptText(I18n.t("jobs.filter"));
        filter.textProperty().addListener((o, a, b) -> filtered.setPredicate(j -> j.matches(b)));

        FlowPane bar = new FlowPane(8, 6);
        bar.getChildren().addAll(filter, button("tools.refresh", this::refresh));
        if (!profile.readOnly()) {
            bar.getChildren().addAll(button("jobs.new", () -> form(null)),
                    button("jobs.edit", () -> selected(this::form)),
                    button("jobs.enable", () -> selected(j -> run("jobs.enable", j, jobs.setEnabled(j, true)))),
                    button("jobs.disable", () -> selected(j -> run("jobs.disable", j, jobs.setEnabled(j, false)))),
                    button("jobs.start", () -> selected(j -> run("jobs.start", j, jobs.start(j, "")))),
                    button("jobs.startFrom", () -> selected(this::startFrom)),
                    button("jobs.stop", () -> selected(j -> run("jobs.stop", j, jobs.stop(j, false)))),
                    button("jobs.forceStop", () -> selected(j -> run("jobs.forceStop", j, jobs.stop(j, true)))),
                    button("jobs.delete", () -> selected(j -> run("jobs.delete", j, jobs.delete(j)))));
        }
        bar.getChildren().addAll(button("jobs.script", () -> selected(this::showScript)),
                button("jobs.overlaps", this::showOverlaps));
        if (!jobs.objectKinds().isEmpty()) {
            bar.getChildren().add(button("jobs.objects",
                    () -> JobObjectsWindow.show(app, profile, jobs.objectKinds(), openInEditor)));
        }

        detail.setEditable(false);
        detail.setWrapText(true);
        script.setEditable(false);
        script.getStyleClass().add("mono");
        overlaps.setEditable(false);
        history.getSelectionModel().selectedItemProperty().addListener((o, a, r) -> {
            if (r != null) {
                detail.setText(r.message() + (r.output().isBlank() ? "" : "\n\n" + r.output()));
            }
        });
        SplitPane historyPane = new SplitPane(history, detail);
        historyPane.setDividerPositions(0.7);
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getTabs().addAll(new Tab(I18n.t("jobs.history"), historyPane), new Tab(I18n.t("jobs.script"), script),
                new Tab(I18n.t("jobs.overlaps"), overlaps));
        SplitPane split = new SplitPane(table, tabs);
        split.setOrientation(Orientation.VERTICAL);
        VBox.setVgrow(split, Priority.ALWAYS);
        notices.setWrapText(true);
        status.setWrapText(true);
        status.getStyleClass().add("muted");
        VBox root = new VBox(8, notices, bar, split, status);
        root.setPadding(new Insets(10));
        table.getSelectionModel().selectedItemProperty().addListener((o, a, j) -> {
            script.clear();
            loadHistory(j);
        });
        stage = AdminWindows.open(I18n.t("jobs.title", profile.name()), root, 1150, 700);
    }

    private static Button button(String key, Runnable action) {
        Button b = new Button(I18n.t(key));
        b.setOnAction(e -> action.run());
        return b;
    }

    private static <T> void column(TableView<T> table, String key, Function<T, String> value, double width) {
        TableColumn<T, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        c.setPrefWidth(width);
        table.getColumns().add(c);
    }

    private void selected(Consumer<ServerJob> action) {
        ServerJob job = table.getSelectionModel().getSelectedItem();
        if (job == null) {
            status.setText(I18n.t("jobs.select"));
        } else {
            action.accept(job);
        }
    }

    /** Legge dal server su un thread di sfondo e porta il risultato sul thread dell'interfaccia. */
    <T> void read(Read<T> read, Consumer<T> ok) {
        CompletableFuture<T> f = app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().read(read::from);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
        Fx.on(f, ok, e -> status.setText(Fx.message(e)));
    }

    /** Una lettura dal catalogo dei job. */
    interface Read<T> {
        T from(Connection c) throws SQLException;
    }

    /** Rilegge avvisi ed elenco. */
    public void refresh() {
        status.setText("");
        read(c -> new Listed(jobs.notices(c).stream().map(ExplanationTexts::text).toList(), jobs.list(c)), listed -> {
            notices.setText(String.join("\n", listed.notices));
            notices.setManaged(!listed.notices.isEmpty());
            ServerJob before = table.getSelectionModel().getSelectedItem();
            all.setAll(listed.jobs);
            if (before != null) {
                all.stream().filter(j -> j.name().equals(before.name()) && j.owner().equals(before.owner()))
                        .findFirst().ifPresent(j -> table.getSelectionModel().select(j));
            }
        });
    }

    private record Listed(List<String> notices, List<ServerJob> jobs) {}

    private record History(List<JobRun> runs, List<String> steps) {}

    private void loadHistory(ServerJob job) {
        history.getItems().clear();
        detail.clear();
        steps = List.of();
        if (job == null) {
            return;
        }
        read(c -> new History(jobs.history(c, job), jobs.read(c, job).steps().stream().map(s -> s.name()).toList()),
                h -> {
                    if (table.getSelectionModel().getSelectedItem() != job) {
                        return;
                    }
                    steps = h.steps;
                    history.getItems().setAll(h.runs);
                    List<String> skipped = JobRun.notRun(h.runs, h.steps);
                    if (!skipped.isEmpty()) {
                        detail.setText(I18n.t("jobs.notRun", String.join(", ", skipped)));
                    }
                });
    }

    private void startFrom(ServerJob job) {
        if (steps.size() < 2) {
            run("jobs.start", job, jobs.start(job, ""));
            return;
        }
        ChoiceDialog<String> dialog = new ChoiceDialog<>(steps.getFirst(), steps);
        dialog.setTitle(I18n.t("jobs.startFrom"));
        dialog.setHeaderText(job.name());
        dialog.initOwner(stage);
        dialog.showAndWait().ifPresent(step -> run("jobs.start", job, jobs.start(job, step)));
    }

    private void run(String key, ServerJob job, List<AdminStatement> statements) {
        AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t(key) + " · " + job.name(), null, null,
                () -> statements, List.of()), openInEditor, this::refresh);
    }

    private void form(ServerJob job) {
        read(c -> new Form(jobs.options(c), job == null ? null : jobs.read(c, job)),
                f -> new ServerJobForm(app, profile, jobs, this, f.options, f.current, openInEditor).show());
    }

    private record Form(ServerJobs.Options options, JobSpec current) {}

    private void showScript(ServerJob job) {
        read(c -> jobs.script(c, job), text -> {
            script.setText(text);
            tabs.getSelectionModel().select(1);
        });
    }

    private void showOverlaps() {
        List<ServerJob> enabled = all.stream().filter(ServerJob::enabled).toList();
        read(c -> {
            List<Schedules.Planned> runs = new ArrayList<>();
            for (ServerJob j : enabled) {
                for (var schedule : jobs.read(c, j).schedules()) {
                    for (ZonedDateTime t : jobs.nextRuns(c, schedule, RUNS_PER_JOB)) {
                        runs.add(new Schedules.Planned(j.name(), t, j.lastDuration()));
                    }
                }
            }
            return Schedules.overlaps(runs);
        }, found -> {
            overlaps.setText(found.isEmpty() ? I18n.t("jobs.noOverlaps") : String.join("\n", found.stream()
                    .map(o -> when(o.from()) + "  " + o.first() + " + " + o.second()).toList()));
            tabs.getSelectionModel().select(2);
        });
    }

    static String when(ZonedDateTime t) {
        return t == null ? "" : WHEN.format(t);
    }

    private static String duration(Duration d) {
        return d == null ? "" : "%d:%02d:%02d".formatted(d.toHours(), d.toMinutesPart(), d.toSecondsPart());
    }

    private static String outcome(ServerJob.Outcome outcome) {
        String key = "jobs.outcome." + outcome.name();
        return outcome == ServerJob.Outcome.NONE ? "" : I18n.t(key);
    }

    private static String why(ServerJob job) {
        return String.join("; ", job.whyNot().stream().map(ExplanationTexts::text).toList());
    }
}
