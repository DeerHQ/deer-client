package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.transfer.ChangedValues;
import deer.client.app.transfer.CopyTableDialog;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * La finestra «Attività»: gli export e le copie salvati, da eseguire di
 * nuovo o eliminare. Le connessioni si aprono quando servono.
 */
public final class SavedTasksDialog {
    /** Nelle proprietà della finestra: come rileggere l'elenco. */
    private static final Object RELOAD = new Object();

    private SavedTasksDialog() {}

    /** Apre la finestra. */
    public static void show(AppContext app) {
        if (OpenWindows.front(SavedTasksDialog.class)) {
            refresh();
            return;
        }
        String title = I18n.t("tools.tasks.title");
        SavedTasks store = new SavedTasks(app.platform().directories().config());
        TableView<SavedTasks.Task> table = A11y.name(new TableView<>(), I18n.t("access.savedTasksTable"));
        table.setPlaceholder(new Label(I18n.t("tools.tasks.empty")));
        table.getColumns().add(column(I18n.t("tools.tasks.name"), SavedTasks.Task::name));
        table.getColumns().add(column(I18n.t("tools.tasks.kind"), t -> switch (t.kind()) {
            case EXPORT -> I18n.t("tools.tasks.export", t.format());
            case COPY -> I18n.t("tools.tasks.copy");
            case BACKUP -> I18n.t("tools.tasks.backup");
        }));
        table.getColumns().add(column(I18n.t("tools.tasks.source"), t -> name(app, t.sourceProfileId())));
        table.getColumns().add(column(I18n.t("tools.tasks.target"), t -> t.kind() == SavedTasks.Kind.EXPORT
                ? t.folder() : t.backup() != null ? t.backup().database() + " · " + t.backup().folder() : name(app, t.targetProfileId()) + (t.targetSchema().isEmpty() ? "" : " · "
                        + t.targetSchema())));
        table.getColumns().add(column(I18n.t("tools.tables"), t -> String.join(", ", t.tables().stream()
                .map(SavedTasks.TableRef::name).toList())));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        Label status = new Label();
        status.getStyleClass().add("tool-status");
        View view = new View(table, status);
        status.getProperties().put(View.class, view);
        reload(app, store, view);
        Button run = new Button(I18n.t("tools.tasks.run"));
        Button cancel = new Button(I18n.t("export.cancel"));
        cancel.setDisable(true);
        Button delete = new Button(I18n.t("tools.tasks.delete"));
        run.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
        delete.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
        delete.setOnAction(e -> {
            SavedTasks.Task t = table.getSelectionModel().getSelectedItem();
            if (t != null && Fx.confirm(title, I18n.t("tools.tasks.deleteConfirm", t.name()))) {
                Fx.on(store.deleteLater(app.writes(), t), deleted -> {
                    if (!deleted) {
                        Fx.error(title, I18n.t("tools.tasks.changed", t.name()));
                    }
                }, ex -> Fx.error(title, ex));
                // In coda dietro l'eliminazione: la vede.
                reload(app, store, view);
            }
        });
        view.idle = () -> run.disableProperty()
                .bind(table.getSelectionModel().selectedItemProperty().isNull());
        view.start = t -> {
            Optional<ConnectionProfile> source = app.connections().byId(t.sourceProfileId());
            Optional<ConnectionProfile> target = t.kind() == SavedTasks.Kind.COPY
                    ? app.connections().byId(t.targetProfileId()) : Optional.empty();
            if (source.isEmpty() || (t.kind() == SavedTasks.Kind.COPY && target.isEmpty())) {
                view.idle.run();
                Fx.error(title, I18n.t("tools.tasks.missingConnection"));
                return;
            }
            if (t.kind() == SavedTasks.Kind.BACKUP) {
                view.idle.run();
                var backup = app.plugins().byId(source.get().driverId()).flatMap(p -> p.serverBackup());
                if (backup.isPresent() && t.backup() != null) {
                    ServerBackupDialog.show(app, source.get(), backup.get(), t.backup());
                } else {
                    Fx.error(title, I18n.t("tools.tasks.missingConnection"));
                }
                return;
            }
            if (!deer.client.app.admin.ProtectedRead.confirmLeaving(source.get())) {
                view.idle.run();
                return;
            }
            TransferJobs jobs = new TransferJobs(ChangedValues.ask(app), CopyTableDialog.askImplicitCommit(app));
            String[] current = {""};
            Timeline timer = new Timeline(new KeyFrame(Duration.millis(300), x -> status.setText(
                    I18n.t("tools.copy.progress", current[0], jobs.rows()))));
            timer.setCycleCount(Timeline.INDEFINITE);
            timer.play();
            cancel.setDisable(false);
            cancel.setOnAction(x -> jobs.cancel());
            ExecutionOptions exec = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(),
                    false);
            CompletableFuture<DatabaseSession> dest = target.isPresent() ? app.sessions().connect(target.get())
                    : CompletableFuture.completedFuture(null);
            CompletableFuture<String> job = app.sessions().connect(source.get()).thenCombine(dest,
                    (s, d) -> new DatabaseSession[] {s, d}).thenCompose(pair -> SavedTasks.run(t, pair[0], pair[1],
                            jobs, exec, n -> current[0] = n));
            Runnable done = () -> {
                timer.stop();
                view.idle.run();
                cancel.setDisable(true);
            };
            Fx.on(job, summary -> {
                done.run();
                status.setText(I18n.t("tools.tasks.done", t.name(), summary));
            }, err -> {
                done.run();
                status.setText("");
                Fx.error(title, err);
            });
        };
        run.setOnAction(e -> {
            SavedTasks.Task t = table.getSelectionModel().getSelectedItem();
            if (t == null) {
                return;
            }
            run.disableProperty().unbind();
            run.setDisable(true);
            // Si esegue solo se sul file è ancora quella mostrata.
            Fx.onWhileAlive(store.allLater(app.writes()), view, (v, tasks) -> {
                if (!v.table.getScene().getWindow().isShowing()) {
                    return;
                }
                if (tasks.contains(t)) {
                    v.start.accept(t);
                } else {
                    v.idle.run();
                    reload(app, store, v);
                    Fx.error(title, I18n.t("tools.tasks.changed", t.name()));
                }
            }, (v, ex) -> {
                v.idle.run();
                Fx.error(title, ex);
            });
        });
        VBox root = new VBox(10, table, new HBox(8, run, cancel, delete), status);
        VBox.setVgrow(table, Priority.ALWAYS);
        root.setPadding(new Insets(12));
        Stage stage = ToolWindow.open(title, root, 900, 420);
        OpenWindows.opened(stage, SavedTasksDialog.class);
        stage.getProperties().put(RELOAD, (Runnable) () -> reload(app, store, view));
        stage.setOnHidden(e -> cancel.fire());
    }

    /** Fa rileggere la finestra aperta; va chiamato dopo aver chiesto un salvataggio, che così vede. */
    static void refresh() {
        for (Window window : Window.getWindows()) {
            if (window.hasProperties() && window.getProperties().get(RELOAD) instanceof Runnable reload) {
                reload.run();
            }
        }
    }

    /** Ciò che serve a chi aspetta il file, con il numero dell'ultima lettura chiesta. */
    private static final class View {
        private final TableView<SavedTasks.Task> table;
        private final Label status;
        /** Esegue l'attività, già riletta. */
        private Consumer<SavedTasks.Task> start;
        /** Rende di nuovo disponibile «Esegui». */
        private Runnable idle;
        private long asked;

        View(TableView<SavedTasks.Task> table, Label status) {
            this.table = table;
            this.status = status;
        }
    }

    /** Rilegge il file fuori dal thread JavaFX; una risposta superata si scarta. */
    private static void reload(AppContext app, SavedTasks store, View view) {
        long mine = ++view.asked;
        Fx.onWhileAlive(store.allLater(app.writes()), view, (v, tasks) -> {
            if (mine == v.asked) {
                fill(v.table, tasks);
            }
        }, (v, e) -> {
            if (mine == v.asked) {
                v.status.setText(Fx.message(e));
            }
        });
    }

    /** Sostituisce le righe; la selezione resta sull'attività con lo stesso nome. */
    private static void fill(TableView<SavedTasks.Task> table, List<SavedTasks.Task> tasks) {
        SavedTasks.Task selected = table.getSelectionModel().getSelectedItem();
        table.getItems().setAll(tasks);
        table.getSelectionModel().clearSelection();
        if (selected != null) {
            table.getItems().stream().filter(t -> t.name().equals(selected.name())).findFirst()
                    .ifPresent(table.getSelectionModel()::select);
        }
    }

    private static String name(AppContext app, String id) {
        return app.connections().byId(id).map(ConnectionProfile::name).orElse(I18n.t("tools.tasks.unknown"));
    }

    private static TableColumn<SavedTasks.Task, String> column(String title,
            java.util.function.Function<SavedTasks.Task, String> value) {
        TableColumn<SavedTasks.Task, String> c = new TableColumn<>(title);
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        return c;
    }
}
