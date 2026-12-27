package deer.client.app.shell;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icons;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * Sceglie i comandi della barra degli strumenti: a sinistra tutti i comandi
 * dei menu, a destra quelli della barra nell'ordine in cui compaiono, con
 * separatori e spazio. «Predefinita» rimette la barra di sempre.
 */
public final class ToolbarDialog {
    private ToolbarDialog() {}

    /**
     * Apre la finestra.
     *
     * @param current i comandi della barra oggi
     * @return l'elenco nuovo, o vuoto se l'utente annulla; {@code null} dentro l'Optional non c'è mai
     */
    public static Optional<List<String>> show(List<String> current) {
        ObservableList<String> chosen = FXCollections.observableArrayList(current);
        List<String> all = new ArrayList<>();
        all.add(Toolbars.SEPARATOR);
        all.add(Toolbars.SPACER);
        all.add(Toolbars.THEME);
        for (Keymap.Command c : Keymap.commands()) {
            all.add(c.id());
        }
        ObservableList<String> available = FXCollections.observableArrayList(all);
        javafx.collections.transformation.FilteredList<String> filtered = new javafx.collections.transformation
                .FilteredList<>(available, id -> true);
        ListView<String> left = A11y.name(new ListView<>(filtered), I18n.t("toolbar.available"));
        ListView<String> right = A11y.name(new ListView<>(chosen), I18n.t("toolbar.chosen"));
        for (ListView<String> list : List.of(left, right)) {
            list.setCellFactory(l -> new ListCell<>() {
                @Override
                protected void updateItem(String id, boolean empty) {
                    super.updateItem(id, empty);
                    setText(empty || id == null ? null : label(id));
                    setGraphic(empty || id == null || id.equals(Toolbars.SEPARATOR) || id.equals(Toolbars.SPACER)
                            ? null : Icons.get(Toolbars.icon(id), 14));
                }
            });
            list.setPrefSize(300, 360);
        }
        TextField filter = new TextField();
        filter.setPromptText(I18n.t("toolbar.filter"));
        filter.textProperty().addListener((o, a, q) -> filtered.setPredicate(id -> q == null || q.isBlank()
                || label(id).toLowerCase(java.util.Locale.ROOT).contains(q.strip().toLowerCase(java.util.Locale.ROOT))));
        Button add = new Button(I18n.t("toolbar.add"));
        Button remove = new Button(I18n.t("toolbar.remove"));
        Button up = new Button(I18n.t("toolbar.up"));
        Button down = new Button(I18n.t("toolbar.down"));
        Button reset = new Button(I18n.t("toolbar.reset"));
        add.setOnAction(e -> {
            String id = left.getSelectionModel().getSelectedItem();
            if (id != null && (id.equals(Toolbars.SEPARATOR) || !chosen.contains(id))) {
                int at = right.getSelectionModel().getSelectedIndex();
                int pos = at < 0 ? chosen.size() : at + 1;
                chosen.add(pos, id);
                right.getSelectionModel().select(pos);
            }
        });
        left.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) {
                add.fire();
            }
        });
        remove.setOnAction(e -> {
            int i = right.getSelectionModel().getSelectedIndex();
            if (i >= 0) {
                chosen.remove(i);
            }
        });
        up.setOnAction(e -> move(right, chosen, -1));
        down.setOnAction(e -> move(right, chosen, 1));
        reset.setOnAction(e -> chosen.setAll(Toolbars.DEFAULT));
        for (Button b : List.of(add, remove, up, down, reset)) {
            b.setMaxWidth(Double.MAX_VALUE);
        }
        VBox buttons = new VBox(6, add, remove, up, down, reset);
        buttons.setAlignment(Pos.CENTER);
        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(6);
        grid.add(new Label(I18n.t("toolbar.available")), 0, 0);
        grid.add(new Label(I18n.t("toolbar.chosen")), 2, 0);
        grid.add(filter, 0, 1);
        grid.add(left, 0, 2);
        grid.add(buttons, 1, 2);
        grid.add(right, 2, 1, 1, 2);
        GridPane.setVgrow(left, Priority.ALWAYS);
        GridPane.setVgrow(right, Priority.ALWAYS);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("toolbar.title"));
        dialog.setHeaderText(I18n.t("toolbar.header"));
        dialog.setResizable(true);
        dialog.getDialogPane().setContent(grid);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.getDialogPane().getStyleClass().add("toolbar-dialog");
        return dialog.showAndWait().filter(b -> b == ButtonType.OK).map(b -> List.copyOf(chosen));
    }

    private static void move(ListView<String> list, ObservableList<String> items, int delta) {
        int i = list.getSelectionModel().getSelectedIndex();
        int j = i + delta;
        if (i < 0 || j < 0 || j >= items.size()) {
            return;
        }
        String id = items.remove(i);
        items.add(j, id);
        list.getSelectionModel().select(j);
    }

    /** Il testo di un comando nell'elenco. */
    static String label(String id) {
        if (id.equals(Toolbars.SEPARATOR)) {
            return I18n.t("toolbar.separator");
        }
        if (id.equals(Toolbars.SPACER)) {
            return I18n.t("toolbar.spacer");
        }
        if (id.equals(Toolbars.THEME)) {
            return I18n.t("tool.theme");
        }
        Keymap.Command c = Keymap.command(id);
        return c == null ? id : A11y.plain(c.label()) + (c.group() == null ? "" : "  ·  " + c.group());
    }
}
