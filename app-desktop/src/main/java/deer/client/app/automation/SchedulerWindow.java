package deer.client.app.automation;

import deer.client.analysis.composite.CompositeStore;
import deer.client.analysis.composite.CompositeTask;
import deer.client.analysis.composite.RunRecord;
import deer.client.analysis.quality.QualityRuleSet;
import deer.client.analysis.schedule.ScheduleStore;
import deer.client.analysis.schedule.ScheduledJob;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.tools.SavedTasks;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.app.ui.TableHeaders;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.stage.Stage;

/**
 * Il pianificatore: le pianificazioni (con il prossimo avvio e il job del
 * sistema), le attività composte e la storia delle esecuzioni con i log di
 * ogni passo. Le pianificazioni girano mentre l'applicazione è aperta.
 */
public final class SchedulerWindow {
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss")
            .withZone(ZoneId.systemDefault());

    private final AppContext app;
    private final Automation automation;
    private final TableView<ScheduledJob> jobs = A11y.name(new TableView<>(), I18n.t("sched.list"));
    private final ListView<CompositeTask> composites = A11y.name(new ListView<>(), I18n.t("comp.list"));
    private final TableView<RunRecord> runs = A11y.name(new TableView<>(), I18n.t("runs.list"));
    private final TextArea log = A11y.name(new TextArea(), I18n.t("runs.log"));
    private final Label status = new Label();
    private final TabPane tabs = new TabPane();
    private Stage stage;
    /** La lettura chiesta per ultima: la risposta di una precedente non si mostra. */
    private long asked;
    private long shown;
    /** Vero mentre si legge quello che serve a un dialogo: un secondo clic non ne apre un altro. */
    private boolean preparing;

    private SchedulerWindow(AppContext app) {
        this.app = app;
        this.automation = Automation.of(app);
    }

    /** Apre la finestra. */
    public static SchedulerWindow show(AppContext app) {
        SchedulerWindow already = OpenWindows.find(SchedulerWindow.class).orElse(null);
        if (already != null) {
            return already;
        }
        SchedulerWindow w = new SchedulerWindow(app);
        w.open();
        OpenWindows.opened(w.stage, w);
        return w;
    }

    public Stage stage() {
        return stage;
    }

    public TabPane tabs() {
        return tabs;
    }

    public int runCount() {
        return runs.getItems().size();
    }

    private void open() {
        tabs.getTabs().addAll(new Tab(I18n.t("sched.tab"), schedulesPane()), new Tab(I18n.t("comp.tab"),
                compositesPane()), new Tab(I18n.t("runs.tab"), runsPane()));
        tabs.getTabs().forEach(t -> t.setClosable(false));
        status.getStyleClass().addAll("tool-status", "status-message");
        status.setText(I18n.t("sched.hint"));
        status.setWrapText(true);
        BorderPane root = new BorderPane(tabs, null, null, status, null);
        BorderPane.setMargin(status, new Insets(6, 8, 6, 8));
        stage = AnalysisStyles.window(I18n.t("sched.title"), root, 1000, 640);
        reload();
    }

    /** Vero quando la finestra mostra l'ultima lettura chiesta. */
    public boolean loaded() {
        return shown == asked;
    }

    /** Rilegge i file in coda, fuori dal thread JavaFX. */
    public void reload() {
        long mine = ++asked;
        Fx.onWhileAlive(read(automation), this, (w, r) -> w.show(mine, r), (w, e) -> w.failed(mine, e));
    }

    /** Quello che la finestra mostra; dopo un errore, ciò che si è letto prima, il resto {@code null}. */
    private record Reading(List<ScheduledJob> jobs, List<CompositeTask> composites, List<RunRecord> runs,
            IOException error) {}

    private static CompletableFuture<Reading> read(Automation automation) {
        return automation.files().submit(() -> {
            List<ScheduledJob> jobs = null;
            List<CompositeTask> composites = null;
            try {
                jobs = automation.schedules().all();
                composites = automation.composites().all();
                return new Reading(jobs, composites, automation.history().all(), null);
            } catch (IOException e) {
                return new Reading(jobs, composites, null, e);
            }
        });
    }

    private void show(long mine, Reading r) {
        if (mine != asked) {
            return;
        }
        shown = mine;
        if (r.jobs() != null) {
            jobs.getItems().setAll(r.jobs());
        }
        if (r.composites() != null) {
            composites.getItems().setAll(r.composites());
        }
        if (r.runs() != null) {
            runs.getItems().setAll(r.runs());
        }
        if (r.error() != null) {
            status.setText(Fx.message(r.error()));
        }
    }

    private void failed(long mine, Throwable e) {
        if (mine == asked) {
            shown = mine;
            status.setText(Fx.message(e));
        }
    }

