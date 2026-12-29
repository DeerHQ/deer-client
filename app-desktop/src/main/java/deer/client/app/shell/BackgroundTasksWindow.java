package deer.client.app.shell;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.OpenWindows;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.ToolBar;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * La finestra delle attività in background e i due indicatori (nella barra
 * degli strumenti e nella barra di stato) che dicono quante sono in corso.
 */
public final class BackgroundTasksWindow {
    private final BackgroundTasks tasks;
    private final Runnable listener = this::queueRefresh;
    private final ObservableList<BackgroundTasks.Task> items = FXCollections.observableArrayList();
    private final AtomicBoolean refreshQueued = new AtomicBoolean();
    private final Label statusLabel = new Label();
    private final Button toolbarButton = new Button();
    private Stage stage;
    private ListView<BackgroundTasks.Task> list;

    public BackgroundTasksWindow(BackgroundTasks tasks) {
        this.tasks = tasks;
        ProgressIndicator spinner = new ProgressIndicator();
        spinner.getStyleClass().add("tasks-spinner");
        spinner.setPrefSize(12, 12);
        spinner.setMaxSize(12, 12);
        statusLabel.setGraphic(spinner);
        statusLabel.getStyleClass().add("tasks-status");
        statusLabel.setOnMouseClicked(e -> show());
        Icons.only(toolbarButton, Icon.TASKS, I18n.t("tasks.title"));
        toolbarButton.getStyleClass().add("tasks-button");
        toolbarButton.setOnAction(e -> show());
        tasks.addListener(listener);
        refresh();
    }

    /** L'indicatore per la barra di stato: visibile solo con attività in corso; un clic apre la finestra. */
    public Label statusIndicator() {
        return statusLabel;
    }

    /** Il pulsante per la barra degli strumenti: apre la finestra. */
    public Button toolbarButton() {
        return toolbarButton;
    }

    /** La finestra principale si chiude: smette di ascoltare le attività. */
    public void dispose() {
        tasks.removeListener(listener);
    }

    private void queueRefresh() {
        if (refreshQueued.compareAndSet(false, true)) {
            Fx.later(() -> {
                refreshQueued.set(false);
                refresh();
            });
        }
    }

    private void refresh() {
        int running = tasks.running();
        statusLabel.setText(I18n.t("tasks.running", running));
        statusLabel.setVisible(running > 0);
        statusLabel.setManaged(running > 0);
        toolbarButton.setText(running > 0 ? Integer.toString(running) : I18n.t("tasks.title"));
        toolbarButton.setContentDisplay(running > 0 ? ContentDisplay.LEFT : ContentDisplay.GRAPHIC_ONLY);
        toolbarButton.getStyleClass().remove("tasks-active");
        if (running > 0) {
            toolbarButton.getStyleClass().add("tasks-active");
        }
        items.setAll(tasks.tasks());
        if (list != null) {
            list.refresh();
        }
    }

    /** Apre (o porta davanti) la finestra delle attività. */
    public void show() {
        if (stage != null) {
            stage.show();
            OpenWindows.front(stage);
            return;
        }
        list = A11y.name(new ListView<>(items), I18n.t("access.tasksList"));
        list.getStyleClass().add("tasks-list");
        list.setCellFactory(v -> new TaskCell());
        Label empty = new Label(I18n.t("tasks.empty"));
        empty.getStyleClass().add("nav-message");
        list.setPlaceholder(empty);
        Button clear = Icons.with(new Button(I18n.t("tasks.clear")), Icon.TRASH);
        clear.setOnAction(e -> tasks.clearFinished());
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        ToolBar bar = new ToolBar(spacer, clear);
        BorderPane root = new BorderPane(list);
        root.setTop(bar);
        root.getStyleClass().add("tasks-window");
        stage = new Stage();
        stage.initOwner(Fx.mainWindow());
        stage.setTitle(I18n.t("tasks.title"));
        stage.setScene(new Scene(root, 560, 360));
        stage.show();
    }

    private static String elapsed(BackgroundTasks.Task t) {
        Instant end = t.ended() == null ? Instant.now() : t.ended();
        long s = Duration.between(t.started(), end).toSeconds();
        return s < 60 ? s + " s" : (s / 60) + " min " + (s % 60) + " s";
    }

    private static final class TaskCell extends ListCell<BackgroundTasks.Task> {
        {
            // La riga è fatta di icone ed etichette: il lettore di schermo ne legge i testi.
            deer.client.app.ui.A11y.readGraphic(this);
        }

        private final Label title = new Label();
        private final Label detail = new Label();
        private final ProgressBar bar = new ProgressBar();
        private final Button cancel = new Button();
        private final HBox row;

        TaskCell() {
            title.getStyleClass().add("task-title");
            detail.getStyleClass().add("task-detail");
            bar.setMaxWidth(Double.MAX_VALUE);
            Icons.only(cancel, Icon.CLOSE, I18n.t("tasks.cancel"));
            VBox text = new VBox(3, title, bar, detail);
            HBox.setHgrow(text, Priority.ALWAYS);
            row = new HBox(10, text, cancel);
            row.setAlignment(Pos.CENTER_LEFT);
            row.getStyleClass().add("task-row");
        }

        @Override
        protected void updateItem(BackgroundTasks.Task t, boolean empty) {
            super.updateItem(t, empty);
            if (empty || t == null) {
                setGraphic(null);
                setText(null);
                return;
            }
            title.setText(t.title());
            bar.setProgress(t.state() == BackgroundTasks.State.RUNNING ? t.progress()
                    : t.state() == BackgroundTasks.State.DONE ? 1 : 0);
            bar.setVisible(t.state() == BackgroundTasks.State.RUNNING);
            bar.setManaged(t.state() == BackgroundTasks.State.RUNNING);
            String state = switch (t.state()) {
                case RUNNING -> I18n.t(t.cancellationRequested() ? "editor.cancelRequested" : "tasks.stateRunning");
                case DONE -> I18n.t("tasks.stateDone");
                case FAILED -> I18n.t("tasks.stateFailed");
                case CANCELLED -> I18n.t("tasks.stateCancelled");
            };
            detail.setText(state + " · " + elapsed(t) + (t.message().isBlank() ? "" : " · " + t.message()));
            detail.getStyleClass().removeAll("task-failed", "task-done");
            if (t.state() == BackgroundTasks.State.FAILED) {
                detail.getStyleClass().add("task-failed");
            } else if (t.state() == BackgroundTasks.State.DONE) {
                detail.getStyleClass().add("task-done");
            }
            cancel.setVisible(t.cancellable());
            cancel.setOnAction(e -> t.cancel());
            setText(null);
            setGraphic(row);
        }
    }
}
