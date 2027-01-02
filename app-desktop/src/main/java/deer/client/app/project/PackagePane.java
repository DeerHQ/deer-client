package deer.client.app.project;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.readonly.ReadOnlyNotice;
import deer.client.app.shell.FileDialogs;
import deer.client.app.tools.AdminGuard;
import deer.client.connections.NetworkProfileStore;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.ProjectPackages;
import deer.client.db.ProjectPackages.Action;
import deer.client.db.ProjectPackages.Request;
import deer.client.engine.project.DeployReport;
import deer.client.engine.project.Sensitive;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.util.StringConverter;

/** I pacchetti: estrarre, esportare, importare, confrontare e pubblicare. */
final class PackagePane {
    private enum Task { EXTRACT, EXPORT, IMPORT, COMPARE, PUBLISH }

    /** Ciò che una pubblicazione farebbe: lo script, le modifiche e i rischi. */
    private record Plan(String script, DeployReport report) {}

    /** I campi com'erano quando è stato chiesto il piano. */
    private record Inputs(Path source, String database, Path publishProfile, Map<String, String> variables,
            List<String> hidden) {}

    private final AppContext app;
    private final ConnectionProfile profile;
    private final DatabasePlugin plugin;
    private final ProjectPackages packages;
    private final ComboBox<Task> task = new ComboBox<>();
    private final TextField source = new TextField();
    private final TextField other = new TextField();
    private final TextField database = new TextField();
    private final TextField publishProfile = new TextField();
    private final TextArea variables = new TextArea();
    private final TextArea output = new TextArea();
    private final CheckBox dataLoss = new CheckBox(I18n.t("proj.dataLoss"));
    private final CheckBox databaseFirst = new CheckBox(I18n.t("proj.databaseIsSource"));
    private final Button run = new Button(I18n.t("proj.run"));
    private final Button apply = new Button(I18n.t("proj.apply"));
    private final Label status = new Label();
    private final ProjectTools tools;
    private Plan plan;

    PackagePane(AppContext app, ConnectionProfile profile, DatabasePlugin plugin, ProjectPackages packages) {
        this.app = app;
        this.profile = profile;
        this.plugin = plugin;
        this.packages = packages;
        this.tools = new ProjectTools(app, output);
    }

    void close() {
        tools.close();
    }

    Node node() {
        if (packages == null) {
            Label none = new Label(I18n.t("proj.noPackages"));
            none.setWrapText(true);
            none.setPadding(new Insets(12));
            return none;
        }
        task.getItems().setAll(Task.values());
        task.setValue(Task.EXTRACT);
        task.setConverter(new StringConverter<>() {
            @Override
            public String toString(Task t) {
                String key = t == null ? null : "proj.task." + t.name();
                return key == null ? "" : I18n.t(key);
            }

            @Override
            public Task fromString(String s) {
                return null;
            }
        });
        database.setText(profile == null ? "" : profile.database());
        variables.setPrefRowCount(3);
        variables.setPromptText(I18n.t("proj.variablesHint"));
        other.setPromptText(I18n.t("proj.otherHint"));
        output.setEditable(false);
        output.getStyleClass().add("tool-output");
        output.setAccessibleText(I18n.t("proj.output"));
        status.setWrapText(true);
        status.getStyleClass().add("tool-status");
        GridPane form = new GridPane();
        form.setHgap(8);
        form.setVgap(6);
        form.addRow(0, label("proj.task", task), task);
        form.addRow(1, label("proj.package", source), chooser(source, false));
        form.addRow(2, label("proj.other", other), chooser(other, false));
        form.addRow(3, label("proj.database", database), database);
        form.addRow(4, label("proj.publishProfile", publishProfile), chooser(publishProfile, true));
        form.addRow(5, label("proj.variables", variables), variables);
        run.setOnAction(e -> start());
        apply.setOnAction(e -> publish());
        Button cancel = new Button(I18n.t("export.cancel"));
        cancel.setOnAction(e -> tools.cancel());
        task.valueProperty().addListener((o, old, t) -> changed());
        for (TextField field : List.of(source, other, database, publishProfile)) {
            field.textProperty().addListener((o, old, t) -> changed());
        }
        variables.textProperty().addListener((o, old, t) -> changed());
        changed();
        for (TextField field : List.of(other)) {
            field.textProperty().addListener((o, old, t) -> databaseFirst.setDisable(
                    task.getValue() != Task.COMPARE || !t.isBlank()));
        }
        task.valueProperty().addListener((o, old, t) -> databaseFirst.setDisable(
                t != Task.COMPARE || !other.getText().isBlank()));
        databaseFirst.setDisable(true);
        VBox box = new VBox(8, form, databaseFirst, dataLoss, new HBox(6, run, apply, cancel), output, status);
        VBox.setVgrow(output, Priority.ALWAYS);
        box.setPadding(new Insets(10));
        return box;
    }

