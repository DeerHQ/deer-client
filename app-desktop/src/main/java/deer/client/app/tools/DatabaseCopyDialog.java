package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.transfer.ChangedValues;
import deer.client.app.transfer.CopyTableDialog;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseCopy;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.SqlComment;
import deer.client.db.admin.AdminStatement;
import deer.client.db.jobs.ServerJob;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.SchemaScript;
import deer.client.engine.ScriptClauses;
import deer.client.engine.ScriptRunner;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * La copia di un database su un altro server dello stesso motore: prima si mostra tutto lo script, poi, su
 * conferma, si creano accessi, utenti e oggetti, si copiano i dati e per ultimi trigger e job. L'origine si
 * legge soltanto; un oggetto che nella destinazione c'è già non si tocca, e non riceve dati.
 */
final class DatabaseCopyDialog {

    private record What(boolean data, boolean users, boolean accounts, boolean jobs) {}

    /** Un oggetto da creare; {@code table} solo per le tabelle, che poi ricevono i dati. */
    private record Create(String name, MetaNode table, List<String> statements) {}

    private record Plan(ConnectionProfile target, List<AdminStatement> before, List<Create> objects,
            List<AdminStatement> after, List<MetaNode> tables, List<String> notes) {}

    private final AppContext app;
    private final ConnectionProfile source;
    private final String database;
    private final List<SchemaScript.Place> places;
    private final ComboBox<ConnectionProfile> target = new ComboBox<>();
    private final CheckBox data = new CheckBox(I18n.t("dbcopy.data"));
    private final CheckBox users = new CheckBox(I18n.t("dbcopy.users"));
    private final CheckBox accounts = new CheckBox(I18n.t("dbcopy.accounts"));
    private final CheckBox jobs = new CheckBox(I18n.t("dbcopy.jobs"));
    private final Button preview = new Button(I18n.t("script.preview"));
    private final Button run = new Button(I18n.t("dbcopy.run"));
    private final TextArea summary = new TextArea();
    private final TextArea text = new TextArea();
    private final Label status = new Label();
    private Plan plan;

    private DatabaseCopyDialog(AppContext app, ConnectionProfile source, String database,
            List<SchemaScript.Place> places) {
        this.app = app;
        this.source = source;
        this.database = database;
        this.places = places;
    }

    static void show(AppContext app, ConnectionProfile source, String database, List<SchemaScript.Place> places) {
        DatabaseCopyDialog d = new DatabaseCopyDialog(app, source, database, places);
        Stage stage = ToolWindow.open(I18n.t("dbcopy.title", source.name()), d.build(), 760, 680);
        stage.requestFocus();
    }

    private VBox build() {
        target.getItems().setAll(app.sqlConnections().stream()
                .filter(p -> p.driverId().equals(source.driverId()) && !p.id().equals(source.id())).toList());
        target.setButtonCell(cell());
        target.setCellFactory(list -> cell());
        A11y.name(target, I18n.t("tools.copy.target"));
        data.setSelected(true);
        users.setSelected(true);
        for (var property : List.of(target.valueProperty(), data.selectedProperty(), users.selectedProperty(),
                accounts.selectedProperty(), jobs.selectedProperty())) {
            property.addListener(o -> forget());
        }
        summary.setEditable(false);
        summary.setWrapText(true);
        summary.setPrefRowCount(6);
        A11y.name(summary, I18n.t("script.summary"));
        text.setEditable(false);
        text.setStyle("-fx-font-family: monospace;");
        A11y.name(text, I18n.t("script.previewText"));
        VBox.setVgrow(text, Priority.ALWAYS);
        status.setWrapText(true);
        status.getStyleClass().add("tool-status");
        preview.setOnAction(e -> preview());
        run.setOnAction(e -> run());
        forget();
        Label targetLabel = new Label(I18n.t("tools.copy.target"));
        targetLabel.setLabelFor(target);
        VBox box = new VBox(10, new HBox(8, targetLabel, target), new HBox(12, data, users, accounts, jobs),
                new HBox(8, preview, run), status, summary, text);
        box.setPadding(new Insets(12));
        return box;
    }

