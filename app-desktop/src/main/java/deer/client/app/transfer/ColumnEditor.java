package deer.client.app.transfer;

import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.transfer.ImportType;
import deer.client.transfer.PastedTable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;

/** Le colonne di una tabella nuova: nome, tipo, chiave e obbligatorietà proposti e modificabili. */
final class ColumnEditor {
    private final GridPane grid = new GridPane();
    private final ScrollPane pane = new ScrollPane(grid);
    private final List<TextField> names = new ArrayList<>();
    private final List<ComboBox<ImportType>> types = new ArrayList<>();
    private final List<CheckBox> keys = new ArrayList<>();
    private final List<CheckBox> required = new ArrayList<>();
    private PastedTable proposed;

    ColumnEditor() {
        grid.setHgap(10);
        grid.setVgap(4);
        pane.setPrefHeight(160);
        pane.setMinHeight(100);
    }

    ScrollPane pane() {
        return pane;
    }

    void load(PastedTable table, Runnable changed) {
        proposed = table;
        grid.getChildren().clear();
        names.clear();
        types.clear();
        keys.clear();
        required.clear();
        grid.addRow(0, new Label(I18n.t("import.tableColumn")), new Label(I18n.t("paste.column.type")),
                new Label(I18n.t("import.key")), new Label(I18n.t("paste.column.required")));
        for (int i = 0; i < table.columns().size(); i++) {
            String column = table.columns().get(i);
            TextField name = A11y.name(new TextField(column), I18n.t("import.tableColumn") + " " + column);
            ComboBox<ImportType> type = A11y.name(new ComboBox<>(), I18n.t("paste.column.type") + " " + column);
            for (ImportType t : ImportType.values()) {
                if (t != ImportType.ARRAY) {
                    type.getItems().add(t);
                }
            }
            type.setValue(table.types().get(i));
            CheckBox key = A11y.name(new CheckBox(), I18n.t("import.key") + " " + column);
            CheckBox must = A11y.name(new CheckBox(), I18n.t("paste.column.required") + " " + column);
            name.textProperty().addListener((o, a, v) -> changed.run());
            type.valueProperty().addListener((o, a, v) -> changed.run());
            key.selectedProperty().addListener((o, a, v) -> changed.run());
            must.selectedProperty().addListener((o, a, v) -> changed.run());
            names.add(name);
            types.add(type);
            keys.add(key);
            required.add(must);
            grid.addRow(i + 1, name, type, key, must);
        }
        changed.run();
    }

    /**
     * La tabella con le scelte fatte.
     *
     * @throws IllegalArgumentException se un nome è vuoto o ripetuto
     */
    PastedTable table() {
        return proposed.edited(names.stream().map(f -> f.getText().strip()).toList(),
                types.stream().map(ComboBox::getValue).toList(), marked(keys), marked(required));
    }

    private static Set<Integer> marked(List<CheckBox> boxes) {
        Set<Integer> out = new HashSet<>();
        for (int i = 0; i < boxes.size(); i++) {
            if (boxes.get(i).isSelected()) {
                out.add(i);
            }
        }
        return out;
    }
}
