package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.admin.AdminStatement;
import deer.client.db.restore.BackupFileInfo;
import deer.client.db.restore.BackupSet;
import deer.client.db.restore.DatabaseSnapshot;
import deer.client.db.restore.LogMark;
import deer.client.db.restore.RestoreDialect;
import deer.client.db.restore.RestorePlan;
import deer.client.db.restore.RestorePlanner;
import deer.client.db.restore.RestoreServer;
import deer.client.db.restore.RestoreTarget;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.beans.property.SimpleStringProperty;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.Slider;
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
import javafx.util.StringConverter;

/**
 * Ripristino a un momento preciso: i backup (dalla storia del server o da un
 * file), il piano con il controllo della catena e le fotografie di database.
 * Ogni istruzione passa da {@link AdminRunDialog}, che la mostra e chiede
 * conferma; niente parte da solo.
 */
public final class RestoreWindow {

    /** Che cosa ripristinare. */
    private enum Mode { NEW, OVERWRITE, CONTINUE, PARTS }

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final AppContext app;
    private final ConnectionProfile profile;
    private final RestoreDialect dialect;
    private final Consumer<String> openInEditor;
    private final Stage stage;
    private final List<BackupSet> sets = new ArrayList<>();
    private RestoreServer server;
    private List<LogMark> marks = List.of();

    private final Label status = label("");
    private final ComboBox<String> historyOf = named(new ComboBox<>(), "dbrestore.database");
    private final TextField location = named(new TextField(), "dbrestore.location");
    private final TextField credential = named(new TextField(), "dbrestore.credential");
    private final TableView<BackupSet> table = named(new TableView<>(), "dbrestore.tab.backups");
    private final TextArea detail = area("dbrestore.detail");

    private final ComboBox<String> source = named(new ComboBox<>(), "dbrestore.source");
    private final Slider timeline = named(new Slider(), "dbrestore.timeline");
    private final TextField instant = named(new TextField(), "dbrestore.instant");
    private final ComboBox<LogMark> mark = named(new ComboBox<>(), "dbrestore.mark");
    private final ComboBox<Mode> mode = named(new ComboBox<>(), "dbrestore.mode");
    private final TextField name = named(new TextField(), "dbrestore.newName");
    private final ComboBox<RestoreDialect.Finish> finish = named(new ComboBox<>(), "dbrestore.finish");
    private final TextField filegroups = named(new TextField(), "dbrestore.filegroups");
    private final TextField pages = named(new TextField(), "dbrestore.pages");
    private final TextArea planText = area("dbrestore.plan");
    private final Button prepare = new Button(I18n.t("dbrestore.prepare"));

    private final ListView<DatabaseSnapshot> snapshots = named(new ListView<>(), "dbrestore.tab.snapshots");
    private final ComboBox<String> snapshotOf = named(new ComboBox<>(), "dbrestore.database");
    private final TextField snapshotName = named(new TextField(), "dbrestore.snapshotName");
    private final Button createSnapshot = new Button(I18n.t("dbrestore.snapshot.create"));
    private final Button dropSnapshot = new Button(I18n.t("dbrestore.snapshot.drop"));
    private final Button revertSnapshot = new Button(I18n.t("dbrestore.snapshot.revert"));

    private RestoreWindow(AppContext app, ConnectionProfile profile, RestoreDialect dialect,
            Consumer<String> openInEditor) {
        this.app = app;
        this.profile = profile;
        this.dialect = dialect;
        this.openInEditor = openInEditor;
        Tab backups = tab("dbrestore.tab.backups", backupsPane());
        Tab restore = tab("dbrestore.tab.restore", restorePane());
        Tab photos = tab("dbrestore.tab.snapshots", snapshotsPane());
        TabPane tabs = new TabPane(backups, restore, photos);
        VBox.setVgrow(tabs, Priority.ALWAYS);
        VBox root = new VBox(8, label(I18n.t("dbrestore.serverPaths")), tabs, status);
        root.setPadding(new Insets(12));
        this.stage = AdminWindows.open(I18n.t("dbrestore.title", profile.name()), root, 900, 680);
    }

