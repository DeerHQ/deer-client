package deer.client.app.automation;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OneLine;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.engine.trace.TraceEvent;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * Il pannello della traccia JDBC: per ogni connessione si accende o si
 * spegne (spenta all'inizio); mostra le chiamate con il testo, i parametri
 * (quelli che sembrano segreti mascherati), i tempi e le righe.
 */
public final class TraceWindow {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
            .withZone(ZoneId.systemDefault());

    private final AppContext app;
    private final TraceSupport trace;
    private final TableView<TraceEvent> table = A11y.name(new TableView<>(), I18n.t("trace.events"));
    private final List<TraceEvent> pending = new ArrayList<>();
    private boolean pendingClear;
    private Stage stage;
    /** Il testo sotto le spunte è quello dell'ultimo clic di questa finestra. */
    private final TraceNotices texts = new TraceNotices();

    private TraceWindow(AppContext app) {
        this.app = app;
        this.trace = Automation.of(app).trace();
    }

    /**
     * Apre il pannello.
     *
     * @param profile la connessione proposta, o {@code null}
     */
    public static TraceWindow show(AppContext app, ConnectionProfile profile) {
        TraceWindow already = OpenWindows.find(TraceWindow.class, profile).orElse(null);
        if (already != null) {
            return already;
        }
        TraceWindow w = new TraceWindow(app);
        w.open(profile);
        OpenWindows.opened(w.stage, w, profile);
        return w;
    }

    public Stage stage() {
        return stage;
    }

    public int rows() {
        return table.getItems().size();
    }

    private void open(ConnectionProfile profile) {
        ComboBox<ConnectionProfile> connection = A11y.name(new ComboBox<>(), I18n.t("dash.tile.connection"));
        connection.getItems().setAll(app.sqlConnections());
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
        CheckBox on = new CheckBox(I18n.t("trace.on"));
        CheckBox toFile = new CheckBox(I18n.t("trace.toFile"));
        Label hint = new Label();
        hint.setWrapText(true);
        Runnable refreshSettings = () -> {
            ConnectionProfile p = connection.getValue();
            boolean enabled = p != null && trace.isEnabled(p.id());
            if (on.isSelected() != enabled) {
                texts.forgetText();
                hint.setText("");
            }
            on.setDisable(p == null);
            on.setSelected(enabled);
            toFile.setSelected(trace.toFile());
        };
        connection.valueProperty().addListener((o, a, p) -> {
            texts.forgetText();
            hint.setText("");
            refreshSettings.run();
        });
        on.setOnAction(e -> {
            ConnectionProfile p = connection.getValue();
            if (p == null) {
                return;
            }
            hint.setText("");
            boolean enabled = on.isSelected();
            String text = I18n.t(enabled ? "trace.onHint" : "trace.offHint");
            save(app, trace, trace.choose(p.id(), enabled), hint, texts.nextText(), text);
        });
        if (profile != null) {
            connection.getItems().stream().filter(p -> p.id().equals(profile.id())).findFirst()
                    .ifPresent(connection::setValue);
        }
        toFile.setOnAction(e -> save(app, trace, trace.chooseToFile(toFile.isSelected()), null, null, null));
        Button clear = new Button(I18n.t("trace.clear"));
        clear.setOnAction(e -> trace.clear());
        Button copy = new Button(I18n.t("trace.copy"));
        copy.setOnAction(e -> {
            StringBuilder sb = new StringBuilder();
            (table.getSelectionModel().getSelectedItems().isEmpty() ? table.getItems()
                    : table.getSelectionModel().getSelectedItems()).forEach(t -> sb.append(t.text()).append('\n'));
            ClipboardContent c = new ClipboardContent();
            c.putString(sb.toString());
            Clipboard.getSystemClipboard().setContent(c);
        });
        table.getSelectionModel().setSelectionMode(javafx.scene.control.SelectionMode.MULTIPLE);
        table.getColumns().add(column(I18n.t("trace.time"), t -> TIME.format(t.time()), 100));
        table.getColumns().add(column(I18n.t("trace.connection"), TraceEvent::connection, 140));
        table.getColumns().add(column(I18n.t("trace.call"), TraceEvent::call, 130));
        table.getColumns().add(column(I18n.t("trace.ms"), t -> String.format(I18n.locale(), "%.3f", t.millis()), 80));
        table.getColumns().add(column(I18n.t("trace.rows"), t -> t.rows() < 0 ? "" : Long.toString(t.rows()), 70));
        table.getColumns().add(column(I18n.t("trace.sql"), t -> OneLine.sql(t.sql(), OneLine.CELL)
                + (t.parameters().isEmpty() ? "" : "  " + OneLine.of(t.parameters().toString(), OneLine.CELL))
                + (t.error().isEmpty() ? "" : "  ⚠ " + t.error()), 520));
        table.setRowFactory(v -> new TableRow<>() {
            @Override
            protected void updateItem(TraceEvent item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().remove("trace-error");
                if (!empty && item != null && !item.error().isEmpty()) {
                    getStyleClass().add("trace-error");
                }
            }
        });
        table.setPlaceholder(new Label(I18n.t("trace.empty")));
        var listener = new TraceSupport.Listener(this::enqueue, () -> enqueue(null), () -> Fx.later(refreshSettings));
        table.getItems().setAll(trace.addListener(listener));
        refreshSettings.run();
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox top = new HBox(8, deer.client.app.automation.AnalysisStyles.label(I18n.t("dash.tile.connection"), connection), connection, on,
                toFile, spacer, copy, clear);
        Label note = new Label(I18n.t("trace.note"));
        note.setWrapText(true);
        VBox north = new VBox(6, top, note, hint);
        north.setPadding(new Insets(0, 0, 8, 0));
        BorderPane root = new BorderPane(table, north, null, null, null);
        root.setPadding(new Insets(10));
        stage = AnalysisStyles.window(I18n.t("trace.title"), root, 1100, 600);
        stage.setOnHidden(e -> trace.removeListener(listener));
    }

    /**
     * Salva le impostazioni fuori dal thread JavaFX: un file fermo tiene
     * in attesa solo lo stato più recente, e la chiusura dell'app lo aspetta.
     * Statico: il lavoro non deve tenere la finestra.
     */
    private static void save(AppContext app, TraceSupport trace, TraceSupport.Document d, Label hint,
            BooleanSupplier latest, String text) {
        var done = app.writes().save(trace.settingsFile(), d, trace::store);
        if (trace.errors().newWrite(done)) {
            Fx.on(done, w -> { }, ex -> Fx.error(I18n.t("trace.title"), ex));
        }
        if (hint != null) {
            Fx.onWhileAlive(done, hint, (label, w) -> {
                if (latest.getAsBoolean()) {
                    label.setText(text);
                }
            }, (label, ex) -> { });
        }
    }

    /** Accoda un evento, o uno svuotamento che scarta gli eventi precedenti ancora in attesa. */
    private void enqueue(TraceEvent event) {
        synchronized (pending) {
            boolean schedule = !pendingClear && pending.isEmpty();
            if (event == null) {
                pending.clear();
                pendingClear = true;
            } else {
                pending.add(event);
            }
            if (schedule) {
                Platform.runLater(this::flush);
            }
        }
    }

    private void flush() {
        List<TraceEvent> batch;
        boolean clear;
        synchronized (pending) {
            batch = List.copyOf(pending);
            pending.clear();
            clear = pendingClear;
            pendingClear = false;
        }
        if (clear) {
            table.getItems().clear();
        }
        table.getItems().addAll(batch);
        int over = table.getItems().size() - TraceSupport.KEEP;
        if (over > 0) {
            table.getItems().remove(0, over);
        }
    }

    private static TableColumn<TraceEvent, String> column(String title, Function<TraceEvent, String> fn,
            double width) {
        TableColumn<TraceEvent, String> c = new TableColumn<>(title);
        c.setCellValueFactory(v -> new ReadOnlyStringWrapper(fn.apply(v.getValue())));
        c.setPrefWidth(width);
        return c;
    }
}
