package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.admin.AdminRunDialog;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.admin.AdminStatement;
import deer.client.db.backup.DataPump;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

/** Data Pump e RMAN in una finestra: si sceglie l'operazione, si vede il testo, si esegue o si salva. */
public final class DataPumpDialog {
    /** Che cosa fare. */
    enum Operation { EXPORT, IMPORT, DDL, JOBS, RMAN_SCRIPT, RMAN_HISTORY }

    private DataPumpDialog() {}

    /** Apre la finestra, sull'importazione se {@code restore}. */
    public static AdminRunDialog show(AppContext app, ConnectionProfile profile, DataPump pump, boolean restore) {
        ComboBox<Operation> operation = choice("backup.pump.operation", "backup.pump.op.", Operation.values());
        ComboBox<DataPump.Scope> scope = choice("backup.pump.scope", "backup.pump.scope.", DataPump.Scope.values());
        ComboBox<DataPump.Content> content = choice("backup.pump.content", "backup.pump.content.",
                DataPump.Content.values());
        ComboBox<DataPump.TableAction> existing = choice("backup.pump.existing", "backup.pump.existing.",
                DataPump.TableAction.values());
        ComboBox<DataPump.JobAction> action = choice("backup.pump.action", "backup.pump.action.",
                DataPump.JobAction.values());
        ComboBox<DataPump.RmanTemplate> template = choice("backup.pump.template", "backup.pump.template.",
                DataPump.RmanTemplate.values());
        operation.setValue(restore ? Operation.IMPORT : Operation.EXPORT);
        ComboBox<String> directory = ServerBackupDialog.combo("backup.pump.directory");
        ComboBox<DataPump.Job> job = new ComboBox<>();
        A11y.name(job, I18n.t("backup.pump.job"));
        job.setPrefWidth(420);
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
        TextField file = field("backup.pump.file", "exp_" + stamp + ".dmp");
        TextField schema = field("backup.pump.schema", profile.user().toUpperCase(java.util.Locale.ROOT));
        TextField names = field("backup.pump.names", profile.user().toUpperCase(java.util.Locale.ROOT));
        TextField where = field("backup.pump.where", "");
        TextField fromSchema = field("backup.pump.fromSchema", "");
        TextField toSchema = field("backup.pump.toSchema", "");
        TextField fromSpace = field("backup.pump.fromTablespace", "");
        TextField toSpace = field("backup.pump.toTablespace", "");
        TextField tablespace = field("backup.pump.tablespace", "");
        Label information = new Label(I18n.t("backup.pump.onServer"));
        information.setWrapText(true);
        SimpleIntegerProperty loaded = new SimpleIntegerProperty();
        Map<String, DataPump.Access> access = new java.util.HashMap<>();
        List<String> existingTables = new java.util.ArrayList<>();
        String[] jobName = {""};

        GridPane form = new GridPane();
        form.setHgap(10);
        form.setVgap(6);
        Object[][] rows = {
            {"backup.pump.operation", operation, Operation.values()},
            {"backup.pump.directory", directory, new Operation[] {Operation.EXPORT, Operation.IMPORT, Operation.DDL}},
            {"backup.pump.file", file, new Operation[] {Operation.EXPORT, Operation.IMPORT, Operation.DDL}},
            {"backup.pump.scope", scope, new Operation[] {Operation.EXPORT, Operation.IMPORT}},
            {"backup.pump.schema", schema, new Operation[] {Operation.EXPORT, Operation.IMPORT}},
            {"backup.pump.names", names, new Operation[] {Operation.EXPORT, Operation.IMPORT}},
            {"backup.pump.content", content, new Operation[] {Operation.EXPORT, Operation.IMPORT}},
            {"backup.pump.where", where, new Operation[] {Operation.EXPORT}},
            {"backup.pump.fromSchema", fromSchema, new Operation[] {Operation.IMPORT}},
            {"backup.pump.toSchema", toSchema, new Operation[] {Operation.IMPORT}},
            {"backup.pump.fromTablespace", fromSpace, new Operation[] {Operation.IMPORT}},
            {"backup.pump.toTablespace", toSpace, new Operation[] {Operation.IMPORT}},
            {"backup.pump.existing", existing, new Operation[] {Operation.IMPORT}},
            {"backup.pump.job", job, new Operation[] {Operation.JOBS}},
            {"backup.pump.action", action, new Operation[] {Operation.JOBS}},
            {"backup.pump.template", template, new Operation[] {Operation.RMAN_SCRIPT}},
            {"backup.pump.tablespace", tablespace, new Operation[] {Operation.RMAN_SCRIPT}}};
        for (int i = 0; i < rows.length; i++) {
            String key = (String) rows[i][0];
            form.addRow(i, new Label(I18n.t(key)), (Node) rows[i][1]);
        }
        Runnable visible = () -> {
            for (int i = 1; i < rows.length; i++) {
                boolean on = Arrays.asList((Operation[]) rows[i][2]).contains(operation.getValue());
                int row = i;
                form.getChildren().stream().filter(n -> GridPane.getRowIndex(n) == row).forEach(n -> {
                    n.setVisible(on);
                    n.setManaged(on);
                });
            }
        };

        Supplier<DataPump.Export> export = () -> new DataPump.Export(scope.getValue(), schema.getText(),
                list(names.getText()), content.getValue(), where.getText(), ServerBackupDialog.value(directory),
                file.getText().strip(), jobName[0]);
        Supplier<DataPump.Import> load = () -> new DataPump.Import(scope.getValue(), schema.getText(),
                list(names.getText()), content.getValue(), ServerBackupDialog.value(directory), file.getText().strip(),
                fromSchema.getText(), toSchema.getText(), fromSpace.getText(), toSpace.getText(), existing.getValue(),
                jobName[0]);
        Supplier<String> sqlFile = () -> file.getText().strip() + ".sql";
        Supplier<List<AdminStatement>> statements = () -> {
            DataPump.Access granted = access.get(ServerBackupDialog.value(directory));
            Operation op = operation.getValue();
            if ((op == Operation.EXPORT || op == Operation.IMPORT || op == Operation.DDL) && granted != null
                    && !(granted.read() && granted.write())) {
                throw new IllegalArgumentException(I18n.t("backup.pump.noAccess",
                        ServerBackupDialog.value(directory)));
            }
            try {
                return switch (operation.getValue()) {
                    case EXPORT -> List.of(pump.exporting(export.get()));
                    case IMPORT -> List.of(pump.importing(load.get()));
                    case DDL -> List.of(pump.ddl(ServerBackupDialog.value(directory), file.getText().strip(),
                            sqlFile.get(), jobName[0]));
                    case JOBS -> job.getValue() == null ? List.of(AdminStatement.of(pump.jobsQuery()))
                            : List.of(pump.job(job.getValue(), action.getValue()));
                    case RMAN_SCRIPT -> List.of(AdminStatement.of(
                            pump.rmanScript(template.getValue(), tablespace.getText())));
                    case RMAN_HISTORY -> AdminStatement.of(List.of(pump.rmanHistoryQuery(), pump.rmanUncoveredQuery()));
                };
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(I18n.t("backup.pump.fill"));
            }
        };
        scope.setValue(DataPump.Scope.SCHEMAS);
        content.setValue(DataPump.Content.ALL);
        existing.setValue(DataPump.TableAction.SKIP);
        action.setValue(DataPump.JobAction.SUSPEND);
        template.setValue(DataPump.RmanTemplate.FULL);
        jobName[0] = "DC_" + stamp;

        Button refresh = new Button(I18n.t("backup.pump.refresh"));
        Button save = new Button(I18n.t("backup.server.save"));
        Button preview = new Button(I18n.t("backup.pump.preview"));
        RmanRun rman = new RmanRun(app, profile, pump);
        VBox root = new VBox(6, form, information, new HBox(8, refresh, save, preview), rman.bar());
        Supplier<String> warning = () -> operation.getValue() == Operation.IMPORT
                && (existing.getValue() == DataPump.TableAction.REPLACE
                        || existing.getValue() == DataPump.TableAction.TRUNCATE)
                ? I18n.t("backup.pump.replaceWarning", existing.getValue() == DataPump.TableAction.REPLACE
                        ? I18n.t("backup.pump.existing.REPLACE") : I18n.t("backup.pump.existing.TRUNCATE"),
                        existingTables.isEmpty() ? "?" : String.join(", ", existingTables)) : "";
        AdminRunDialog.Extras extras = new AdminRunDialog.Extras(warning,
                () -> operation.getValue() != Operation.RMAN_SCRIPT, () -> {
                    String name = jobName[0];
                    return app.sessions().connect(profile).thenCompose(s -> s.readAside(c -> pump.percent(c, name)))
                            .thenApply(p -> p.map(n -> I18n.t("backup.server.progress", n)).orElse(""));
                }, false);
        AdminRunDialog[] dialog = {null};
        // Finito un lavoro si legge il suo registro, o il DDL; il prossimo avrà un altro nome.
        Runnable done = () -> {
            Operation o = operation.getValue();
            if (o == Operation.EXPORT || o == Operation.IMPORT || o == Operation.DDL) {
                String dir = ServerBackupDialog.value(directory);
                String dump = file.getText().strip();
                int dot = dump.lastIndexOf('.');
                String log = (dot > 0 ? dump.substring(0, dot) : dump) + ".log";
                String read = o == Operation.DDL ? sqlFile.get() : o == Operation.IMPORT ? "imp_" + log : log;
                Fx.on(app.sessions().connect(profile).thenCompose(s -> s.readAside(c -> pump.readFile(c, dir, read))),
                        dialog[0]::append, e -> dialog[0].append(Fx.message(e)));
                jobName[0] = "DC_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
                loaded.set(loaded.get() + 1);
            }
        };
        dialog[0] = AdminRunDialog.show(app, profile, new AdminRunDialog.Request(
                I18n.t("backup.pump.title", profile.name()), null, root, statements,
                List.of(operation.valueProperty(), scope.valueProperty(), content.valueProperty(),
                        existing.valueProperty(), action.valueProperty(), template.valueProperty(),
                        directory.valueProperty(), job.valueProperty(), file.textProperty(), schema.textProperty(),
                        names.textProperty(), where.textProperty(), fromSchema.textProperty(),
                        toSchema.textProperty(), fromSpace.textProperty(), toSpace.textProperty(),
                        tablespace.textProperty(), loaded), extras), null, done);

        rman.attach(dialog[0], () -> pump.rmanScript(template.getValue(), tablespace.getText()));
        preview.setOnAction(e -> {
            String dir = ServerBackupDialog.value(directory);
            String now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
            String sql = "anteprima_" + now + ".sql";
            DataPump.Import chosen;
            List<AdminStatement> one;
            try {
                chosen = load.get();
                one = List.of(pump.ddl(dir, file.getText().strip(), sql, "DC_P_" + now));
            } catch (IllegalArgumentException x) {
                dialog[0].append(I18n.t("backup.pump.fill"));
                return;
            }
            AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t("backup.pump.preview"),
                    I18n.t("backup.pump.previewHint"), null, () -> one, List.of()), null,
                    () -> Fx.on(app.sessions().connect(profile).thenCompose(s -> s.readAside(c -> ImportPreview.of(
                            chosen, pump.tablesInDdl(pump.readFile(c, dir, sql)), owner -> pump.tables(c, owner)))),
                            result -> {
                                dialog[0].append(result.text());
                                dialog[0].stage().toFront();
                            }, x -> dialog[0].append(Fx.message(x))));
        });
        save.setOnAction(e -> {
            Operation o = operation.getValue();
            if (o == Operation.EXPORT) {
                save(app, pump.parameterFile(export.get()), "export.par");
            } else if (o == Operation.IMPORT) {
                save(app, pump.parameterFile(load.get()), "import.par");
            } else {
                save(app, dialog[0].previewText(), o == Operation.RMAN_SCRIPT ? "backup.rman" : "script.sql");
            }
        });
        Runnable read = () -> {
            // Per l'importazione contano gli schemi di destinazione.
            String owners = operation.getValue() == Operation.IMPORT && !toSchema.getText().isBlank()
                    ? toSchema.getText()
                    : scope.getValue() == DataPump.Scope.TABLES ? schema.getText() : names.getText();
            List<String> estimated = scope.getValue() == DataPump.Scope.FULL ? List.of() : list(owners);
            Fx.on(app.sessions().connect(profile).thenCompose(s -> s.readAside(c -> new Server(
                    pump.directoryAccess(c), pump.directories(c),
                    pump.jobs(c), pump.estimateMegabytes(c, estimated).map(String::valueOf).orElse("?"),
                    estimated.isEmpty() ? List.of() : pump.tables(c, estimated.getFirst())))), server -> {
                        access.clear();
                        access.putAll(server.access());
                        String chosen = directory.getValue();
                        directory.getItems().setAll(server.directories());
                        directory.setValue(chosen != null ? chosen
                                : server.directories().contains("DATA_PUMP_DIR") ? "DATA_PUMP_DIR" : null);
                        job.getItems().setAll(server.jobs());
                        existingTables.clear();
                        existingTables.addAll(server.tables());
                        information.setText(I18n.t("backup.pump.onServer") + "\n"
                                + I18n.t("backup.pump.estimate", server.megabytes()));
                        loaded.set(loaded.get() + 1);
                    }, e -> information.setText(Fx.message(e)));
        };
        refresh.setOnAction(e -> read.run());
        operation.valueProperty().addListener((o, a, b) -> {
            visible.run();
            preview.setVisible(b == Operation.IMPORT);
            preview.setManaged(b == Operation.IMPORT);
            rman.show(b == Operation.RMAN_SCRIPT);
            read.run();
        });
        preview.setVisible(restore);
        preview.setManaged(restore);
        rman.show(false);
        for (TextField text : List.of(names, toSchema, schema)) {
            text.focusedProperty().addListener((o, a, focused) -> {
                if (!focused) {
                    read.run();
                }
            });
        }
        scope.valueProperty().addListener((o, a, b) -> read.run());
        visible.run();
        read.run();
        return dialog[0];
    }

    /** Ciò che si legge dal server. */
    private record Server(Map<String, DataPump.Access> access, List<String> directories, List<DataPump.Job> jobs, String megabytes, List<String> tables) {}

    private static <E extends Enum<E>> ComboBox<E> choice(String key, String prefix, E[] values) {
        ComboBox<E> box = new ComboBox<>();
        box.getItems().setAll(values);
        box.setConverter(ServerBackupDialog.named(prefix));
        A11y.name(box, I18n.t(key));
        return box;
    }

    private static TextField field(String key, String value) {
        TextField field = new TextField(value);
        field.setPrefColumnCount(36);
        A11y.name(field, I18n.t(key));
        return field;
    }

    private static List<String> list(String text) {
        return Arrays.stream(text.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    /** Salva il testo mostrato in un file di questo computer. */
    static void save(AppContext app, String text, String name) {
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName(name);
        File chosen = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, Fx.owner());
        if (chosen == null) {
            return;
        }
        Path target = chosen.toPath();
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return Files.writeString(target, text + "\n");
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }, app.background()), written -> { }, e -> Fx.error(I18n.t("backup.server.save"), e));
    }
}
