package deer.client.app.automation;

import deer.client.analysis.quality.QualityRule;
import deer.client.analysis.quality.QualityRuleSet;
import deer.client.analysis.quality.QualityRun;
import deer.client.analysis.quality.QualitySettings;
import deer.client.analysis.quality.QualityStore;
import deer.client.analysis.schedule.Schedule;
import deer.client.analysis.schedule.ScheduleStore;
import deer.client.analysis.schedule.ScheduledJob;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.app.ui.TableHeaders;
import deer.client.core.ConnectionProfile;
import java.io.File;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * I controlli di qualità dei dati: gli insiemi di regole per connessione, le
 * regole di ogni insieme con l'ultimo esito, e la storia dei controlli. Le
 * regole stanno in file adatti a Git, nella cartella mostrata in basso; si
 * eseguono a mano da qui o dal pianificatore, e leggono soltanto.
 */
public final class QualityWindow {
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss")
            .withZone(ZoneId.systemDefault());

    private final AppContext app;
    private final Automation automation;
    private final ListView<QualityRuleSet> sets = A11y.name(new ListView<>(), I18n.t("quality.sets"));
    private final TableView<QualityRule> rules = A11y.name(new TableView<>(), I18n.t("quality.rules"));
    private final TableView<QualityRun> runs = A11y.name(new TableView<>(), I18n.t("quality.runs"));
    private final TextArea details = A11y.name(new TextArea(), I18n.t("quality.details"));
    private final Label status = new Label();
    private final Label folder = new Label();
    private final TabPane tabs = new TabPane();
    private List<QualityRun> history = List.of();
    private Stage stage;
    /** La lettura chiesta per ultima: la risposta di una precedente non si mostra. */
    private long asked;
    private long shown;
    /** L'insieme da scegliere quando arriva la lettura: uno nuovo, importato, o quello di prima. */
    private String wanted;
    /** Vero mentre si legge quello che serve a un dialogo: un secondo clic non ne apre un altro. */
    private boolean preparing;

    private QualityWindow(AppContext app) {
        this.app = app;
        this.automation = Automation.of(app);
    }