    /** Apre la finestra e legge il server. */
    public static RestoreWindow show(AppContext app, ConnectionProfile profile, RestoreDialect dialect,
            Consumer<String> openInEditor) {
        RestoreWindow w = new RestoreWindow(app, profile, dialect, openInEditor);
        w.refresh();
        return w;
    }

    /** La finestra con dati già letti, senza collegarsi: per le prove. */
    public static RestoreWindow preview(AppContext app, ConnectionProfile profile, RestoreDialect dialect,
            RestoreServer server, List<BackupSet> sets) {
        RestoreWindow w = new RestoreWindow(app, profile, dialect, null);
        w.serverRead(server);
        w.setSets(sets);
        return w;
    }

    public Stage stage() {
        return stage;
    }

    /** Il testo del piano mostrato. */
    public String planText() {
        return planText.getText();
    }

    // Disposizione

    private Node backupsPane() {
        Button history = new Button(I18n.t("dbrestore.history"));
        history.setOnAction(e -> readHistory());
        Button read = new Button(I18n.t("dbrestore.read"));
        read.setOnAction(e -> readFile());
        location.setPrefColumnCount(30);
        column("dbrestore.column.database", BackupSet::database, 110);
        column("dbrestore.column.type", s -> typeName(s.type()), 100);
        column("dbrestore.column.start", s -> time(s.start()), 140);
        column("dbrestore.column.duration", s -> s.start() == null || s.finish() == null ? ""
                : Duration.between(s.start(), s.finish()).toSeconds() + " s", 70);
        column("dbrestore.column.size", s -> size(s.size()), 80);
        column("dbrestore.column.version", BackupSet::serverVersion, 90);
        column("dbrestore.column.path", s -> String.join(", ", s.locations()), 320);
        Button verify = new Button(I18n.t("dbrestore.verify"));
        verify.setOnAction(e -> {
            BackupSet set = table.getSelectionModel().getSelectedItem();
            if (set != null) {
                String cred = credential.getText();
                read(c -> {
                    dialect.verify(c, set, cred);
                    return true;
                }, ok -> detail.setText(I18n.t("dbrestore.verified")));
            }
        });
        Button contents = new Button(I18n.t("dbrestore.contents"));
        contents.setOnAction(e -> {
            BackupSet set = table.getSelectionModel().getSelectedItem();
            if (set != null) {
                String cred = credential.getText();
                read(c -> dialect.files(c, set, cred), files -> detail.setText(String.join("\n", files.stream()
                        .map(f -> f.logical() + " · " + f.filegroup() + " · " + size(f.size()) + " · " + f.physical())
                        .toList())));
            }
        });
        VBox.setVgrow(table, Priority.ALWAYS);
        detail.setPrefRowCount(5);
        return pane(row(text("dbrestore.database"), historyOf, history),
                row(text("dbrestore.location"), location, text("dbrestore.credential"), credential, read), table,
                row(verify, contents), detail);
    }