    /**
     * Una modifica ai file, in coda dietro quelle già chieste, poi la rilettura.
     * Si completa anche se la finestra si chiude, e l'errore si mostra comunque.
     * Il lavoro non deve catturare la finestra.
     */
    private void change(Change change) {
        CompletableFuture<Void> done = automation.files().submit(() -> {
            change.run();
            return null;
        });
        Fx.on(done, x -> { }, e -> Fx.error(I18n.t("sched.title"), e));
        Fx.onWhileAlive(done, this, (w, x) -> w.reload(), (w, e) -> w.reload());
    }

    private interface Change {
        void run() throws IOException;
    }

    /**
     * Legge in coda, dopo le modifiche già chieste, quello che serve a un
     * dialogo, e poi chiama {@code then} se la finestra è ancora aperta. Né
     * {@code read} né {@code then} devono catturarla.
     */
    private <T> void ask(Callable<T> read, BiConsumer<SchedulerWindow, T> then) {
        if (preparing) {
            return;
        }
        preparing = true;
        // Chiusa ma non ancora raccolta dal GC, la finestra riceve la risposta: non deve aprire più niente.
        Fx.onWhileAlive(automation.files().submit(read), this, (w, value) -> {
            w.preparing = false;
            if (w.stage.isShowing()) {
                then.accept(w, value);
            }
        }, (w, e) -> {
            w.preparing = false;
            if (w.stage.isShowing()) {
                Fx.error(I18n.t("sched.title"), e);
            }
        });
    }

    /** I nomi che i dialoghi propongono; un elenco che non si legge resta vuoto. */
    private record Names(List<String> saved, List<String> composites, List<String> quality) {}

    private static Callable<Names> names(Automation automation, Path config) {
        return () -> new Names(orEmpty(() -> new SavedTasks(config).all().stream().map(SavedTasks.Task::name)
                .toList()), orEmpty(() -> automation.composites().all().stream().map(CompositeTask::name).toList()),
                orEmpty(() -> automation.qualitySettings().store().all().stream().map(QualityRuleSet::name)
                        .toList()));
    }

    private static List<String> orEmpty(Callable<List<String>> read) throws Exception {
        try {
            return read.call();
        } catch (IOException e) {
            return List.of();
        }
    }

    /** Il dialogo di una pianificazione nuova ({@code id} {@code null}) o di quella con quell'id, riletta adesso. */
    private void editJob(String id) {
        Automation a = automation;
        Callable<Names> names = names(a, app.platform().directories().config());
        ask(() -> new JobForm(id == null ? null : a.schedules().all().stream().filter(j -> j.id().equals(id))
                .findFirst().orElse(null), names.call()), (w, form) -> {
                    if (id != null && form.job() == null) {
                        w.reload();
                        return;
                    }
                    ScheduleDialog.edit(form.job(), form.names().saved(), form.names().composites(),
                            form.names().quality(), automation.healthTargets(), a.scheduler()).ifPresent(w::saveJob);
                });
    }

    private record JobForm(ScheduledJob job, Names names) {}

    /** Il dialogo di un'attività composta nuova ({@code name} {@code null}) o di quella con quel nome. */
    private void editComposite(String name) {
        Automation a = automation;
        Callable<Names> names = names(a, app.platform().directories().config());
        ask(() -> new CompositeForm(name == null ? null : a.composites().byName(name).orElse(null), names.call()),
                (w, form) -> {
                    if (name != null && form.task() == null) {
                        w.reload();
                        return;
                    }
                    CompositeTaskDialog.edit(w.app, form.task(), form.names().saved(), form.names().composites())
                            .ifPresent(n -> w.saveComposite(name, n));
                });
    }

    private record CompositeForm(CompositeTask task, Names names) {}

    // ------------------------------------------------------------ pianificazioni