    /** Apre la finestra. */
    public static QualityWindow show(AppContext app) {
        QualityWindow already = OpenWindows.find(QualityWindow.class).orElse(null);
        if (already != null) {
            return already;
        }
        QualityWindow w = new QualityWindow(app);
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

    /** Quante esecuzioni mostra la storia. */
    public int runCount() {
        return runs.getItems().size();
    }

    /** Quante regole mostra l'insieme scelto. */
    public int ruleCount() {
        return rules.getItems().size();
    }

    /** Sceglie l'insieme con quel nome. */
    public void select(String name) {
        sets.getItems().stream().filter(s -> s.name().equals(name)).findFirst()
                .ifPresent(s -> sets.getSelectionModel().select(s));
    }

    private void open() {
        tabs.getTabs().addAll(new Tab(I18n.t("quality.tab.rules"), rulesPane()), new Tab(I18n.t("quality.tab.history"),
                historyPane()));
        tabs.getTabs().forEach(t -> t.setClosable(false));
        status.getStyleClass().addAll("tool-status", "status-message");
        status.setWrapText(true);
        status.setText(I18n.t("quality.rule.hint"));
        folder.getStyleClass().add("status-message");
        Button choose = new Button(I18n.t("quality.folder.choose"));
        choose.setOnAction(e -> chooseFolder());
        Button reset = new Button(I18n.t("quality.folder.reset"));
        reset.setOnAction(e -> setFolder(null));
        HBox folderBar = new HBox(8, folder, choose, reset);
        folderBar.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        VBox bottom = new VBox(6, status, folderBar);
        BorderPane root = new BorderPane(tabs, null, null, bottom, null);
        BorderPane.setMargin(bottom, new Insets(6, 8, 6, 8));
        stage = AnalysisStyles.window(I18n.t("quality.title"), root, 1200, 680);
        reload();
    }

    /** Vero quando la finestra mostra l'ultima lettura chiesta. */
    public boolean loaded() {
        return shown == asked;
    }

    /** Rilegge insiemi e storia dai file, in coda, fuori dal thread JavaFX. */
    public void reload() {
        long mine = ++asked;
        Fx.onWhileAlive(read(automation), this, (w, r) -> w.show(mine, r), (w, e) -> w.failed(mine, e));
    }

    /** Quello che la finestra mostra; dopo un errore, ciò che si è letto prima, il resto {@code null}. */
    private record Reading(List<QualityRun> history, Path folder, List<QualityRuleSet> sets,
            List<QualityStore.Broken> broken, IOException error) {}

    private static CompletableFuture<Reading> read(Automation automation) {
        return automation.files().submit(() -> {
            List<QualityRun> history = null;
            Path folder = null;
            List<QualityRuleSet> sets = null;
            try {
                QualityStore store = automation.qualitySettings().store();
                history = automation.qualityHistory().all();
                folder = store.folder();
                sets = store.all();
                return new Reading(history, folder, sets, store.broken(), null);
            } catch (IOException e) {
                return new Reading(history, folder, sets, null, e);
            }
        });
    }

    private void show(long mine, Reading r) {
        if (mine != asked) {
            return;
        }
        shown = mine;
        String selected = wanted != null ? wanted
                : Optional.ofNullable(sets.getSelectionModel().getSelectedItem()).map(QualityRuleSet::name)
                        .orElse(null);
        wanted = null;
        if (r.history() != null) {
            history = r.history();
        }
        if (r.folder() != null) {
            folder.setText(I18n.t("quality.folder", r.folder()));
        }
        if (r.sets() != null) {
            sets.getItems().setAll(r.sets());
            runs.getItems().setAll(history);
            if (!history.isEmpty()) {
                runs.getSelectionModel().select(0);
            }
        }
        if (r.broken() != null && !r.broken().isEmpty()) {
            status.setText(I18n.t("quality.broken", r.broken().size(), r.broken().stream()
                    .map(b -> AutomationTexts.fileError(b.error())).collect(Collectors.joining("; "))));
        }
        if (r.error() != null) {
            status.setText(AutomationTexts.fileError(r.error()));
        }
        if (selected != null) {
            select(selected);
        }
        if (sets.getSelectionModel().getSelectedItem() == null && !sets.getItems().isEmpty()) {
            sets.getSelectionModel().select(0);
        }
        showRules();
    }

    private void failed(long mine, Throwable e) {
        if (mine == asked) {
            shown = mine;
            status.setText(AutomationTexts.fileError(e));
        }
    }

    private void showRules() {
        QualityRuleSet set = sets.getSelectionModel().getSelectedItem();
        rules.getItems().setAll(set == null ? List.of() : set.rules());
        rules.refresh();
    }

    // -------------------------------------------------------------------- regole

    private SplitPane rulesPane() {
        // La colonna degli insiemi è stretta: il testo va a capo.
        Label noSets = new Label(I18n.t("quality.set.empty"));
        noSets.setWrapText(true);
        noSets.setPadding(new Insets(0, 8, 0, 8));
        sets.setPlaceholder(noSets);
        sets.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(QualityRuleSet s, boolean empty) {
                super.updateItem(s, empty);
                setText(empty || s == null ? null : I18n.t("quality.set.line", s.name(), connectionName(
                        s.connectionId()), s.rules().size()));
            }
        });
        sets.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> showRules());
        Button newSet = new Button(I18n.t("quality.set.new"));
        newSet.setOnAction(e -> newSet());
        Button deleteSet = new Button(I18n.t("an.delete"));
        deleteSet.setOnAction(e -> {
            QualityRuleSet s = sets.getSelectionModel().getSelectedItem();
            if (s != null && Fx.confirm(I18n.t("an.delete"), I18n.t("quality.set.deleteConfirm", s.name(),
                    s.rules().size()))) {
                QualitySettings settings = automation.qualitySettings();
                change(() -> settings.store().delete(s.name()));
            }
        });
        Button importSet = new Button(I18n.t("quality.import"));
        importSet.setOnAction(e -> importSet());
        Button exportSet = new Button(I18n.t("quality.export"));
        exportSet.setOnAction(e -> exportSet());
        for (Button b : List.of(deleteSet, exportSet)) {
            b.disableProperty().bind(sets.getSelectionModel().selectedItemProperty().isNull());
        }
        // Su due righe: i quattro pulsanti non stanno nella colonna stretta degli insiemi.
        VBox setButtons = new VBox(6, new HBox(6, newSet, deleteSet), new HBox(6, importSet, exportSet));
        BorderPane left = new BorderPane(sets, setButtons, null, null, null);
        BorderPane.setMargin(setButtons, new Insets(0, 0, 8, 0));
        left.setPadding(new Insets(10));

        rules.getColumns().add(column(I18n.t("quality.col.rule"), AutomationTexts::ruleName, 190));
        rules.getColumns().add(column(I18n.t("quality.rule.kind"), r -> kindName(r.kind()), 130));
        rules.getColumns().add(column(I18n.t("quality.col.check"), AutomationTexts::rule, 230));
        rules.getColumns().add(column(I18n.t("quality.col.state"), r -> I18n.t(r.disabled() ? "quality.state.off"
                : "quality.state.on"), 80));
        rules.getColumns().add(column(I18n.t("quality.col.last"), this::lastOutcome, 230));
        TableHeaders.keepWhole(rules);
        rules.setPlaceholder(new Label(I18n.t("quality.rule.empty")));
        Button add = new Button(I18n.t("an.add"));
        add.setOnAction(e -> {
            QualityRuleSet s = sets.getSelectionModel().getSelectedItem();
            if (s != null) {
                // L'id si decide quando si salva: due regole aggiunte di seguito non prendono lo stesso.
                QualityRuleDialog.edit(null, s.nextId()).ifPresent(r -> update(s.name(),
                        now -> now.with(r.withId(now.nextId()))));
            }
        });
        Button edit = new Button(I18n.t("an.edit"));
        edit.setOnAction(e -> {
            QualityRuleSet s = sets.getSelectionModel().getSelectedItem();
            QualityRule r = rules.getSelectionModel().getSelectedItem();
            if (s != null && r != null) {
                editRule(s.name(), r.id());
            }
        });
        Button delete = new Button(I18n.t("an.delete"));
        delete.setOnAction(e -> {
            QualityRuleSet s = sets.getSelectionModel().getSelectedItem();
            QualityRule r = rules.getSelectionModel().getSelectedItem();
            if (s != null && r != null && Fx.confirm(I18n.t("an.delete"), I18n.t("quality.rule.deleteConfirm",
                    AutomationTexts.ruleName(r)))) {
                update(s.name(), now -> now.without(r.id()));
            }
        });
        Button toggle = new Button(I18n.t("quality.toggle"));
        toggle.setOnAction(e -> {
            QualityRuleSet s = sets.getSelectionModel().getSelectedItem();
            QualityRule r = rules.getSelectionModel().getSelectedItem();
            if (s != null && r != null) {
                update(s.name(), now -> rule(now, r.id())
                        .map(x -> now.with(x.withDisabled(!x.disabled()))).orElse(now));
            }
        });
        Button runNow = new Button(I18n.t("quality.runNow"));
        runNow.getStyleClass().add("accent");
        runNow.setOnAction(e -> runNow());
        Button schedule = new Button(I18n.t("quality.schedule"));
        schedule.setOnAction(e -> schedule());
        for (Button b : List.of(edit, delete, toggle)) {
            b.disableProperty().bind(rules.getSelectionModel().selectedItemProperty().isNull());
        }
        for (Button b : List.of(add, runNow, schedule)) {
            b.disableProperty().bind(sets.getSelectionModel().selectedItemProperty().isNull());
        }
        HBox ruleButtons = new HBox(6, add, edit, delete, toggle, runNow, schedule);
        BorderPane right = new BorderPane(rules, ruleButtons, null, null, null);
        BorderPane.setMargin(ruleButtons, new Insets(0, 0, 8, 0));
        right.setPadding(new Insets(10));
        SplitPane split = new SplitPane(left, right);
        split.setDividerPositions(0.27);
        return split;
    }

    private String connectionName(String id) {
        return app.connections().byId(id).map(ConnectionProfile::name).orElse(id);
    }

    /** L'ultimo esito della regola com'è adesso, sulla connessione dell'insieme; «—» finché non c'è. */
    public String lastOutcome(QualityRule rule) {
        QualityRuleSet set = sets.getSelectionModel().getSelectedItem();
        if (set == null) {
            return "";
        }
        return QualityRun.lastOutcome(history, set, rule)
                .map(x -> status(x.status()) + " · " + x.message()).orElse("—");
    }

    /** Un lavoro sui file. */
    private interface Change {
        void run() throws IOException;
    }

    /**
     * Una modifica ai file, in coda dietro quelle già chieste, poi la rilettura.
     * Si completa anche se la finestra si chiude, e l'errore si mostra comunque.
     * Il lavoro non deve catturare la finestra.
     */
    private void change(Change change) {
        change(change, null);
    }

    /** Come {@link #change(Change)}; se riesce, la rilettura sceglie l'insieme {@code select}. */
    private void change(Change change, String select) {
        CompletableFuture<Void> done = automation.files().submit(() -> {
            change.run();
            return null;
        });
        Fx.on(done, x -> { }, e -> Fx.error(I18n.t("quality.title"), AutomationTexts.fileError(e)));
        Fx.onWhileAlive(done, this, (w, x) -> {
            w.wanted = select == null ? w.wanted : select;
            w.reload();
        }, (w, e) -> w.reload());
    }

    /**
     * Legge l'insieme com'è adesso nel file, lo cambia e lo salva, in un solo
     * turno: una modifica chiesta subito prima non va persa.
     */
    private void update(String name, UnaryOperator<QualityRuleSet> edit) {
        QualitySettings settings = automation.qualitySettings();
        change(() -> {
            QualityStore store = settings.store();
            store.save(edit.apply(current(store, name)));
        });
    }

    private static QualityRuleSet current(QualityStore store, String name) throws IOException {
        return store.byName(name).orElseThrow(() -> new IOException(I18n.t("quality.missing", name)));
    }

    /** La regola com'è adesso nel file, se c'è ancora. */
    private static Optional<QualityRule> rule(QualityRuleSet set, String id) {
        return set.rules().stream().filter(r -> r.id().equals(id)).findFirst();
    }

    /** Il dialogo di una regola, riempito con quella che sta nel file dopo le modifiche già chieste. */
    private void editRule(String name, String id) {
        if (preparing) {
            return;
        }
        preparing = true;
        QualitySettings settings = automation.qualitySettings();
        // Chiusa ma non ancora raccolta dal GC, la finestra riceve la risposta: non deve aprire più niente.
        Fx.onWhileAlive(automation.files().submit(() -> rule(current(settings.store(), name), id)), this,
                (w, found) -> {
                    w.preparing = false;
                    if (!w.stage.isShowing()) {
                        return;
                    }
                    if (found.isEmpty()) {
                        w.reload();
                        return;
                    }
                    QualityRuleDialog.edit(found.get(), id).ifPresent(n -> w.update(name, now -> now.with(n)));
                }, (w, e) -> {
                    w.preparing = false;
                    if (w.stage.isShowing()) {
                        Fx.error(I18n.t("quality.title"), AutomationTexts.fileError(e));
                    }
                });
    }

    private void newSet() {
        Dialog<QualityRuleSet> dialog = new Dialog<>();
        dialog.setTitle(I18n.t("quality.set.new"));
        if (Fx.owner() != null) {
            dialog.initOwner(Fx.owner());
        }
        ButtonType ok = new ButtonType(I18n.t("an.save"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        AnalysisStyles.apply(dialog.getDialogPane());
        TextField name = A11y.name(new TextField(), I18n.t("quality.set.name"));
        ComboBox<ConnectionProfile> connection = A11y.name(new ComboBox<>(), I18n.t("quality.set.connection"));
        connection.getItems().setAll(app.connections().all());
        connection.setConverter(new StringConverter<>() {
            @Override
            public String toString(ConnectionProfile p) {
                return p == null ? "" : p.name();
            }

            @Override
            public ConnectionProfile fromString(String s) {
                return null;
            }
        });
        if (!connection.getItems().isEmpty()) {
            connection.getSelectionModel().select(0);
        }
        GridPane g = new GridPane();
        g.setHgap(8);
        g.setVgap(8);
        g.setPadding(new Insets(10));
        g.addRow(0, AnalysisStyles.label(I18n.t("quality.set.name"), name), name);
        g.addRow(1, AnalysisStyles.label(I18n.t("quality.set.connection"), connection), connection);
        dialog.getDialogPane().setContent(g);
        dialog.getDialogPane().lookupButton(ok).disableProperty().bind(name.textProperty().isEmpty()
                .or(connection.valueProperty().isNull()));
        dialog.setResultConverter(b -> b == ok ? QualityRuleSet.of(name.getText(), connection.getValue().id(),
                List.of()) : null);
        dialog.showAndWait().ifPresent(this::create);
    }

    private void create(QualityRuleSet s) {
        QualitySettings settings = automation.qualitySettings();
        change(() -> {
            QualityStore store = settings.store();
            if (store.byName(s.name()).isPresent()) {
                throw new IOException(I18n.t("quality.set.exists", s.name()));
            }
            store.save(s);
        }, s.name());
    }

    private static FileChooser chooser(String title) {
        FileChooser c = new FileChooser();
        c.setTitle(title);
        c.getExtensionFilters().add(new FileChooser.ExtensionFilter("*" + QualityStore.SUFFIX, "*"
                + QualityStore.SUFFIX, "*.json"));
        return c;
    }

    private void importSet() {
        File file = FileDialogs.open(FileDialogs.Kind.IMPORT, chooser(I18n.t("quality.import")), stage);
        if (file != null) {
            importFile(file.toPath());
        }
    }

    /** Un file di regole letto: salvato, o in attesa di conferma perché il nome c'è già. */
    private record Imported(QualityRuleSet set, boolean saved) {}

    private void importFile(Path file) {
        QualitySettings settings = automation.qualitySettings();
        CompletableFuture<Imported> read = automation.files().submit(() -> {
            QualityRuleSet s = QualityStore.read(file);
            QualityStore store = settings.store();
            if (store.byName(s.name()).isPresent()) {
                return new Imported(s, false);
            }
            store.save(s);
            return new Imported(s, true);
        });
        // Anche a finestra chiusa: l'importazione chiesta si completa, chiedendo conferma se serve.
        importDone(app, automation, read, new WeakReference<>(this));
    }

    /** Statico: chi aspetta il file non deve tenere in memoria la finestra. */
    private static void importDone(AppContext app, Automation automation, CompletableFuture<Imported> read,
            WeakReference<QualityWindow> window) {
        Fx.on(read, imported -> {
            QualityRuleSet s = imported.set();
            if (!imported.saved()) {
                if (!Fx.confirm(I18n.t("quality.import"), I18n.t("quality.set.replaceConfirm", s.name()))) {
                    reload(window, null);
                    return;
                }
                QualitySettings settings = automation.qualitySettings();
                CompletableFuture<Imported> replaced = automation.files().submit(() -> {
                    settings.store().save(s);
                    return new Imported(s, true);
                });
                importDone(app, automation, replaced, window);
                return;
            }
            if (app.connections().byId(s.connectionId()).isEmpty()) {
                Fx.info(I18n.t("quality.title"), I18n.t("quality.noConnection", s.connectionId()));
            }
            reload(window, s.name());
        }, e -> {
            Fx.error(I18n.t("quality.title"), AutomationTexts.fileError(e));
            reload(window, null);
        });
    }

    /** Rilegge, se la finestra c'è ancora, scegliendo l'insieme dato. */
    private static void reload(WeakReference<QualityWindow> window, String select) {
        QualityWindow w = window.get();
        if (w != null) {
            w.wanted = select;
            w.reload();
        }
    }

    private void exportSet() {
        QualityRuleSet s = sets.getSelectionModel().getSelectedItem();
        if (s == null) {
            return;
        }
        FileChooser c = chooser(I18n.t("quality.export"));
        c.setInitialFileName(s.name().replaceAll("[^\\p{L}\\p{N}]+", "-") + QualityStore.SUFFIX);
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, c, stage);
        if (file != null) {
            QualitySettings settings = automation.qualitySettings();
            change(() -> QualityStore.write(current(settings.store(), s.name()), file.toPath()));
        }
    }

    private void chooseFolder() {
        DirectoryChooser c = new DirectoryChooser();
        c.setTitle(I18n.t("quality.folder.choose"));
        File dir = FileDialogs.directory(FileDialogs.Kind.OTHER, c, stage);
        if (dir != null) {
            setFolder(dir);
        }
    }

    private void setFolder(File dir) {
        QualitySettings settings = automation.qualitySettings();
        wanted = Optional.ofNullable(sets.getSelectionModel().getSelectedItem()).map(QualityRuleSet::name)
                .orElse(null);
        // Quello mostrato è della cartella di prima: non deve più ricevere modifiche, né tornare con una
        // lettura già in corso.
        asked++;
        sets.getItems().clear();
        change(() -> settings.setFolder(dir == null ? null : dir.toPath()));
    }

    private void runNow() {
        QualityRuleSet s = sets.getSelectionModel().getSelectedItem();
        if (s == null) {
            return;
        }
        if (app.connections().byId(s.connectionId()).isEmpty()) {
            Fx.error(I18n.t("quality.title"), I18n.t("quality.noConnection", s.connectionId()));
            return;
        }
        status.setText(I18n.t("quality.running", s.name()));
        // Le regole di adesso, dopo le modifiche già chieste. L'esecuzione parte anche a finestra chiusa.
        QualitySettings settings = automation.qualitySettings();
        String name = s.name();
        run(automation, automation.files().submit(() -> current(settings.store(), name)), name,
                new WeakReference<>(this));
    }

    /** Statico: chi aspetta il file o il database non deve tenere in memoria la finestra. */
    private static void run(Automation automation, CompletableFuture<QualityRuleSet> set, String name,
            WeakReference<QualityWindow> window) {
        set.thenCompose(current -> automation.runQuality(current, "manuale")).whenComplete((run, e) -> Fx.later(() -> {
            QualityWindow w = window.get();
            if (w != null) {
                w.status.setText(e != null ? Fx.message(e)
                        : I18n.t("sched.qualityDone", name, status(run.status())));
                w.reload();
            }
        }));
    }

    private void schedule() {
        QualityRuleSet s = sets.getSelectionModel().getSelectedItem();
        if (s == null) {
            return;
        }
        ScheduledJob draft = new ScheduledJob(UUID.randomUUID().toString(), ScheduledJob.Target.QUALITY, s.name(),
                Schedule.daily(LocalTime.of(2, 0)), true, false, System.currentTimeMillis(), 0);
        ScheduleDialog.edit(draft, List.of(), List.of(), List.of(s.name())).ifPresent(this::saveSchedule);
    }

    private void saveSchedule(ScheduledJob job) {
        ScheduleStore schedules = automation.schedules();
        CompletableFuture<Void> saved = automation.files().submit(() -> {
            schedules.save(job);
            return null;
        });
        Fx.on(saved, x -> { }, e -> Fx.error(I18n.t("quality.title"), e));
        Fx.onWhileAlive(saved, this, (w, x) -> w.status.setText(I18n.t("quality.scheduled",
                AutomationTexts.schedule(job.schedule()))), (w, e) -> { });
    }

    // --------------------------------------------------------------------- storia

    private SplitPane historyPane() {
        runs.getColumns().add(column(I18n.t("quality.col.set"), QualityRun::ruleSet, 220));
        runs.getColumns().add(column(I18n.t("runs.trigger"), r -> AutomationTexts.trigger(r.trigger()), 100));
        runs.getColumns().add(column(I18n.t("runs.started"), r -> WHEN.format(Instant.ofEpochMilli(r.startedMillis())),
                150));
        runs.getColumns().add(column(I18n.t("runs.duration"), r -> String.format(I18n.locale(), "%.1f s",
                (r.endedMillis() - r.startedMillis()) / 1000.0), 90));
        runs.getColumns().add(column(I18n.t("runs.status"), r -> status(r.status()), 110));
        runs.getColumns().add(column(I18n.t("quality.col.problems"), r -> r.problems().size() + " / "
                + r.results().size(), 150));
        TableHeaders.keepWhole(runs);
        runs.setPlaceholder(new Label(I18n.t("runs.empty")));
        runs.getSelectionModel().selectedItemProperty().addListener((o, a, r) -> details.setText(r == null ? ""
                : details(r)));
        details.setEditable(false);
        details.getStyleClass().add("code-area");
        Button refresh = new Button(I18n.t("an.refresh"));
        refresh.setOnAction(e -> reload());
        BorderPane top = new BorderPane(runs, new HBox(6, refresh), null, null, null);
        BorderPane.setMargin(runs, new Insets(8, 0, 0, 0));
        top.setPadding(new Insets(10));
        SplitPane split = new SplitPane(top, details);
        split.setOrientation(Orientation.VERTICAL);
        split.setDividerPositions(0.55);
        return split;
    }

    static String details(QualityRun run) {
        StringBuilder sb = new StringBuilder();
        for (QualityRun.Result r : run.results()) {
            sb.append(status(r.status())).append(" — ").append(r.rule()).append(": ").append(r.message())
                    .append(" (").append(r.millis()).append(" ms)\n");
        }
        return sb.toString();
    }

    static String status(QualityRun.Status s) {
        return switch (s) {
            case OK -> I18n.t("quality.status.OK");
            case VIOLATED -> I18n.t("quality.status.VIOLATED");
            case ERROR -> I18n.t("quality.status.ERROR");
        };
    }

    static String kindName(QualityRule.Kind k) {
        return switch (k) {
            case NOT_NULL -> I18n.t("quality.kind.NOT_NULL");
            case UNIQUE -> I18n.t("quality.kind.UNIQUE");
            case RANGE -> I18n.t("quality.kind.RANGE");
            case REGEX -> I18n.t("quality.kind.REGEX");
            case FOREIGN_KEY -> I18n.t("quality.kind.FOREIGN_KEY");
            case FRESHNESS -> I18n.t("quality.kind.FRESHNESS");
            case CUSTOM_SQL -> I18n.t("quality.kind.CUSTOM_SQL");
        };
    }

    private static <T> TableColumn<T, String> column(String title, Function<T, String> fn, double width) {
        TableColumn<T, String> c = new TableColumn<>(title);
        c.setCellValueFactory(v -> new ReadOnlyStringWrapper(fn.apply(v.getValue())));
        c.setPrefWidth(width);
        return c;
    }
}