    private Node restorePane() {
        source.setOnAction(e -> sourceChosen());
        timeline.setPrefWidth(500);
        timeline.valueProperty().addListener((o, a, b) -> {
            if (!timeline.isDisabled()) {
                LocalDateTime first = first();
                if (first != null) {
                    instant.setText(b.doubleValue() >= timeline.getMax() ? ""
                            : TIME.format(first.plusSeconds(b.longValue())));
                }
            }
        });
        instant.setPromptText(I18n.t("dbrestore.latest"));
        instant.textProperty().addListener((o, a, b) -> recompute());
        mark.setOnAction(e -> recompute());
        mode.getItems().setAll(Mode.values());
        mode.setConverter(converter(m -> {
            String key = "dbrestore.mode." + m.name();
            return I18n.t(key);
        }));
        mode.setValue(Mode.NEW);
        mode.setOnAction(e -> recompute());
        finish.getItems().setAll(RestoreDialect.Finish.values());
        finish.setConverter(converter(f -> {
            String key = "dbrestore.finish." + f.name();
            return I18n.t(key);
        }));
        finish.setValue(RestoreDialect.Finish.RECOVERY);
        name.textProperty().addListener((o, a, b) -> recompute());
        prepare.setOnAction(e -> prepare());
        Button recover = new Button(I18n.t("dbrestore.recover"));
        recover.setDisable(profile.readOnly());
        recover.setOnAction(e -> run(I18n.t("dbrestore.recover"), null,
                () -> statements(List.of(dialect.recover(name.getText().strip()))), name.getText().strip()));
        planText.setPrefRowCount(10);
        VBox.setVgrow(planText, Priority.ALWAYS);
        return pane(row(text("dbrestore.source"), source, text("dbrestore.mark"), mark),
                row(text("dbrestore.timeline"), timeline), row(text("dbrestore.instant"), instant),
                row(text("dbrestore.mode"), mode, text("dbrestore.newName"), name, text("dbrestore.finish"), finish),
                row(text("dbrestore.filegroups"), filegroups, text("dbrestore.pages"), pages),
                label(I18n.t("dbrestore.pagesUntested")), planText, row(prepare, recover));
    }

    private Node snapshotsPane() {
        createSnapshot.setOnAction(e -> snapshot());
        dropSnapshot.setOnAction(e -> {
            DatabaseSnapshot s = snapshots.getSelectionModel().getSelectedItem();
            if (s != null) {
                run(I18n.t("dbrestore.snapshot.drop"), null,
                        () -> statements(List.of(dialect.dropSnapshot(s.name()))), s.source());
            }
        });
        revertSnapshot.setOnAction(e -> revert());
        VBox.setVgrow(snapshots, Priority.ALWAYS);
        return pane(row(text("dbrestore.database"), snapshotOf, text("dbrestore.snapshotName"), snapshotName,
                createSnapshot), snapshots, row(dropSnapshot, revertSnapshot));
    }

    // Letture

    /** Le connessioni dove il server ha detto che il ripristino non c'è: la voce di menu non si ripropone. */
    private static final java.util.Set<String> UNAVAILABLE = new java.util.HashSet<>();

    static boolean unavailable(String profileId) {
        return UNAVAILABLE.contains(profileId);
    }

    /** I log mancanti già cercati nella storia, con ciò che si è trovato. */
    private final java.util.Map<String, String> found = new java.util.HashMap<>();

    /** Dice in quale file la storia del server tiene il log che manca. */
    private String missingFile(RestorePlan plan) {
        String database = source.getValue();
        String key = database + " " + plan.missingFrom();
        String known = found.get(key);
        if (known != null) {
            return known;
        }
        found.put(key, "");
        var from = plan.missingFrom();
        CompletableFuture<List<BackupSet>> history = app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().read((Connection c) -> dialect.history(c, database));
            } catch (deer.client.db.DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
        Fx.on(history, all -> {
            String files = all.stream()
                    .filter(b -> b.type() == BackupSet.Type.LOG && b.firstLsn().compareTo(from) <= 0
                            && b.lastLsn().compareTo(from) > 0)
                    .map(b -> String.join(", ", b.locations())).distinct()
                    .collect(java.util.stream.Collectors.joining("; "));
            found.put(key, "\n" + (files.isEmpty() ? I18n.t("dbrestore.missingNowhere")
                    : I18n.t("dbrestore.missingIn", files)));
            recompute();
        }, e -> { });
        return "";
    }

    private <T> void read(Read<T> work, Consumer<T> done) {
        status.setText(I18n.t("dbrestore.reading"));
        CompletableFuture<T> result = app.sessions().connect(profile)
                .thenCompose(s -> {
                    try {
                        return s.metadata().read((Connection c) -> work.on(c));
                    } catch (deer.client.db.DatabaseException e) {
                        return CompletableFuture.failedFuture(e);
                    }
                });
        Fx.on(result, value -> {
            status.setText("");
            done.accept(value);
        }, e -> status.setText(Fx.message(e)));
    }

