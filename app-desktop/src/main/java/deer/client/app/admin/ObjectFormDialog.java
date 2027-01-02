package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.admin.ObjectForm;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.beans.Observable;
import javafx.scene.Node;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;

/** Disegna un {@link ObjectForm} sopra l'anteprima di {@link AdminRunDialog}. */
final class ObjectFormDialog {
    private ObjectFormDialog() {}

    static void show(AppContext app, ConnectionProfile profile, ObjectForm form, Consumer<String> editor,
            Runnable done) {
        show(app, profile, form, Map.of(), editor, done);
    }

    /** Come sopra, con i campi che partono dai valori dati; una password non si riempie mai. */
    static void show(AppContext app, ConnectionProfile profile, ObjectForm form, Map<String, String> initial,
            Consumer<String> editor, Runnable done) {
        show(app, profile, form, initial, false, editor, done);
    }

    /** @param onlyChanges vero se, coi valori di partenza intatti, non c'è niente da eseguire */
    static void show(AppContext app, ConnectionProfile profile, ObjectForm form, Map<String, String> initial,
            boolean onlyChanges, Consumer<String> editor, Runnable done) {
        Map<String, Node> nodes = new LinkedHashMap<>();
        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(6);
        Map<String, Supplier<String>> values = new LinkedHashMap<>();
        List<Observable> dependencies = new ArrayList<>();
        int row = 0;
        for (ObjectForm.Field field : form.fields()) {
            String label = ExplanationTexts.text(field.label());
            Node input = switch (field.type()) {
                case TEXT, PASSWORD -> {
                    TextField text = field.type() == ObjectForm.Type.PASSWORD ? new PasswordField() : new TextField();
                    if (field.type() == ObjectForm.Type.TEXT) {
                        text.setText(initial.getOrDefault(field.id(), ""));
                    }
                    values.put(field.id(), text::getText);
                    dependencies.add(text.textProperty());
                    yield text;
                }
                case MULTILINE -> {
                    TextArea area = new TextArea();
                    area.getStyleClass().add("mono");
                    area.setPrefRowCount(4);
                    area.setText(initial.getOrDefault(field.id(), ""));
                    values.put(field.id(), area::getText);
                    dependencies.add(area.textProperty());
                    yield area;
                }
                case CHOICE -> {
                    ComboBox<String> box = new ComboBox<>();
                    box.getItems().addAll(field.choices());
                    box.getSelectionModel().select(0);
                    if (field.choices().contains(initial.get(field.id()))) {
                        box.setValue(initial.get(field.id()));
                    }
                    values.put(field.id(), box::getValue);
                    dependencies.add(box.valueProperty());
                    yield box;
                }
                case CHECK -> {
                    CheckBox box = new CheckBox();
                    String was = initial.getOrDefault(field.id(), "");
                    box.setSelected(was.equalsIgnoreCase("true") || was.equals("1"));
                    values.put(field.id(), () -> String.valueOf(box.isSelected()));
                    dependencies.add(box.selectedProperty());
                    yield box;
                }
            };
            A11y.name(input, label);
            nodes.put(field.id(), input);
            Label shown = new Label(label);
            shown.setLabelFor(input);
            grid.addRow(row++, shown, input);
        }
        boolean comparable = onlyChanges && !initial.isEmpty()
                && values.keySet().containsAll(initial.keySet());
        FormChecks.options(app, profile, nodes);
        FormChecks.impact(app, profile, form, grid, row, values, dependencies);
        String title = ExplanationTexts.text(form.title());
        AdminRunDialog.show(app, profile, new AdminRunDialog.Request(title, null, grid, () -> {
            Map<String, String> now = new LinkedHashMap<>();
            values.forEach((id, value) -> now.put(id, value.get() == null ? "" : value.get()));
            if (comparable && initial.entrySet().stream().allMatch(e -> e.getValue().equals(now.get(e.getKey())))) {
                return List.of();
            }
            return form.statements().apply(now);
        }, dependencies), editor, done);
    }
}