    private BorderPane schedulesPane() {
        jobs.getColumns().add(column(I18n.t("sched.task"), j -> ScheduleDialog.targetLabel(j.target(),
                j.targetName()), 230));
        jobs.getColumns().add(column(I18n.t("sched.kind"), j -> AutomationTexts.schedule(j.schedule()), 260));
        jobs.getColumns().add(column(I18n.t("sched.next"), j -> !j.enabled() ? I18n.t("sched.off")
                : automation.scheduler().nextRun(j).map(z -> WHEN.format(z)).orElse("—"), 150));
        jobs.getColumns().add(column(I18n.t("sched.last"), j -> j.lastRunMillis() == 0 ? "—"
                : WHEN.format(Instant.ofEpochMilli(j.lastRunMillis())), 150));
        jobs.getColumns().add(column(I18n.t("sched.protectedShort"), j -> I18n.t(j.allowProtectedWrites()
                ? "sched.yes" : "sched.no"), 90));
        TableHeaders.keepWhole(jobs);
        jobs.setPlaceholder(new Label(I18n.t("sched.empty")));
        Button add = new Button(I18n.t("an.add"));
        add.setOnAction(e -> editJob(null));
        Button edit = new Button(I18n.t("an.edit"));
        edit.setOnAction(e -> {
            ScheduledJob j = jobs.getSelectionModel().getSelectedItem();
            if (j != null) {
                editJob(j.id());
            }
        });
        Button delete = new Button(I18n.t("an.delete"));
        delete.setOnAction(e -> {
            ScheduledJob j = jobs.getSelectionModel().getSelectedItem();
            if (j != null && Fx.confirm(I18n.t("an.delete"), I18n.t("sched.deleteConfirm", j.targetName()))) {
                ScheduleStore store = automation.schedules();
                change(() -> store.delete(j.id()));
            }
        });
        Button runNow = new Button(I18n.t("sched.runNow"));
        runNow.setOnAction(e -> {
            ScheduledJob j = jobs.getSelectionModel().getSelectedItem();
            if (j != null) {
                runNow(j.target(), j.targetName(), j.allowProtectedWrites());
            }
        });
        Button osJob = new Button(I18n.t("sched.osJob"));
        osJob.setOnAction(e -> {
            ScheduledJob j = jobs.getSelectionModel().getSelectedItem();
            if (j != null) {
                OsJobDialog.show(app, j);
            }
        });
        for (Button b : List.of(edit, delete, runNow, osJob)) {
            b.disableProperty().bind(jobs.getSelectionModel().selectedItemProperty().isNull());
        }
        HBox buttons = new HBox(6, add, edit, delete, runNow, osJob);
        BorderPane pane = new BorderPane(jobs, buttons, null, null, null);
        BorderPane.setMargin(buttons, new Insets(0, 0, 8, 0));
        pane.setPadding(new Insets(10));
        return pane;
    }

    private void saveJob(ScheduledJob j) {
        Automation a = automation;
        ScheduleStore store = a.schedules();
        change(() -> store.save(!j.allowProtectedWrites() || j.target() == ScheduledJob.Target.QUALITY ? j
                : j.withApproved(a.fingerprint(a.taskOf(j.target(), j.targetName())))));
    }

    // --------------------------------------------------------- attività composte

    private BorderPane compositesPane() {
        composites.setPlaceholder(new Label(I18n.t("comp.empty")));
        composites.setCellFactory(v -> new javafx.scene.control.ListCell<>() {
            @Override
            protected void updateItem(CompositeTask t, boolean empty) {
                super.updateItem(t, empty);
                setText(empty || t == null ? null : I18n.t("comp.line", t.name(), t.steps().size()));
            }
        });
        Button add = new Button(I18n.t("an.add"));
        add.setOnAction(e -> editComposite(null));
        Button edit = new Button(I18n.t("an.edit"));
        edit.setOnAction(e -> {
            CompositeTask t = composites.getSelectionModel().getSelectedItem();
            if (t != null) {
                editComposite(t.name());
            }
        });
        Button delete = new Button(I18n.t("an.delete"));
        delete.setOnAction(e -> {
            CompositeTask t = composites.getSelectionModel().getSelectedItem();
            if (t != null && Fx.confirm(I18n.t("an.delete"), I18n.t("comp.deleteConfirm", t.name()))) {
                deleteComposite(t.name());
            }
        });
        Button runNow = new Button(I18n.t("sched.runNow"));
        runNow.setOnAction(e -> {
            CompositeTask t = composites.getSelectionModel().getSelectedItem();
            if (t != null) {
                runNow(ScheduledJob.Target.COMPOSITE, t.name(), false);
            }
        });
        for (Button b : List.of(edit, delete, runNow)) {
            b.disableProperty().bind(composites.getSelectionModel().selectedItemProperty().isNull());
        }
        HBox buttons = new HBox(6, add, edit, delete, runNow);
        BorderPane pane = new BorderPane(composites, buttons, null, null, null);
        BorderPane.setMargin(buttons, new Insets(0, 0, 8, 0));
        pane.setPadding(new Insets(10));
        return pane;
    }

    private void saveComposite(String previous, CompositeTask t) {
        CompositeStore store = automation.composites();
        change(() -> store.save(previous, t));
    }

    private void deleteComposite(String name) {
        CompositeStore store = automation.composites();
        change(() -> store.delete(name));
    }

    // -------------------------------------------------------------- esecuzioni

