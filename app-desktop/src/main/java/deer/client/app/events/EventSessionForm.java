package deer.client.app.events;

import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.db.events.EventSessions;
import deer.client.db.events.Limits;
import deer.client.db.events.SessionSpec;
import deer.client.db.events.TargetSpec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javafx.beans.Observable;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.collections.FXCollections;
import javafx.collections.transformation.FilteredList;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.control.cell.CheckBoxListCell;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;

/**
 * Il modulo della creazione guidata e della modifica. In modifica, ciò che non
 * si tocca resta com'era: filtri, campi e destinazione di ogni evento.
 */
final class EventSessionForm extends VBox {
    private final EventSessions api;
    private final SessionSpec original;
    private final SimpleIntegerProperty ticks = new SimpleIntegerProperty();
    private final TextField name = new TextField();
    private final Map<String, BooleanProperty> events = new LinkedHashMap<>();
    private final Map<String, BooleanProperty> actions = new LinkedHashMap<>();
    private final TextField sessionId = new TextField();
    private final TextField minMillis = new TextField();
    private final TextField database = new TextField();
    private final TextField other = new TextField();
    private final ComboBox<String> target = new ComboBox<>();
    private final TextField minutes = new TextField(Integer.toString(Limits.DEFAULT.minutes()));
    private final TextField maxEvents = new TextField(Integer.toString(Limits.DEFAULT.events()));
    private final TextField megabytes = new TextField(Integer.toString(Limits.DEFAULT.megabytes()));
    private final TextField files = new TextField(Integer.toString(Limits.DEFAULT.files()));
    private final Label heavy = new Label();
    private final Set<String> initialActions = new LinkedHashSet<>();
    private final String initialFilters;
    private final String initialTarget;

    /** @param original la sessione da modificare, o {@code null} per una nuova */
    EventSessionForm(EventSessions api, SessionSpec original, List<String> availableEvents,
            List<String> availableActions) {
        super(8);
        this.api = api;
        this.original = original;
        availableEvents.forEach(e -> events.put(e, new SimpleBooleanProperty()));
        availableActions.forEach(a -> actions.put(a, new SimpleBooleanProperty()));
        target.getItems().setAll(I18n.t("events.target.memory"), I18n.t("events.target.file"));
        target.getSelectionModel().select(0);
        if (original == null) {
            name.setText("session");
            initialActions.addAll(List.of("sqlserver.session_id", "sqlserver.database_name", "sqlserver.sql_text"));
        } else {
            name.setText(original.name());
            name.setDisable(true);
            original.events().forEach(e -> {
                events.computeIfAbsent(e.name(), k -> new SimpleBooleanProperty()).set(true);
                initialActions.addAll(e.actions());
            });
            List<String> predicates = original.events().stream().map(SessionSpec.Event::predicate).distinct().toList();
            if (predicates.size() == 1) {
                other.setText(predicates.getFirst());
            }
            if (original.targets().stream().anyMatch(t -> t.name().endsWith("event_file"))) {
                target.getSelectionModel().select(1);
            }
        }
        initialActions.forEach(a -> actions.computeIfAbsent(a, k -> new SimpleBooleanProperty()).set(true));
        initialFilters = filters();
        initialTarget = targetValues();
        events.values().forEach(p -> p.addListener((o, a, b) -> changed()));
        actions.values().forEach(p -> p.addListener((o, a, b) -> changed()));

        GridPane grid = new GridPane(8, 6);
        int row = 0;
        row = field(grid, row, 0, "events.form.name", name);
        row = field(grid, row, 0, "events.form.sessionId", sessionId);
        row = field(grid, row, 0, "events.form.minMillis", minMillis);
        row = field(grid, row, 0, "events.form.database", database);
        field(grid, row, 0, "events.form.other", other);
        row = field(grid, 0, 2, "events.form.target", target);
        row = field(grid, row, 2, "events.form.minutes", minutes);
        row = field(grid, row, 2, "events.form.maxEvents", maxEvents);
        row = field(grid, row, 2, "events.form.megabytes", megabytes);
        field(grid, row, 2, "events.form.files", files);
        heavy.setWrapText(true);
        heavy.getStyleClass().add("muted");
        getChildren().setAll(grid, chooser("events.form.events", events), chooser("events.form.actions", actions),
                heavy);
        changed();
    }

    private static int field(GridPane grid, int row, int column, String key, javafx.scene.control.Control control) {
        Label label = new Label(I18n.t(key));
        grid.add(label, column, row);
        grid.add(A11y.labelled(label, control), column + 1, row);
        return row + 1;
    }