    private interface Read<T> {
        T on(Connection connection) throws SQLException;
    }

    private record Opened(String unavailable, RestoreServer server, List<DatabaseSnapshot> snapshots) {}

    private void refresh() {
        read(c -> {
            var no = dialect.unavailable(c);
            if (no.isPresent()) {
                return new Opened(deer.client.app.ExplanationTexts.text(no.get()), null, List.of());
            }
            RestoreServer s = dialect.server(c);
            return new Opened(null, s, s.snapshots() ? dialect.snapshots(c) : List.of());
        }, o -> {
            if (o.unavailable() != null) {
                UNAVAILABLE.add(profile.id());
                status.setText(o.unavailable());
                stage.getScene().getRoot().lookupAll(".tab-pane").forEach(n -> n.setDisable(true));
                return;
            }
            serverRead(o.server());
            snapshots.getItems().setAll(o.snapshots());
        });
    }

    private void serverRead(RestoreServer s) {
        server = s;
        List<String> names = s.databases().stream().map(RestoreServer.Database::name).toList();
        String wanted = historyOf.getValue();
        historyOf.getItems().setAll(names);
        historyOf.setValue(wanted);
        String photo = snapshotOf.getValue();
        snapshotOf.getItems().setAll(names);
        snapshotOf.setValue(photo);
        boolean can = s.snapshots() && !profile.readOnly();
        createSnapshot.setDisable(!can);
        dropSnapshot.setDisable(!can);
        revertSnapshot.setDisable(!can || protectedHere());
        if (!s.snapshots()) {
            status.setText(I18n.t("dbrestore.snapshot.unsupported"));
        }
        recompute();
    }

    private void readHistory() {
        String database = historyOf.getValue();
        if (database == null) {
            return;
        }
        read(c -> new History(dialect.history(c, database), dialect.marks(c, database)), h -> {
            marks = h.marks();
            setSets(h.sets());
            if (h.sets().isEmpty()) {
                status.setText(I18n.t("dbrestore.noHistory"));
            }
        });
    }

    private record History(List<BackupSet> sets, List<LogMark> marks) {}

    private void readFile() {
        String path = location.getText().strip();
        if (path.isEmpty()) {
            return;
        }
        String cred = credential.getText();
        read(c -> dialect.read(c, path, cred), found -> {
            List<BackupSet> all = new ArrayList<>(sets);
            all.removeIf(found::contains);
            all.addAll(found);
            setSets(all);
        });
    }

    private void setSets(List<BackupSet> all) {
        sets.clear();
        sets.addAll(all);
        table.getItems().setAll(all);
        List<String> names = all.stream().map(BackupSet::database).distinct().toList();
        String wanted = source.getValue();
        source.getItems().setAll(names);
        source.setValue(wanted != null && names.contains(wanted) ? wanted : names.isEmpty() ? null : names.getFirst());
        sourceChosen();
    }

    // Piano

    private void sourceChosen() {
        String database = source.getValue();
        if (database != null && mode.getValue() == Mode.NEW && (name.getText().isBlank()
                || name.getText().endsWith("_restore"))) {
            name.setText(database + "_restore");
        }
        mark.getItems().setAll(marks);
        mark.getItems().addFirst(null);
        timeline.setDisable(true);
        LocalDateTime first = first();
        LocalDateTime last = of(database).stream().map(BackupSet::finish).max(LocalDateTime::compareTo)
                .orElse(null);
        if (first != null && last != null) {
            timeline.setMax(Math.max(1, Duration.between(first, last).toSeconds()));
            timeline.setValue(timeline.getMax());
            timeline.setDisable(false);
        }
        recompute();
    }

    private List<BackupSet> of(String database) {
        return sets.stream().filter(s -> s.database().equals(database) && s.finish() != null).toList();
    }