    private SplitPane runsPane() {
        runs.getColumns().add(column(I18n.t("runs.task"), RunRecord::task, 220));
        runs.getColumns().add(column(I18n.t("runs.trigger"), r -> AutomationTexts.trigger(r.trigger()), 100));
        runs.getColumns().add(column(I18n.t("runs.started"), r -> WHEN.format(Instant.ofEpochMilli(r.startedMillis())),
                150));
        runs.getColumns().add(column(I18n.t("runs.duration"), r -> r.endedMillis() == 0 ? "…"
                : String.format(I18n.locale(), "%.1f s", (r.endedMillis() - r.startedMillis()) / 1000.0), 90));
        runs.getColumns().add(column(I18n.t("runs.status"), r -> status(r.status()), 160));
        TableHeaders.keepWhole(runs);
        runs.setPlaceholder(new Label(I18n.t("runs.empty")));
        runs.getSelectionModel().selectedItemProperty().addListener((o, a, r) -> log.setText(r == null ? ""
                : details(r)));
        log.setEditable(false);
        log.getStyleClass().add("code-area");
        Button refresh = new Button(I18n.t("an.refresh"));
        refresh.setOnAction(e -> reload());
        BorderPane top = new BorderPane(runs, new HBox(6, refresh), null, null, null);
        BorderPane.setMargin(runs, new Insets(8, 0, 0, 0));
        top.setPadding(new Insets(10));
        SplitPane split = new SplitPane(top, log);
        split.setOrientation(javafx.geometry.Orientation.VERTICAL);
        split.setDividerPositions(0.55);
        return split;
    }

    static String details(RunRecord r) {
        StringBuilder sb = new StringBuilder();
        for (RunRecord.StepRun s : r.steps()) {
            sb.append(s.index()).append(". ").append(s.label()).append(" — ").append(status(s.status()))
                    .append('\n');
            s.log().forEach(l -> sb.append("    ").append(l).append('\n'));
        }
        return sb.toString();
    }

    static String status(RunRecord.Status s) {
        return switch (s) {
            case PENDING -> I18n.t("auto.status.PENDING");
            case RUNNING -> I18n.t("auto.status.RUNNING");
            case OK -> I18n.t("auto.status.OK");
            case FAILED -> I18n.t("auto.status.FAILED");
            case FAILED_CONTINUED -> I18n.t("auto.status.FAILED_CONTINUED");
            case SKIPPED -> I18n.t("auto.status.SKIPPED");
            case CANCELLED -> I18n.t("auto.status.CANCELLED");
        };
    }

    private void runNow(ScheduledJob.Target target, String name, boolean accepted) {
        Automation a = automation;
        if (target == ScheduledJob.Target.QUALITY) {
            ask(() -> a.qualitySettings().store().byName(name).orElseThrow(
                    () -> new IOException(I18n.t("quality.missing", name))), (w, set) -> {
                        if (Fx.confirm(I18n.t("sched.runNow"), I18n.t("sched.runConfirmQuality", name))) {
                            Fx.onWhileAlive(w.automation.runQuality(set, "manuale"), w,
                                    (open, r) -> open.status.setText(I18n.t("sched.qualityDone", name,
                                            QualityWindow.status(r.status()))),
                                    (open, e) -> open.status.setText(Fx.message(e)));
                        }
                    });
            return;
        }
        if (target == ScheduledJob.Target.HEALTH) {
            status.setText(I18n.t("health.reading"));
            Fx.onWhileAlive(a.runHealth(name, "manuale"), this,
                    (open, r) -> open.status.setText(I18n.t("sched.healthDone", name)),
                    (open, e) -> open.status.setText(Fx.message(e)));
            return;
        }
        ask(() -> a.taskOf(target, name), (w, task) -> {
            String steps = task.steps().stream().map(AutomationTexts::step)
                    .reduce((x, y) -> x + "\n" + y).orElse("");
            if (!Fx.confirm(I18n.t("sched.runNow"), I18n.t(accepted ? "sched.runConfirmProtected"
                    : "sched.runConfirm", name, steps))) {
                return;
            }
            w.automation.run(task, "manuale", accepted, refreshing(new WeakReference<>(w)));
            w.tabs.getSelectionModel().select(2);
        });
    }

    /** Rilegge a ogni passo dell'esecuzione, senza tenere in memoria la finestra chiusa. */
    private static Consumer<RunRecord> refreshing(WeakReference<SchedulerWindow> window) {
        return r -> Fx.later(() -> {
            SchedulerWindow w = window.get();
            if (w != null) {
                w.reload();
            }
        });
    }

    private static <T> TableColumn<T, String> column(String title, Function<T, String> fn, double width) {
        TableColumn<T, String> c = new TableColumn<>(title);
        c.setCellValueFactory(v -> new ReadOnlyStringWrapper(fn.apply(v.getValue())));
        c.setPrefWidth(width);
        return c;
    }
}