    private static VBox chooser(String key, Map<String, BooleanProperty> items) {
        TextField find = new TextField();
        find.setPromptText(I18n.t("events.search"));
        A11y.name(find, I18n.t("events.search"));
        List<String> ordered = new ArrayList<>(items.keySet());
        ordered.sort(java.util.Comparator.<String, Boolean>comparing(k -> !items.get(k).get()));
        FilteredList<String> shown = new FilteredList<>(FXCollections.observableArrayList(ordered));
        find.textProperty().addListener((o, a, b) -> shown.setPredicate(v -> v.contains(b.strip())));
        ListView<String> list = A11y.name(new ListView<>(shown), I18n.t(key));
        list.setCellFactory(CheckBoxListCell.forListView(items::get));
        list.setPrefHeight(110);
        list.setOnKeyPressed(e -> {
            String selected = list.getSelectionModel().getSelectedItem();
            if (e.getCode() == KeyCode.SPACE && selected != null) {
                items.get(selected).set(!items.get(selected).get());
                e.consume();
            }
        });
        return new VBox(4, new Label(I18n.t(key)), find, list);
    }

    private static List<String> chosen(Map<String, BooleanProperty> items) {
        return items.entrySet().stream().filter(e -> e.getValue().get()).map(Map.Entry::getKey).toList();
    }

    private void changed() {
        ticks.set(ticks.get() + 1);
        String names = String.join(", ", chosen(events).stream().filter(api::heavy).toList());
        heavy.setText(names.isEmpty() ? "" : I18n.t("events.heavy", names));
    }

    List<Observable> dependencies() {
        return List.of(ticks, name.textProperty(), sessionId.textProperty(), minMillis.textProperty(),
                database.textProperty(), other.textProperty(), target.valueProperty(), minutes.textProperty(),
                maxEvents.textProperty(), megabytes.textProperty(), files.textProperty());
    }

    String sessionName() {
        return original != null ? original.name()
                : EventSessions.OWN_PREFIX + name.getText().strip();
    }

    Limits limits() {
        return new Limits(Integer.parseInt(minutes.getText().strip()), Integer.parseInt(maxEvents.getText().strip()),
                Integer.parseInt(megabytes.getText().strip()), Integer.parseInt(files.getText().strip()));
    }

    private String filters() {
        return String.join("\u0000", sessionId.getText(), minMillis.getText(), database.getText(), other.getText());
    }

    private String targetValues() {
        return String.join("\u0000", Integer.toString(target.getSelectionModel().getSelectedIndex()),
                maxEvents.getText(), megabytes.getText(), files.getText());
    }

    /** La definizione scritta nel modulo; un numero sbagliato o nessun evento lanciano un'eccezione. */
    SessionSpec spec() {
        List<String> picked = chosen(actions);
        boolean sameActions = original != null && new LinkedHashSet<>(picked).equals(initialActions);
        boolean sameFilters = original != null && filters().equals(initialFilters);
        List<SessionSpec.Event> out = new ArrayList<>();
        for (String event : chosen(events)) {
            SessionSpec.Event old = original == null ? null
                    : original.events().stream().filter(e -> e.name().equals(event)).findFirst().orElse(null);
            // La durata c'è solo negli eventi che finiscono: il server rifiuterebbe il filtro sugli altri.
            String predicate = old != null && sameFilters ? old.predicate() : api.predicate(sessionId.getText(),
                    event.endsWith("_completed") ? minMillis.getText() : "", database.getText(), other.getText());
            out.add(new SessionSpec.Event(event, old != null && sameActions ? old.actions() : picked,
                    old == null ? Map.of() : old.settings(), predicate));
        }
        if (original != null && targetValues().equals(initialTarget)) {
            return new SessionSpec(original.name(), out, original.targets(), original.options());
        }
        Map<String, String> options = new LinkedHashMap<>(original == null ? Map.of() : original.options());
        options.put("MAX_MEMORY", limits().megabytes() * 1024 + " KB");
        if (original == null) {
            options.put("EVENT_RETENTION_MODE", "ALLOW_SINGLE_EVENT_LOSS");
            options.put("MAX_DISPATCH_LATENCY", "1 SECONDS");
            options.put("STARTUP_STATE", "OFF");
        }
        TargetSpec chosen = api.target(target.getSelectionModel().getSelectedIndex() == 1, sessionName(), limits());
        return new SessionSpec(sessionName(), out, List.of(chosen), options);
    }
}
