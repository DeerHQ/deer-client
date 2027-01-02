package deer.client.app.report;

import deer.client.app.I18n;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.layout.GridPane;

/** Un campo per parametro, con i controlli dichiarati nella definizione. */
final class FormInputs {
    final GridPane pane = new GridPane(8, 6);
    private final Map<String, ComboBox<String>> inputs = new LinkedHashMap<>();
    private final Map<String, ReportDefinition.Field> fields = new LinkedHashMap<>();

    /** @param load riempie un elenco la prima volta che si apre: prima non si esegue nulla */
    FormInputs(ReportDefinition definition, List<String> names, BiConsumer<String, ComboBox<String>> load) {
        definition.fields().forEach(f -> fields.put(f.name(), f));
        for (String name : names) {
            ReportDefinition.Field field = fields.get(name);
            ComboBox<String> input = new ComboBox<>();
            input.setEditable(true);
            input.setPrefWidth(260);
            String shown = field == null || field.label() == null || field.label().isBlank() ? name : field.label();
            input.setAccessibleText(shown);
            if (field != null && field.list() != null && !field.list().isBlank()) {
                boolean[] loaded = {false};
                input.setOnShowing(e -> {
                    if (!loaded[0]) {
                        loaded[0] = true;
                        load.accept(field.list(), input);
                    }
                });
            }
            Label label = new Label(shown);
            label.setLabelFor(input);
            pane.addRow(inputs.size(), label, input);
            inputs.put(name, input);
        }
    }

    Map<String, String> values() {
        Map<String, String> values = new LinkedHashMap<>();
        inputs.forEach((name, input) -> values.put(name, input.getEditor().getText()));
        return values;
    }

    /** Il primo valore che non passa i controlli, con il nome del campo. */
    Optional<String> problem() {
        for (var e : values().entrySet()) {
            ReportDefinition.Field field = fields.get(e.getKey());
            if (field == null) {
                continue;
            }
            Optional<String> key = field.problem(e.getValue());
            if (key.isPresent()) {
                String reason = key.get();
                return Optional.of(e.getKey() + ": " + I18n.t(reason));
            }
        }
        return Optional.empty();
    }
}
