package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.help.HelpContext;
import deer.client.app.ui.A11y;
import deer.client.db.MetaKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/** La finestra dei comandi propri: due elenchi, ciascuno con Aggiungi, Modifica e Togli. */
public final class CustomCommandsWindow {
    private CustomCommandsWindow() {}

    public static void show(AppContext app) {
        var folder = app.platform().directories().config();
        deer.client.app.Fx.on(CustomCommands.load(folder), commands -> open(app, commands), e -> { });
    }

    private static void open(AppContext app, CustomCommands.Commands commands) {
        ListView<CustomCommands.Tool> tools = new ListView<>();
        tools.getItems().setAll(commands.tools());
        ListView<CustomCommands.ObjectAction> actions = new ListView<>();
        actions.getItems().setAll(commands.actions());
        Runnable save = () -> CustomCommands.save(app.platform().directories().config(),
                new CustomCommands.Commands(List.copyOf(tools.getItems()), List.copyOf(actions.getItems())));
        VBox root = new VBox(8,
                section("tools.external", tools, t -> t.name() + " — " + t.program(),
                        CustomCommandsWindow::editTool, save),
                section("tools.actions", actions, a -> a.name() + " — " + a.kind().name(),
                        CustomCommandsWindow::editAction, save));
        root.getStyleClass().add("dialog-pane");
        Stage stage = new Stage();
        stage.setTitle(I18n.t("tools.manage"));
        stage.setScene(new Scene(root, 620, 520));
        HelpContext.tag(stage, deer.client.app.help.HelpTopic.RUN);
        stage.show();
    }

    private static <T> VBox section(String titleKey, ListView<T> list, Function<T, String> text,
            Function<T, Optional<T>> edit, Runnable save) {
        String title = I18n.t(titleKey);
        A11y.name(list, title);
        list.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : text.apply(item));
            }
        });
        Button add = new Button(I18n.t("tools.add"));
        add.setOnAction(e -> edit.apply(null).ifPresent(item -> {
            list.getItems().add(item);
            save.run();
        }));
        Button change = new Button(I18n.t("tools.edit"));
        change.setOnAction(e -> {
            int at = list.getSelectionModel().getSelectedIndex();
            if (at >= 0) {
                edit.apply(list.getItems().get(at)).ifPresent(item -> {
                    list.getItems().set(at, item);
                    save.run();
                });
            }
        });
        Button remove = new Button(I18n.t("tools.remove"));
        remove.setOnAction(e -> {
            int at = list.getSelectionModel().getSelectedIndex();
            if (at >= 0) {
                list.getItems().remove(at);
                save.run();
            }
        });
        return new VBox(4, new Label(title), list, new HBox(8, add, change, remove));
    }

    private static Optional<CustomCommands.Tool> editTool(CustomCommands.Tool now) {
        TextField name = new TextField(now == null ? "" : now.name());
        TextField program = new TextField(now == null ? "" : now.program());
        TextArea arguments = new TextArea(now == null ? "" : String.join("\n", now.arguments()));
        TextField folder = new TextField(now == null ? "" : now.folder());
        boolean ok = ask("tools.external", new VBox(4, label("tools.name", name), name,
                label("tools.program", program), program, label("tools.arguments", arguments), arguments,
                label("tools.folder", folder), folder));
        return !ok || name.getText().isBlank() || program.getText().isBlank() ? Optional.empty()
                : Optional.of(new CustomCommands.Tool(name.getText().strip(), program.getText().strip(),
                        arguments.getText().lines().filter(l -> !l.isEmpty()).toList(), folder.getText().strip()));
    }

    private static Optional<CustomCommands.ObjectAction> editAction(CustomCommands.ObjectAction now) {
        TextField name = new TextField(now == null ? "" : now.name());
        ComboBox<MetaKind> kind = new ComboBox<>();
        kind.getItems().addAll(new ArrayList<>(List.of(MetaKind.TABLE, MetaKind.VIEW, MetaKind.MATERIALIZED_VIEW,
                MetaKind.PROCEDURE, MetaKind.FUNCTION, MetaKind.SEQUENCE, MetaKind.TRIGGER, MetaKind.SYNONYM,
                MetaKind.PACKAGE)));
        kind.setValue(now == null ? MetaKind.TABLE : now.kind());
        TextArea sql = new TextArea(now == null ? "SELECT * FROM " + CustomCommands.NAME : now.sql());
        boolean ok = ask("tools.actions", new VBox(4, label("tools.name", name), name, label("tools.kind", kind),
                kind, label("tools.sql", sql), sql));
        return !ok || name.getText().isBlank() || sql.getText().isBlank() ? Optional.empty()
                : Optional.of(new CustomCommands.ObjectAction(name.getText().strip(), kind.getValue(),
                        sql.getText().strip()));
    }

    private static Label label(String key, javafx.scene.Node node) {
        Label label = new Label(I18n.t(key));
        label.setLabelFor(node);
        return label;
    }

    private static boolean ask(String titleKey, VBox content) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(I18n.t(titleKey));
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().getButtonTypes().setAll(ButtonType.OK, ButtonType.CANCEL);
        return dialog.showAndWait().filter(ButtonType.OK::equals).isPresent();
    }
}
