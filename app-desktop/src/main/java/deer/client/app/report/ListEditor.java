package deer.client.app.report;

import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/** Un elenco di voci a campi di testo: aggiungere, cambiare, togliere. */
final class ListEditor<T> {
    private final ListView<T> list = new ListView<>();
    private final VBox box;

    /**
     * @param names le etichette dei campi, già tradotte
     * @param values i valori di una voce, nello stesso ordine
     * @param make la voce dai valori
     * @param shown come la voce compare nell'elenco
     */
    ListEditor(String title, List<T> items, List<String> names, Function<T, List<String>> values,
            Function<List<String>, T> make, Function<T, String> shown) {
        list.getItems().setAll(items);
        list.setPrefHeight(90);
        A11y.name(list, title);
        list.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : shown.apply(item));
            }
        });
        Button add = new Button(I18n.t("form.design.add"));
        add.setOnAction(e -> {
            List<String> blank = names.stream().map(n -> "").toList();
            List<String> written = ask(add.getScene().getWindow(), title, names, blank);
            if (written != null) {
                list.getItems().add(make.apply(written));
            }
        });
        Button edit = new Button(I18n.t("form.design.edit"));
        edit.disableProperty().bind(list.getSelectionModel().selectedItemProperty().isNull());
        edit.setOnAction(e -> {
            int at = list.getSelectionModel().getSelectedIndex();
            List<String> written = ask(edit.getScene().getWindow(), title, names,
                    values.apply(list.getItems().get(at)));
            if (written != null) {
                list.getItems().set(at, make.apply(written));
            }
        });
        Button remove = new Button(I18n.t("form.design.remove"));
        remove.disableProperty().bind(list.getSelectionModel().selectedItemProperty().isNull());
        remove.setOnAction(e -> list.getItems().remove(list.getSelectionModel().getSelectedIndex()));
        box = new VBox(4, new Label(title), list, new HBox(6, add, edit, remove));
    }

    Node node() {
        return box;
    }

    List<T> items() {
        return new ArrayList<>(list.getItems());
    }

    /** I campi che contengono una query vanno su più righe. */
    private static List<String> ask(Window owner, String title, List<String> names, List<String> values) {
        GridPane grid = new GridPane(8, 6);
        List<TextInputControl> inputs = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            boolean query = names.get(i).contains("SQL");
            TextInputControl input = query ? new TextArea(values.get(i)) : new TextField(values.get(i));
            if (input instanceof TextArea area) {
                area.setPrefRowCount(4);
            }
            Label label = new Label(names.get(i));
            label.setLabelFor(input);
            grid.addRow(i, label, input);
            inputs.add(input);
        }
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle(title);
        dialog.getDialogPane().setContent(grid);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        return dialog.showAndWait().filter(b -> b == ButtonType.OK)
                .map(b -> inputs.stream().map(TextInputControl::getText).toList()).orElse(null);
    }
}