    private static Label label(String key, Node field) {
        Label label = new Label(I18n.t(key));
        label.setLabelFor(field);
        return label;
    }

    private Node chooser(TextField field, boolean profileFile) {
        Button choose = new Button(I18n.t("conn.browse"));
        choose.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            boolean saving = field == source && (task.getValue() == Task.EXTRACT || task.getValue() == Task.EXPORT);
            if (profileFile) {
                chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("publish.xml", "*.publish.xml"));
            }
            File f = saving ? FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, choose.getScene().getWindow())
                    : FileDialogs.open(FileDialogs.Kind.IMPORT, chooser, choose.getScene().getWindow());
            if (f != null) {
                field.setText(f.getAbsolutePath());
            }
        });
        HBox row = new HBox(6, field, choose);
        HBox.setHgrow(field, Priority.ALWAYS);
        GridPane.setHgrow(row, Priority.ALWAYS);
        return row;
    }

    /** Un campo cambiato rende vecchio il piano mostrato. */
    private void changed() {
        plan = null;
        apply.setDisable(true);
        dataLoss.setSelected(false);
        dataLoss.setDisable(true);
        Task t = task.getValue();
        other.setDisable(t != Task.COMPARE);
        publishProfile.setDisable(t != Task.PUBLISH);
        variables.setDisable(t != Task.PUBLISH);
    }

    private void start() {
        Task t = task.getValue();
        String typed = source.getText().strip();
        if (typed.isEmpty()) {
            status.setText(I18n.t("proj.noFile"));
            return;
        }
        boolean onDatabase = t != Task.COMPARE || other.getText().isBlank();
        if (onDatabase && (profile == null || database.getText().isBlank())) {
            status.setText(I18n.t("proj.noDatabase"));
            return;
        }
        if (t == Task.EXPORT && AdminGuard.refuseExport()) {
            return;
        }
        if ((t == Task.IMPORT || t == Task.PUBLISH) && readOnly()) {
            return;
        }
        changed();
        output.clear();
        switch (t) {
            case EXTRACT, EXPORT -> transfer(t == Task.EXTRACT ? Action.EXTRACT : Action.EXPORT, true);
            case IMPORT -> {
                if (confirmChange()) {
                    transfer(Action.IMPORT, false);
                }
            }
            case COMPARE -> compare(onDatabase);
            case PUBLISH -> plan();
        }
    }

    private boolean readOnly() {
        if (app.policy().apply(profile).readOnly()) {
            ReadOnlyNotice.show("ddl");
            return true;
        }
        return ReadOnlyNotice.blocked("ddl");
    }

    private boolean confirmChange() {
        return !profile.environment().isProtected() && !AdminGuard.policy().forceConfirmations()
                || Fx.confirm(I18n.t("proj.title"), I18n.t("proj.protected", profile.name(),
                        profile.environment().name(), database.getText().strip()));
    }

    /** Gli argomenti per il database; se non c'è un modo sicuro di accedere l'operazione non parte. */
    private List<String> connection(boolean from, String name) throws IOException {
        NetworkProfileStore.Resolved resolved = app.networkProfiles().resolve(profile);
        ConnectionProfile effective = resolved.profile();
        if (effective.options().ssh().enabled() || effective.options().proxy().enabled()) {
            throw new IOException(I18n.t("proj.noTunnel"));
        }
        return packages.connectionArguments(effective, from, name)
                .orElseThrow(() -> new IOException(I18n.t("proj.unsafeLogin", packages.packageProgram())));
    }

    private CompletableFuture<Void> tool(Request request, List<String> hidden) {
        return tools.run(packages.packageProgram(), packages.arguments(request), hidden);
    }

    private void busy() {
        run.setDisable(true);
        status.setText(I18n.t("proj.working"));
    }

    private void done(String message) {
        run.setDisable(false);
        status.setText(message);
    }

    private void failed(Throwable error) {
        run.setDisable(false);
        ProjectTools.failed(status::setText, error);
    }

    private void transfer(Action action, boolean from) {
        Path file = Path.of(source.getText().strip());
        List<String> connection;
        try {
            connection = connection(from, database.getText().strip());
        } catch (IOException e) {
            failed(e);
            return;
        }
        busy();
        Fx.on(tool(new Request(action, file, connection, null, null, Map.of(), false), List.of()), x -> {
            if (!from) {
                app.sessions().metadataCache(profile.id()).invalidate();
            }
            done(I18n.t("proj.done"));
        }, this::failed);
    }

    /** Il pacchetto di un campo: un progetto si costruisce prima, con conferma. */
    private CompletableFuture<Path> packageOf(Path file) {
        if (!file.toString().endsWith(".sqlproj")) {
            return CompletableFuture.completedFuture(file);
        }
        CompletableFuture<Path> out = new CompletableFuture<>();
        Fx.later(() -> {
            if (!ProjectTools.confirmBuild(packages, file)) {
                out.completeExceptionally(new java.util.concurrent.CancellationException());
                return;
            }
            tools.build(packages, file).whenComplete((built, e) -> {
                if (e != null) {
                    out.completeExceptionally(e);
                } else {
                    out.complete(built);
                }
            });
        });
        return out;
    }

    private void compare(boolean onDatabase) {
        Path left = Path.of(source.getText().strip());
        String name = database.getText().isBlank() ? "database" : database.getText().strip();
        String right = other.getText().strip();
        List<String> connection;
        try {
            connection = onDatabase ? connection(databaseFirst.isSelected(), name) : null;
        } catch (IOException e) {
            failed(e);
            return;
        }
        busy();
        boolean reversed = onDatabase && databaseFirst.isSelected();
        CompletableFuture<DeployReport> compared = reversed
                ? packageOf(left).thenCompose(to -> extracted(connection, packages.fileTarget(to, name)))
                : packageOf(left).thenCompose(from -> (onDatabase ? CompletableFuture.completedFuture(connection)
                        : packageOf(Path.of(right)).thenApply(to -> packages.fileTarget(to, name)))
                        .thenCompose(target -> report(from, target, null, Map.of(), List.of())));
        Fx.on(compared, report -> {
                    show(report);
                    done(report.operations().isEmpty() ? I18n.t("proj.same")
                            : I18n.t("proj.compared", report.operations().size()));
                }, this::failed);
    }

    /** Il database come origine: la sua struttura si estrae in un pacchetto temporaneo e poi si confronta. */
    private CompletableFuture<DeployReport> extracted(List<String> connection, List<String> target) {
        return app.inBackground(PackagePane::temporary).thenCompose(dir -> {
            Path file = dir.resolve("database." + packages.packageExtensions().getFirst());
            CompletableFuture<Void> ran = new CompletableFuture<>();
            Fx.later(() -> tool(new Request(Action.EXTRACT, file, connection, null, null, Map.of(), false), List.of())
                    .whenComplete((x, e) -> complete(ran, e)));
            return ran.thenCompose(x -> report(file, target, null, Map.of(), List.of()))
                    .whenCompleteAsync((r, e) -> delete(dir));
        });
    }

    private static Path temporary() {
        try {
            return Files.createTempDirectory("deer-client-pkg-");
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static void delete(Path directory) {
        try (var files = Files.list(directory)) {
            files.forEach(f -> f.toFile().delete());
        } catch (IOException e) {
            // Resta nella cartella temporanea, che legge solo l'utente.
        }
        directory.toFile().delete();
    }

    private CompletableFuture<DeployReport> report(Path from, List<String> target, Path publish,
            Map<String, String> values, List<String> hidden) {
        return app.inBackground(PackagePane::temporary).thenCompose(dir -> {
            Path xml = dir.resolve("report.xml");
            CompletableFuture<Void> ran = new CompletableFuture<>();
            Fx.later(() -> tool(new Request(Action.REPORT, from, target, xml, publish, values, false), hidden)
                    .whenComplete((x, e) -> complete(ran, e)));
            return ran.thenCompose(x -> app.inBackground(() -> DeployReport.read(xml)))
                    .whenCompleteAsync((r, e) -> delete(dir));
        });
    }

    private static void complete(CompletableFuture<Void> future, Throwable error) {
        if (error != null) {
            future.completeExceptionally(error);
        } else {
            future.complete(null);
        }
    }

    private CompletableFuture<Plan> planOf(Inputs in, List<String> target) {
        return report(in.source(), target, in.publishProfile(), in.variables(), in.hidden()).thenCompose(report ->
                app.inBackground(PackagePane::temporary).thenCompose(dir -> {
                    Path sql = dir.resolve("publish.sql");
                    CompletableFuture<Void> ran = new CompletableFuture<>();
                    Fx.later(() -> tool(new Request(Action.SCRIPT, in.source(), target, sql, in.publishProfile(),
                            in.variables(), false), in.hidden()).whenComplete((x, e) -> complete(ran, e)));
                    return ran.thenCompose(x -> app.inBackground(() -> new Plan(Files.readString(sql), report)))
                            .whenCompleteAsync((p, e) -> delete(dir));
                }));
    }

    /** Legge variabili e profilo; un segreto scritto qui finirebbe negli argomenti, e si rifiuta. */
    private CompletableFuture<Inputs> inputs(Path file) {
        Map<String, String> values = new LinkedHashMap<>();
        for (String line : variables.getText().split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            int eq = line.indexOf('=');
            String name = eq < 0 ? line.strip() : line.substring(0, eq).strip();
            if (eq < 1 || Sensitive.name(name)) {
                return CompletableFuture.failedFuture(new IOException(I18n.t("proj.badVariable", name)));
            }
            values.put(name, line.substring(eq + 1).strip());
        }
        String typed = publishProfile.getText().strip();
        String target = database.getText().strip();
        Path publish = typed.isEmpty() ? null : Path.of(typed);
        return app.inBackground(() -> new Inputs(file, target, publish, values,
                publish == null ? new ArrayList<>() : Sensitive.values(publish)));
    }

    private void plan() {
        Path typed = Path.of(source.getText().strip());
        List<String> connection;
        try {
            connection = connection(false, database.getText().strip());
        } catch (IOException e) {
            failed(e);
            return;
        }
        busy();
        Fx.on(packageOf(typed).thenCompose(file -> {
            CompletableFuture<Inputs> in = new CompletableFuture<>();
            Fx.later(() -> inputs(file).whenComplete((v, e) -> {
                if (e != null) {
                    in.completeExceptionally(e);
                } else {
                    in.complete(v);
                }
            }));
            return in;
        }).thenCompose(in -> planOf(in, connection)), found -> {
            shown(found);
            done(I18n.t("proj.review"));
        }, this::failed);
    }

    private void show(DeployReport report) {
        tools.append("\n== " + I18n.t("proj.risks") + " ==");
        report.risks().forEach(tools::append);
        tools.append("\n== " + I18n.t("proj.changes") + " ==");
        report.operations().forEach(tools::append);
    }

    private void shown(Plan found) {
        output.clear();
        show(found.report());
        tools.append("\n== " + I18n.t("proj.script") + " ==");
        tools.append(Sensitive.mask(found.script(), List.of()));
        output.positionCaret(0);
        plan = found;
        apply.setDisable(false);
        dataLoss.setSelected(false);
        dataLoss.setDisable(found.report().risks().isEmpty());
    }

    /** Ricalcola lo script: se è cambiato lo rimostra, altrimenti chiede conferma e pubblica. */
    private void publish() {
        Plan seen = plan;
        if (seen == null || readOnly()) {
            return;
        }
        if (!seen.report().risks().isEmpty() && !dataLoss.isSelected()) {
            status.setText(I18n.t("proj.stopped", String.join("\n", seen.report().risks())));
            return;
        }
        boolean allow = dataLoss.isSelected();
        Path typed = Path.of(source.getText().strip());
        List<String> connection;
        try {
            connection = connection(false, database.getText().strip());
        } catch (IOException e) {
            failed(e);
            return;
        }
        busy();
        apply.setDisable(true);
        Fx.on(packageOf(typed).thenCompose(file -> {
            CompletableFuture<Inputs> in = new CompletableFuture<>();
            Fx.later(() -> inputs(file).whenComplete((v, e) -> {
                if (e != null) {
                    in.completeExceptionally(e);
                } else {
                    in.complete(v);
                }
            }));
            return in;
        }).thenCompose(in -> planOf(in, connection).thenApply(now -> Map.entry(in, now))), result -> {
            Inputs in = result.getKey();
            Plan now = result.getValue();
            if (!DeployReport.sameScript(seen.script(), now.script())) {
                shown(now);
                done(I18n.t("proj.changed"));
                return;
            }
            if (!Fx.confirm(I18n.t("proj.title"), I18n.t("proj.publishConfirm", in.database(), profile.name()))
                    || !confirmChange()) {
                shown(now);
                done("");
                return;
            }
            status.setText(I18n.t("proj.working"));
            Fx.on(tool(new Request(Action.PUBLISH, in.source(), connection, null, in.publishProfile(),
                    in.variables(), allow), in.hidden()), x -> {
                        app.sessions().metadataCache(profile.id()).invalidate();
                        plan = null;
                        done(I18n.t("proj.done"));
                    }, this::failed);
        }, this::failed);
    }
}