    private LocalDateTime first() {
        return of(source.getValue()).stream().filter(s -> s.type() == BackupSet.Type.FULL).map(BackupSet::finish)
                .min(LocalDateTime::compareTo).orElse(null);
    }

    private RestoreTarget target() {
        if (mark.getValue() != null) {
            return RestoreTarget.at(mark.getValue());
        }
        String text = instant.getText().strip();
        return text.isEmpty() ? RestoreTarget.LATEST
                : RestoreTarget.at(LocalDateTime.parse(text.replace(' ', 'T')));
    }

    private RestorePlan plan() {
        List<BackupSet> all = of(source.getValue());
        if (mode.getValue() != Mode.CONTINUE) {
            return RestorePlanner.plan(all, target());
        }
        RestoreServer.Database db = server == null ? null : server.database(name.getText().strip());
        if (db == null || !db.waiting() || db.restoredLsn() == null) {
            return null;
        }
        return RestorePlanner.resume(all, db.restoredLsn(), db.restoredFork(), db.restoredUpTo(), target());
    }

    private void recompute() {
        boolean parts = mode.getValue() == Mode.PARTS;
        filegroups.setDisable(!parts);
        pages.setDisable(!parts);
        finish.setDisable(parts);
        String problem = null;
        RestorePlan plan = null;
        try {
            if (source.getValue() != null) {
                plan = plan();
                if (plan == null) {
                    problem = I18n.t("dbrestore.notWaiting");
                }
            }
        } catch (DateTimeParseException e) {
            problem = I18n.t("dbrestore.badInstant");
        }
        if (problem == null && protectedHere() && (mode.getValue() == Mode.OVERWRITE || parts)) {
            problem = I18n.t("dbrestore.prodOff");
        }
        planText.setText((problem == null ? "" : problem + "\n") + (plan == null ? "" : describe(plan)));
        prepare.setDisable(problem != null || plan == null || !plan.complete() || server == null
                || profile.readOnly());
    }

    private String describe(RestorePlan plan) {
        StringBuilder out = new StringBuilder(switch (plan.problem()) {
            case NONE -> I18n.t("dbrestore.chainOk", time(plan.reachable()));
            case NO_FULL -> I18n.t("dbrestore.noFull");
            case BEYOND_LAST_BACKUP -> I18n.t("dbrestore.beyond", time(plan.reachable()));
            case MISSING_LOG -> I18n.t("dbrestore.missingLog", plan.missingFrom().toPlainString(),
                    plan.missingTo().toPlainString(), time(plan.nextStart()), time(plan.reachable()));
        });
        if (plan.problem() == RestorePlan.Problem.MISSING_LOG) {
            out.append(missingFile(plan));
        }
        for (BackupSet s : plan.steps()) {
            out.append('\n').append(typeName(s.type())).append(" · ").append(time(s.finish())).append(" · ")
                    .append(String.join(", ", s.locations()));
        }
        return out.toString();
    }

    private record Prepared(RestoreServer server, List<BackupFileInfo> files, List<String> sessions) {}

    /** Rilegge il server e i file del completo, poi apre l'anteprima. */
    private void prepare() {
        RestorePlan plan = plan();
        String database = name.getText().strip();
        Mode chosen = mode.getValue();
        if (plan == null || !plan.complete() || database.isEmpty()) {
            return;
        }
        String cred = credential.getText();
        BackupSet full = chosen == Mode.NEW || chosen == Mode.OVERWRITE ? plan.steps().getFirst() : null;
        read(c -> new Prepared(dialect.server(c), full == null ? List.of() : dialect.files(c, full, cred),
                dialect.sessions(c, database)), p -> open(plan, database, chosen, p, cred));
    }

