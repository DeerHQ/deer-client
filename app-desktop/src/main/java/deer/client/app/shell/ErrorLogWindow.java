package deer.client.app.shell;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.geometry.Orientation;
import javafx.stage.Stage;

/**
 * La finestra «Log degli errori»: gli avvisi e gli errori di questa
 * sessione, il dettaglio (con la pila dell'eccezione) di quello scelto,
 * copia e svuota. Si aggiorna mentre arrivano eventi nuovi.
 */
public final class ErrorLogWindow {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss")
            .withZone(ZoneId.systemDefault());
    private static Stage open;

    private ErrorLogWindow() {}

    /** Apre la finestra, o porta davanti quella aperta. */
    public static Stage show() {
        if (open != null && open.isShowing()) {
            deer.client.app.ui.OpenWindows.front(open);
            return open;
        }
        ObservableList<ErrorLog.Event> items = FXCollections.observableArrayList(ErrorLog.events());
        TableView<ErrorLog.Event> table = A11y.name(new TableView<>(items), I18n.t("errorlog.title"));
        table.getColumns().add(column(I18n.t("errorlog.time"), e -> TIME.format(e.time()), 80));
        table.getColumns().add(column(I18n.t("errorlog.level"), ErrorLog.Event::level, 70));
        table.getColumns().add(column(I18n.t("errorlog.message"), ErrorLog.Event::message, 420));
        table.getColumns().add(column(I18n.t("errorlog.source"), e -> shortLogger(e.logger()), 160));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(new deer.client.app.ui.EmptyState(deer.client.app.ui.Icon.CHECK,
                I18n.t("errorlog.emptyTitle"), I18n.t("errorlog.empty")).compact());
        table.setRowFactory(t -> new TableRow<>() {
            @Override
            protected void updateItem(ErrorLog.Event e, boolean empty) {
                super.updateItem(e, empty);
                getStyleClass().removeAll("log-error", "log-warn");
                if (!empty && e != null) {
                    getStyleClass().add(e.error() ? "log-error" : "log-warn");
                }
            }
        });
        TextArea details = new TextArea();
        details.setEditable(false);
        details.getStyleClass().add("output");
        A11y.name(details, I18n.t("errorlog.details"));
        table.getSelectionModel().selectedItemProperty().addListener((o, a, e) ->
                details.setText(e == null ? "" : e.text()));
        Button copy = new Button(I18n.t("errorlog.copy"));
        copy.setOnAction(ev -> {
            ErrorLog.Event e = table.getSelectionModel().getSelectedItem();
            StringBuilder text = new StringBuilder();
            for (ErrorLog.Event x : e == null ? items : java.util.List.of(e)) {
                text.append(x.text()).append('\n');
            }
            ClipboardContent c = new ClipboardContent();
            c.putString(text.toString());
            Clipboard.getSystemClipboard().setContent(c);
        });
        Button clear = new Button(I18n.t("errorlog.clear"));
        clear.setOnAction(ev -> ErrorLog.clear());
        Label count = new Label();
        Runnable recount = () -> count.setText(I18n.t("errorlog.count", items.size()));
        recount.run();
        Consumer<ErrorLog.Event> listener = e -> Platform.runLater(() -> {
            if (e == null) {
                items.clear();
                details.clear();
            } else {
                items.add(e);
                while (items.size() > ErrorLog.MAX_EVENTS) {
                    items.removeFirst();
                }
            }
            recount.run();
        });
        ErrorLog.addListener(listener);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox bar = new HBox(8, count, spacer, copy, clear);
        bar.getStyleClass().add("shortcuts-actions");
        SplitPane split = new SplitPane(table, details);
        split.setOrientation(Orientation.VERTICAL);
        split.setDividerPositions(0.6);
        BorderPane root = new BorderPane(split);
        root.setBottom(bar);
        root.getStyleClass().add("error-log");
        Stage stage = new Stage();
        stage.initOwner(Fx.mainWindow());
        stage.setTitle(I18n.t("errorlog.title"));
        stage.setScene(new Scene(root, 860, 520));
        stage.setOnHidden(e -> {
            ErrorLog.removeListener(listener);
            open = null;
        });
        stage.show();
        if (!items.isEmpty()) {
            table.getSelectionModel().selectLast();
            table.scrollTo(items.size() - 1);
        }
        open = stage;
        return stage;
    }

    private static String shortLogger(String logger) {
        int dot = logger == null ? -1 : logger.lastIndexOf('.');
        return dot < 0 ? String.valueOf(logger) : logger.substring(dot + 1);
    }

    private static TableColumn<ErrorLog.Event, String> column(String title,
            java.util.function.Function<ErrorLog.Event, String> value, double width) {
        TableColumn<ErrorLog.Event, String> c = new TableColumn<>(title);
        c.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        c.setPrefWidth(width);
        return c;
    }
}