    private static ListCell<ConnectionProfile> cell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(ConnectionProfile p, boolean empty) {
                super.updateItem(p, empty);
                setText(empty || p == null ? null : p.name());
            }
        };
    }

    private void forget() {
        plan = null;
        run.setDisable(true);
        summary.clear();
        text.clear();
    }

    private void preview() {
        forget();
        ConnectionProfile to = target.getValue();
        if (to == null) {
            status.setText(I18n.t("dbcopy.noTarget"));
            return;
        }
        What what = new What(data.isSelected(), users.isSelected(), accounts.isSelected(), jobs.isSelected());
        status.setText(I18n.t("doc.reading"));
        preview.setDisable(true);
        CompletableFuture<Plan> work = app.sessions().connect(source)
                .thenCombine(app.sessions().connect(to), List::of)
                .thenCompose(both -> {
                    DatabaseSession from = both.get(0);
                    DatabaseSession dest = both.get(1);
                    DatabasePlugin plugin = from.plugin();
                    DatabaseCopy copy = plugin.databaseCopy().orElseThrow();
                    List<SchemaScript.Place> there = places.stream()
                            .map(p -> new SchemaScript.Place(copy.targetCatalog(database), p.schema())).toList();
                    Set<MetaKind> kinds = new LinkedHashSet<>(SchemaScript.KINDS);
                    return dest.readAside(c -> {
                        Set<String> present = new java.util.HashSet<>();
                        SchemaScript.read(plugin, c, there, kinds, false).items()
                                .forEach(i -> present.add(key(i.node())));
                        Set<String> jobNames = new java.util.HashSet<>();
                        var server = plugin.admin().jobs();
                        if (what.jobs() && server.isPresent()) {
                            server.get().list(c).forEach(j -> jobNames.add(j.name()));
                        }
                        return List.of(present, jobNames);
                    }).thenCompose(found -> from.readAside(c -> compose(c, plugin, copy, to, what, found.get(0),
                            found.get(1))));
                });
        Fx.on(work, p -> {
            preview.setDisable(false);
            plan = p;
            run.setDisable(false);
            text.setText(script(p));
            summary.setText(String.join("\n", p.notes()));
            status.setText(I18n.t("script.ready", p.objects().size()));
        }, e -> {
            preview.setDisable(false);
            status.setText("✗ " + Fx.message(e));
        });
    }

    private static String key(MetaNode n) {
        return (n.kind() + " " + n.schema() + " " + n.name()).toLowerCase(Locale.ROOT);
    }

    private Plan compose(Connection c, DatabasePlugin plugin, DatabaseCopy copy, ConnectionProfile to, What what,
            Set<String> present, Set<String> presentJobs) throws SQLException {
        List<String> schemas = places.stream().map(SchemaScript.Place::schema).filter(Objects::nonNull).toList();
        List<String> notes = new ArrayList<>();
        List<AdminStatement> before = new ArrayList<>(AdminStatement.of(copy.prepare(database, schemas)));
        if (what.accounts()) {
            before.addAll(copy.accounts(c, database, schemas));
        }
        if (what.users()) {
            before.addAll(copy.users(c, database, schemas));
        }
        SchemaScript.Read read = SchemaScript.read(plugin, c, places, new LinkedHashSet<>(SchemaScript.KINDS), true);
        var ordered = SchemaScript.order(read.items());
        ordered.cycles().forEach(cycle -> notes.add(I18n.t("script.cycle", String.join(", ", cycle))));
        read.unreadGrants().forEach(n -> notes.add(I18n.t("script.unreadGrants", n)));
        List<Create> objects = new ArrayList<>();
        List<AdminStatement> after = new ArrayList<>();
        List<MetaNode> tables = new ArrayList<>();
        for (SchemaScript.Item item : ordered.items()) {
            String name = item.node().qualifiedName();
            if (!item.readable()) {
                notes.add(I18n.t("script.unreadable", name));
                continue;
            }
            if (present.contains(key(item.node()))) {
                notes.add(I18n.t("script.conflict", name));
                continue;
            }
            List<String> statements = new ArrayList<>();
            String whole = SchemaScript.closed(plugin, item.ddl())
                    + (item.grants().isEmpty() ? ""
                            : SchemaScript.closed(plugin, String.join("\n", item.grants())));
            for (String s : ScriptRunner.statements(whole, plugin.flavor())) {
                // I trigger si creano a dati copiati, per non farli scattare sulla copia.
                if (item.node().kind() == MetaKind.TRIGGER || ScriptClauses.isTrigger(s)) {
                    after.add(AdminStatement.of(s));
                } else if (SchemaScript.hasCode(s)) {
                    statements.add(s);
                }
            }
            MetaNode table = item.node().kind() == MetaKind.TABLE ? item.node() : null;
            objects.add(new Create(name, table, statements));
            if (what.data() && table != null) {
                tables.add(table);
            }
        }
        var server = plugin.admin().jobs();
        if (what.jobs() && server.isPresent()) {
            for (ServerJob job : server.get().list(c)) {
                String script = server.get().script(c, job);
                if (!copy.concerns(job, script, database, schemas)) {
                    continue;
                }
                if (presentJobs.contains(job.name())) {
                    notes.add(I18n.t("script.conflict", job.name()));
                    continue;
                }
                ScriptRunner.statements(script, plugin.flavor()).forEach(s -> after.add(AdminStatement.of(s)));
            }
        }
        if (before.stream().anyMatch(s -> s.sql().contains(DatabaseCopy.PLACEHOLDER))) {
            notes.add(I18n.t("dbcopy.placeholders"));
        }
        return new Plan(to, before, objects, after, tables, notes);
    }

    /** Tutto quello che si eseguirà, con le impronte coperte. */
    private static String script(Plan p) {
        StringBuilder out = new StringBuilder();
        p.before().forEach(s -> out.append(s.shown()).append('\n'));
        p.objects().forEach(o -> o.statements().forEach(s -> out.append(s).append('\n')));
        p.tables().forEach(t -> out.append(SqlComment.text(I18n.t("dbcopy.rows", t.qualifiedName()))).append('\n'));
        p.after().forEach(s -> out.append(s.shown()).append('\n'));
        return out.toString();
    }

    private void run() {
        Plan p = plan;
        if (p == null || deer.client.app.readonly.ReadOnlyNotice.blocked("transfer")) {
            return;
        }
        if (p.target().readOnly()) {
            status.setText(I18n.t("objects.readOnlyConnection"));
            return;
        }
        if (!Fx.confirm(I18n.t("dbcopy.run"), I18n.t("dbcopy.confirm", source.name(), p.target().name()))) {
            return;
        }
        if (!deer.client.app.admin.ProtectedRead.confirmLeaving(source)) {
            return;
        }
        run.setDisable(true);
        preview.setDisable(true);
        status.setText(I18n.t("script.writing"));
        TransferJobs transfer = new TransferJobs(ChangedValues.ask(app), CopyTableDialog.askImplicitCommit(app));
        String catalog = app.plugins().byId(source.driverId()).flatMap(DatabasePlugin::databaseCopy)
                .map(c -> c.targetCatalog(database)).orElse(null);
        List<String> failures = java.util.Collections.synchronizedList(new ArrayList<>());
        Set<String> notCreated = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
        CompletableFuture<Void> work = app.sessions().connect(source)
                .thenCombine(app.sessions().connect(p.target()), List::of)
                .thenCompose(both -> {
                    DatabaseSession from = both.get(0);
                    DatabaseSession to = both.get(1);
                    CompletableFuture<Void> chain = execute(to, p.before(), failures);
                    for (Create o : p.objects()) {
                        chain = chain.thenCompose(done -> execute(to, AdminStatement.of(o.statements()), failures))
                                .thenAccept(done -> {
                                    if (!o.statements().isEmpty() && failures.stream().anyMatch(
                                            f -> f.startsWith(o.statements().getFirst() + "\n"))) {
                                        notCreated.add(o.name());
                                    }
                                });
                    }
                    ExecutionOptions options = ExecutionOptions.DEFAULT.confirm();
                    for (MetaNode table : p.tables()) {
                        chain = chain.thenCompose(done -> notCreated.contains(table.qualifiedName())
                                ? CompletableFuture.completedFuture(null)
                                : transfer.copyTables(from, to, List.of(table), catalog, table.schema(), false, 500,
                                        options, n -> { })
                                        .<Void>handle((copied, e) -> {
                                            if (e != null) {
                                                failures.add(table.qualifiedName() + "\n" + Fx.message(e));
                                            }
                                            return null;
                                        }));
                    }
                    return chain.thenCompose(done -> execute(to, p.after(), failures));
                });
        Fx.on(work, done -> {
            preview.setDisable(false);
            List<String> lines = new ArrayList<>(p.notes());
            lines.addAll(failures);
            summary.setText(String.join("\n", lines));
            boolean pending = app.sessions().session(p.target().id()).filter(s -> s.transactionPending())
                    .isPresent();
            status.setText(I18n.t("dbcopy.done", failures.size(), transfer.rows())
                    + (pending ? " " + I18n.t("tools.copy.pending") : ""));
        }, e -> {
            preview.setDisable(false);
            status.setText("✗ " + Fx.message(e));
        });
    }

    /** Esegue le istruzioni senza fermarsi; i segreti non arrivano ai messaggi. */
    private static CompletableFuture<Void> execute(DatabaseSession session, List<AdminStatement> statements,
            List<String> failures) {
        List<String> sql = statements.stream().map(AdminStatement::sql).filter(SchemaScript::hasCode).toList();
        if (sql.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        return new ScriptRunner(session).run(sql, false, ExecutionOptions.DEFAULT.confirm(), step -> {
            if (!step.error().isEmpty()) {
                String what = step.sql();
                String why = step.error();
                for (AdminStatement s : statements) {
                    what = s.scrub(what);
                    why = s.scrub(why);
                }
                failures.add(what + "\n" + why);
            }
        }).thenApply(outcome -> null);
    }
}
