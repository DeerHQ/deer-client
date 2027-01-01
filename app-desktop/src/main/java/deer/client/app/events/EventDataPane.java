package deer.client.app.events;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.tools.AdminGuard;
import deer.client.app.ui.A11y;
import deer.client.db.events.Capture;
import deer.client.db.events.CapturedEvent;
import deer.client.db.events.EventReport;
import deer.client.db.events.EventValues;
import deer.client.sql.SqlFlavor;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.util.StringConverter;

/**
 * Gli eventi registrati: filtri, totali per gruppo ed esportazione. Elenco,
 * totali e file esportato vengono dalle stesse righe; i valori delle
 * istruzioni restano nascosti finché non si chiede di vederli.
 */
public final class EventDataPane extends VBox {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private static final List<String> COLUMNS = List.of("time", "event", "session", "duration", "database",
            "application", "host", "user", "text", "details");
    private static final List<String> IN_COLUMNS = List.of("session_id", "duration", "database_name",
            "client_app_name", "client_hostname", "username", "statement", "batch_text", "sql_text");

    private final SqlFlavor flavor;
    private final TextField search = new TextField();
    private final TextField sessionId = new TextField();
    private final ComboBox<EventReport.Group> group = new ComboBox<>();
    private final CheckBox values = new CheckBox(I18n.t("events.showValues"));
    private final TableView<List<String>> events = A11y.name(new TableView<>(), I18n.t("events.tab.events"));
    private final TableView<List<String>> totals = A11y.name(new TableView<>(), I18n.t("events.tab.totals"));
    private final Label summary = new Label();
    private Capture capture = Capture.EMPTY;

    public EventDataPane(SqlFlavor flavor) {
        super(8);
        this.flavor = flavor;
        search.setPromptText(I18n.t("events.search"));
        A11y.name(search, I18n.t("events.search"));
        sessionId.setPromptText(I18n.t("events.sessionFilter"));
        A11y.name(sessionId, I18n.t("events.sessionFilter"));
        sessionId.setPrefColumnCount(8);
        A11y.name(group, I18n.t("events.groupBy"));
        group.getItems().setAll(EventReport.Group.values());
        group.setValue(EventReport.Group.EVENT);
        group.setConverter(new StringConverter<>() {
            @Override
            public String toString(EventReport.Group g) {
                String key = "events.group." + (g == null ? EventReport.Group.EVENT : g).name();
                return I18n.t(key);
            }

            @Override
            public EventReport.Group fromString(String s) {
                return null;
            }
        });
        Button export = new Button(I18n.t("events.export"));
        export.setOnAction(e -> export());
        AdminGuard.block(export, AdminGuard.exportForbidden());
        for (String c : COLUMNS) {
            column(events, "events.column." + c, events.getColumns().size());
        }
        for (String c : List.of("group", "count", "total", "average", "max")) {
            column(totals, "events.column." + c, totals.getColumns().size());
        }
        events.setPlaceholder(new Label(I18n.t("events.none")));
        totals.setPlaceholder(new Label(I18n.t("events.none")));
        Tab list = new Tab(I18n.t("events.tab.events"), events);
        Tab sums = new Tab(I18n.t("events.tab.totals"), totals);
        TabPane tabs = new TabPane(list, sums);
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        VBox.setVgrow(tabs, Priority.ALWAYS);
        summary.setWrapText(true);
        summary.getStyleClass().add("tool-status");
        search.textProperty().addListener((o, a, b) -> refresh());
        sessionId.textProperty().addListener((o, a, b) -> refresh());
        group.valueProperty().addListener((o, a, b) -> refresh());
        values.selectedProperty().addListener((o, a, b) -> refresh());
        getChildren().setAll(new HBox(8, search, sessionId, new Label(I18n.t("events.groupBy")), group, values,
                export), tabs, summary);
    }

    private static void column(TableView<List<String>> table, String key, int index) {
        TableColumn<List<String>, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(cd.getValue().get(index)));
        c.setSortable(false);
        table.getColumns().add(c);
    }

    public void show(Capture now) {
        capture = now;
        refresh();
    }

    /** Le righe dell'elenco, per le prove. */
    public List<List<String>> rows() {
        return events.getItems();
    }

    /** Le righe dei totali, per le prove. */
    public List<List<String>> totalRows() {
        return totals.getItems();
    }

    /** Il testo sotto le tabelle, per le prove. */
    public String summaryText() {
        return summary.getText();
    }

    /** Filtra per sessione, per le prove. */
    public void filterSession(String id) {
        sessionId.setText(id);
    }

    private void refresh() {
        List<CapturedEvent> all = values.isSelected() ? capture.events()
                : capture.events().stream().map(e -> EventValues.masked(e, flavor)).toList();
        List<CapturedEvent> filtered = EventReport.filter(all, sessionId.getText(), search.getText());
        events.getItems().setAll(filtered.stream().map(EventDataPane::row).toList());
        totals.getItems().setAll(EventReport.totals(filtered, group.getValue()).stream()
                .map(t -> List.of(t.key(), Integer.toString(t.count()), millis(t.totalMillis()),
                        millis(t.totalMillis() / t.count()), millis(t.maxMillis())))
                .toList());
        String text = I18n.t("events.count", filtered.size(), capture.events().size());
        if (capture.incomplete()) {
            text += " " + I18n.t("events.incomplete", capture.dropped(),
                    Math.max(0, capture.processed() - capture.events().size()));
        }
        summary.setText(text);
    }

    private static String millis(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }

    private static String time(String iso) {
        try {
            return TIME.format(Instant.parse(iso).atZone(ZoneId.systemDefault()));
        } catch (DateTimeParseException e) {
            return iso;
        }
    }

    private static List<String> row(CapturedEvent e) {
        List<String> details = new ArrayList<>();
        e.fields().forEach((name, value) -> {
            if (!value.isEmpty() && !IN_COLUMNS.contains(name)) {
                details.add(name + "=" + value);
            }
        });
        return List.of(time(e.time()), e.name(), e.field("session_id"), e.millis() < 0 ? "" : millis(e.millis()),
                e.field("database_name"), e.field("client_app_name"), e.field("client_hostname"),
                e.field("username"), EventReport.statement(e), String.join("; ", details));
    }

    private void export() {
        if (AdminGuard.refuseExport()) {
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName("events.csv");
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, getScene().getWindow());
        if (file == null) {
            return;
        }
        String csv = EventReport.csv(events.getColumns().stream().map(TableColumn::getText).toList(),
                List.copyOf(events.getItems()));
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                Files.writeString(file.toPath(), csv, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }), done -> summary.setText(I18n.t("events.exported", file.getName())),
                e -> Fx.error(I18n.t("events.export"), e));
    }
}
