package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.automation.Automation;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.stream.Collectors;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * Esporta più tabelle in una volta: una cartella di destinazione e un file
 * per tabella, nel formato scelto. Prima di sostituire un file che c'è già
 * chiede. L'export si può salvare come attività.
 */
public final class MultiExportDialog {
    private MultiExportDialog() {}

    /** Apre la finestra per la connessione; la connessione si apre se serve. */
    public static void show(AppContext app, ConnectionProfile profile) {
        if (AdminGuard.refuseExport() || !deer.client.app.admin.ProtectedRead.confirmLeaving(profile)) {
            return;
        }
        String title = I18n.t("tools.export.title", profile.name());
        Fx.on(app.sessions().connect(profile), s -> open(app, s, title), e -> Fx.error(title, e));
    }

    private static void open(AppContext app, DatabaseSession session, String title) {
        if (OpenWindows.front(MultiExportDialog.class, session)) {
            return;
        }
        ComboBox<MetaNode> container = Containers.combo();
        TableChecklist tables = new TableChecklist();
        ComboBox<ExportFormat> format = new ComboBox<>(FXCollections.observableArrayList(ExportFormat.values()));
        format.setValue(ExportFormat.CSV);
        format.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(ExportFormat f) {
                return f == null ? "" : f.displayName();
            }

            @Override
            public ExportFormat fromString(String s) {
                return null;
            }
        });
        TextField folder = new TextField();
        Button browse = new Button(I18n.t("conn.browse"));
        browse.setOnAction(e -> {
            File dir = FileDialogs.directory(FileDialogs.Kind.EXPORT, new DirectoryChooser(), Fx.owner());
            if (dir != null) {
                folder.setText(dir.getAbsolutePath());
            }
        });
        HBox.setHgrow(folder, Priority.ALWAYS);
        container.valueProperty().addListener((o, a, c) -> {
            if (c != null) {
                Fx.on(Containers.tables(app.sessions().metadataCache(session.profile().id()), session, c), list -> tables.setTables(list, List.of()),
                        err -> Fx.error(title, err));
            }
        });
        Fx.on(Containers.of(app.sessions().metadataCache(session.profile().id()), session)
                .thenCompose(list -> Containers.current(list, session).thenApply(current -> Map.entry(list, current))),
                found -> {
                    container.getItems().setAll(found.getKey());
                    container.setValue(found.getValue());
                }, err -> Fx.error(title, err));

        Label status = new Label();
        status.getStyleClass().add("tool-status");
        Button run = new Button(I18n.t("tools.export.run"));
        run.setDefaultButton(true);
        Button cancel = new Button(I18n.t("export.cancel"));
        cancel.setDisable(true);
        Button save = new Button(I18n.t("tools.tasks.saveAs"));
        GridPane form = new GridPane();
        form.setHgap(10);
        form.setVgap(8);
        form.addRow(0, new Label(I18n.t("tools.container")), container);
        form.addRow(1, new Label(I18n.t("tools.export.format")), format);
        form.addRow(2, new Label(I18n.t("tools.export.folder")), new HBox(6, folder, browse));
        GridPane.setHgrow(folder, Priority.ALWAYS);
        VBox root = new VBox(10, form, new Label(I18n.t("tools.tables")), tables, new HBox(8, run, cancel, save),
                status);
        VBox.setVgrow(tables, Priority.ALWAYS);
        root.setPadding(new Insets(12));
        Stage stage = ToolWindow.open(title, root, 620, 560);
        OpenWindows.opened(stage, MultiExportDialog.class, session);

        save.setOnAction(e -> {
            List<MetaNode> selected = tables.selected();
            if (selected.isEmpty()) {
                Fx.error(title, I18n.t("tools.err.noTables"));
                return;
            }
            Fx.on(existing(app, folder.getText()), dir -> askName().ifPresent(name ->
                    saveTask(app, new SavedTasks.Task(name, SavedTasks.Kind.EXPORT, session.profile().id(),
                            selected.stream().map(SavedTasks.TableRef::of).toList(), format.getValue().name(),
                            dir.toString(), "", "", "", false, 0), status, title)), ex -> Fx.error(title, ex));
        });
        run.setOnAction(e -> {
            List<MetaNode> selected = tables.selected();
            if (selected.isEmpty()) {
                Fx.error(title, I18n.t("tools.err.noTables"));
                return;
            }
            ExportFormat chosen = format.getValue();
            TransferJobs jobs = new TransferJobs();
            String[] current = {""};
            Timeline timer = new Timeline(new KeyFrame(Duration.millis(300), x -> status.setText(
                    I18n.t("tools.export.progress", current[0], jobs.rows()))));
            timer.setCycleCount(Timeline.INDEFINITE);
            Runnable stopped = () -> {
                timer.stop();
                run.setDisable(false);
                cancel.setDisable(true);
                status.setText("");
            };
            status.setText("");
            run.setDisable(true);
            cancel.setDisable(false);
            cancel.setOnAction(x -> jobs.cancel());
            ExecutionOptions exec = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(), false);
            Fx.on(existing(app, folder.getText()).thenApply(dir -> TransferJobs.targets(dir, selected, chosen)),
                    targets -> {
                        List<Path> into = targets.existing().isEmpty() ? targets.files() : ask(title, targets);
                        if (into == null) {
                            stopped.run();
                            return;
                        }
                        timer.play();
                        Fx.on(jobs.exportTables(session, selected, chosen, into, ExportOptions.defaults(), exec,
                                t -> current[0] = t), files -> {
                                    stopped.run();
                                    status.setText(I18n.t("tools.export.done", files.size(), jobs.rows(),
                                            files.getFirst().getParent()));
                                }, err -> {
                                    stopped.run();
                                    failed(title, err, jobs.written());
                                });
                    }, err -> {
                        stopped.run();
                        Fx.error(title, err);
                    });
        });
        stage.setOnHidden(e -> cancel.fire());
    }

    /**
     * Chiede che cosa fare dei file che ci sono già, prima di sostituirne uno.
     *
     * @return i file da scrivere, o {@code null} se l'utente rinuncia
     */
    private static List<Path> ask(String title, TransferJobs.Targets targets) {
        // Il pulsante predefinito è quello che non perde niente.
        ButtonType rename = new ButtonType(I18n.t("tools.export.exists.rename"), ButtonBar.ButtonData.YES);
        ButtonType replace = new ButtonType(I18n.t("tools.export.exists.replace"), ButtonBar.ButtonData.NO);
        Alert alert = new Alert(Alert.AlertType.WARNING, "", rename, replace, ButtonType.CANCEL);
        alert.initOwner(Fx.owner());
        alert.setTitle(title);
        String header = I18n.t("tools.export.exists", targets.existing().size());
        alert.setHeaderText(header);
        TextArea list = A11y.name(new TextArea(lines(targets.existing())), header);
        list.setEditable(false);
        list.setPrefRowCount(Math.clamp(targets.existing().size(), 3, 12));
        list.setMinHeight(Region.USE_PREF_SIZE);
        alert.getDialogPane().setContent(list);
        ButtonType answer = alert.showAndWait().orElse(ButtonType.CANCEL);
        return answer == rename ? targets.free() : answer == replace ? targets.files() : null;
    }

    /** L'errore, con i file già completi: quelli restano, anche al posto di quelli di prima. */
    private static void failed(String title, Throwable error, List<Path> written) {
        if (written.isEmpty()) {
            Fx.error(title, error);
        } else {
            Fx.error(title, Fx.message(error) + "\n\n" + I18n.t("tools.export.written", written.size()) + "\n"
                    + lines(written));
        }
    }

    private static String lines(List<Path> files) {
        return files.stream().map(Path::toString).collect(Collectors.joining("\n"));
    }

    /** La cartella scritta nel campo, se esiste: si guarda in background, può stare su un disco lento. */
    private static CompletableFuture<Path> existing(AppContext app, String folder) {
        return CompletableFuture.supplyAsync(() -> {
            Path dir = Path.of(folder.strip()).toAbsolutePath();
            if (folder.isBlank() || !Files.isDirectory(dir)) {
                throw new CompletionException(new IOException(I18n.t("tools.err.folder")));
            }
            return dir;
        }, app.background());
    }

    /**
     * Salva l'attività fuori dal thread JavaFX; se il nome è di un'altra chiede prima di sostituirla, e dice
     * chi la usa. L'errore si mostra anche se la finestra si è chiusa.
     */
    static void saveTask(AppContext app, SavedTasks.Task task, Label status, String title) {
        SavedTasks store = new SavedTasks(app.platform().directories().config());
        String name = task.name();
        var done = store.addLater(app.writes(), task).thenCompose(added -> added
                ? CompletableFuture.completedFuture(true)
                : TaskUsers.of(Automation.of(app), name)
                        .thenApplyAsync(users -> Fx.confirm(I18n.t("tools.tasks.replace", name), users.isEmpty()
                                ? I18n.t("tools.tasks.replaceText")
                                : I18n.t("tools.tasks.replaceUsed", String.join("\n", users))), Fx::later)
                        .thenCompose(yes -> yes ? store.saveLater(app.writes(), task).thenApply(x -> true)
                                : CompletableFuture.completedFuture(false)));
        Fx.on(done, saved -> SavedTasksDialog.refresh(), ex -> Fx.error(title, ex));
        Fx.onWhileAlive(done, status, (s, saved) -> s.setText(saved ? I18n.t("tools.tasks.saved", name) : ""),
                (s, e) -> { });
    }

    /** Chiede il nome di un'attività da salvare. */
    static Optional<String> askName() {
        TextInputDialog d = new TextInputDialog();
        d.initOwner(Fx.owner());
        d.setTitle(I18n.t("tools.tasks.title"));
        d.setHeaderText(I18n.t("tools.tasks.name"));
        return d.showAndWait().map(String::strip).filter(s -> !s.isEmpty());
    }
}