    private void open(RestorePlan plan, String database, Mode chosen, Prepared p, String cred) {
        server = p.server();
        RestoreServer.Database existing = server.database(database);
        if (chosen == Mode.NEW && existing != null) {
            status.setText(I18n.t("dbrestore.exists", database));
            return;
        }
        if ((chosen == Mode.OVERWRITE || chosen == Mode.PARTS) && existing == null) {
            status.setText(I18n.t("dbrestore.absent", database));
            return;
        }
        List<BackupFileInfo> files = chosen == Mode.NEW ? dialect.relocate(p.files(), database, server) : List.of();
        long needed = p.files().stream().mapToLong(BackupFileInfo::size).sum();
        if (chosen == Mode.NEW && server.freeBytes().isPresent() && needed > server.freeBytes().getAsLong()) {
            status.setText(I18n.t("dbrestore.noSpace", size(needed), size(server.freeBytes().getAsLong())));
            return;
        }
        String space = chosen != Mode.NEW ? "" : server.freeBytes().isPresent()
                ? I18n.t("dbrestore.space", size(needed), size(server.freeBytes().getAsLong()))
                : I18n.t("dbrestore.spaceUnknown", size(needed));
        boolean destructive = chosen == Mode.OVERWRITE || chosen == Mode.PARTS;
        String tailPath = destructive && existing != null && existing.tailPossible()
                ? server.backupDirectory() + (server.backupDirectory().contains("\\") ? "\\" : "/")
                        + database.replaceAll("[\\\\/:*?\"<>|]", "_") + "_tail_"
                        + DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").format(server.now()) + ".trn"
                : null;
        if (chosen == Mode.PARTS && tailPath == null) {
            status.setText(I18n.t("dbrestore.noTail"));
            return;
        }
        RestoreDialect.Finish end = finish.getValue();
        List<String> groups = split(filegroups.getText());
        List<String> damaged = split(pages.getText());
        var target = database;
        java.util.function.Supplier<List<AdminStatement>> make = () -> statements(chosen == Mode.PARTS
                ? dialect.restorePart(plan, target, groups, damaged, tailPath, cred)
                : dialect.restore(plan, new RestoreDialect.Options(target, files, end, chosen == Mode.OVERWRITE,
                        tailPath), server, cred));
        String warning = destructive
                ? I18n.t("dbrestore.lost", time(plan.reachable()), time(server.now())) + "\n" + sessionsText(p.sessions())
                : space;
        run(I18n.t("dbrestore.prepare"), destructive ? new Typed(database, warning) : new Typed(null, warning), make,
                database);
    }

    /** L'avviso di un'azione e, se distrugge qualcosa, il nome da riscrivere. */
    private record Typed(String database, String warning) {}

    private void snapshot() {
        String database = snapshotOf.getValue();
        String photo = snapshotName.getText().strip();
        if (database == null || photo.isEmpty()) {
            return;
        }
        read(c -> new Prepared(dialect.server(c), dialect.databaseFiles(c, database), List.of()), p -> run(
                I18n.t("dbrestore.snapshot.create"), null,
                () -> statements(List.of(dialect.createSnapshot(database, photo, p.files(), p.server()))), database));
    }

    private void revert() {
        DatabaseSnapshot chosen = snapshots.getSelectionModel().getSelectedItem();
        if (chosen == null || protectedHere()) {
            return;
        }
        read(c -> new Prepared(dialect.server(c), List.of(), dialect.sessions(c, chosen.source())), p -> {
            List<String> others = snapshots.getItems().stream()
                    .filter(s -> s.source().equals(chosen.source()) && !s.name().equals(chosen.name()))
                    .map(DatabaseSnapshot::name).toList();
            if (!others.isEmpty()) {
                status.setText(I18n.t("dbrestore.snapshot.others", String.join(", ", others)));
                return;
            }
            String warning = I18n.t("dbrestore.lost", time(chosen.created()), time(p.server().now())) + "\n"
                    + sessionsText(p.sessions());
            RestoreServer.Database source = p.server().database(chosen.source());
            if (source != null && !"SIMPLE".equals(source.recoveryModel())) {
                warning += "\n" + I18n.t("dbrestore.snapshot.chain");
            }
            String shown = warning;
            run(I18n.t("dbrestore.snapshot.revert"), new Typed(chosen.source(), shown),
                    () -> statements(dialect.revertSnapshot(chosen.source(), chosen.name())), chosen.source());
        });
    }

    private void run(String title, Typed typed, java.util.function.Supplier<List<AdminStatement>> statements,
            String database) {
        if (profile.readOnly() || database.isEmpty()) {
            return;
        }
        VBox form = null;
        TextField confirm = new TextField();
        java.util.function.Supplier<List<AdminStatement>> guarded = statements;
        if (typed != null) {
            form = new VBox(6, label(typed.warning()));
            if (typed.database() != null) {
                A11y.name(confirm, I18n.t("dbrestore.typeName", typed.database()));
                form.getChildren().addAll(label(I18n.t("dbrestore.typeName", typed.database())), confirm);
                guarded = () -> {
                    if (!confirm.getText().equals(typed.database())) {
                        throw new IllegalArgumentException(I18n.t("dbrestore.typeName", typed.database()));
                    }
                    return statements.get();
                };
            }
        }
        AdminRunDialog dialog = AdminRunDialog.show(app, profile, new AdminRunDialog.Request(title, database, form,
                guarded, List.of(confirm.textProperty())), openInEditor, null);
        dialog.finished().whenComplete((n, e) -> javafx.application.Platform.runLater(() -> {
            if (e == null) {
                refresh();
            } else {
                interrupted(database);
            }
        }));
    }

    /** Dopo un errore dice in che stato è il database e che cosa fare. */
    private void interrupted(String database) {
        read(dialect::server, s -> {
            serverRead(s);
            RestoreServer.Database db = s.database(database);
            status.setText(db == null ? I18n.t("dbrestore.after.absent", database)
                    : db.waiting() ? I18n.t("dbrestore.after.waiting", database)
                            : I18n.t("dbrestore.after.state", database, db.state()));
        });
    }

    // Aiuti

    private static List<AdminStatement> statements(List<String> sql) {
        List<String> all = new ArrayList<>();
        // Non si ripristina il database a cui si è collegati.
        all.add("USE [master]");
        all.addAll(sql);
        return AdminStatement.of(all);
    }

    private boolean protectedHere() {
        return profile.environment() == Environment.PROD;
    }

    private static String sessionsText(List<String> sessions) {
        return I18n.t("dbrestore.sessions", sessions.size()) + "\n" + String.join("\n", sessions);
    }

    private static List<String> split(String text) {
        return java.util.Arrays.stream(text.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    private static String typeName(BackupSet.Type type) {
        String key = "dbrestore.type." + type.name();
        return I18n.t(key);
    }

    private static String time(LocalDateTime t) {
        return t == null ? "" : TIME.format(t);
    }

    private static String size(long bytes) {
        return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1_048_576.0);
    }

    private void column(String key, Function<BackupSet, String> value, double width) {
        TableColumn<BackupSet, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(x -> new SimpleStringProperty(value.apply(x.getValue())));
        c.setPrefWidth(width);
        table.getColumns().add(c);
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

    private static <T extends Node> T named(T node, String key) {
        return A11y.name(node, I18n.t(key));
    }

    private static TextArea area(String key) {
        TextArea a = named(new TextArea(), key);
        a.setEditable(false);
        a.getStyleClass().add("mono");
        return a;
    }

    private static Label label(String text) {
        Label l = new Label(text);
        l.setWrapText(true);
        return l;
    }

    private static Label text(String key) {
        return new Label(I18n.t(key));
    }

    private static FlowPane row(Node... nodes) {
        FlowPane p = new FlowPane(8, 6, nodes);
        p.setRowValignment(javafx.geometry.VPos.CENTER);
        return p;
    }

    private static VBox pane(Node... nodes) {
        VBox box = new VBox(8, nodes);
        box.setPadding(new Insets(10, 0, 0, 0));
        return box;
    }

    private static Tab tab(String key, Node content) {
        Tab t = new Tab(I18n.t(key), content);
        t.setClosable(false);
        return t;
    }
}
