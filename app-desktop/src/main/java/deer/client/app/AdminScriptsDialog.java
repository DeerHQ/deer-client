package deer.client.app;

import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.AdminScript;
import deer.client.db.DatabasePlugin;
import java.util.List;
import java.util.function.BiConsumer;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/** La raccolta degli script di amministrazione di sola lettura: si aprono in un editor, non partono da soli. */
final class AdminScriptsDialog {

    private AdminScriptsDialog() {}

    static void show(AppContext app, BiConsumer<ConnectionProfile, String> open) {
        String title = I18n.t("admscript.title");
        List<ConnectionProfile> usable = app.sqlConnections().stream().filter(p -> !scripts(app, p).isEmpty())
                .toList();
        if (usable.isEmpty()) {
            Fx.info(title, I18n.t("admscript.none"));
            return;
        }
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(title);
        dialog.setResizable(true);
        ComboBox<ConnectionProfile> connection = A11y.name(new ComboBox<>(), I18n.t("dash.tile.connection"));
        connection.getItems().setAll(usable);
        connection.setConverter(new StringConverter<>() {
            @Override
            public String toString(ConnectionProfile p) {
                return p == null ? "" : p.name();
            }

            @Override
            public ConnectionProfile fromString(String text) {
                return null;
            }
        });
        ListView<AdminScript> list = A11y.name(new ListView<>(), title);
        list.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(AdminScript s, boolean empty) {
                super.updateItem(s, empty);
                setText(empty || s == null ? null : description(s));
            }
        });
        TextArea detail = A11y.name(new TextArea(), I18n.t("comp.sql"));
        detail.setEditable(false);
        detail.setWrapText(true);
        detail.setPrefRowCount(6);
        connection.valueProperty().addListener((o, a, p) -> list.getItems().setAll(scripts(app, p)));
        list.getSelectionModel().selectedItemProperty().addListener((o, a, s) -> detail.setText(s == null ? ""
                : I18n.t("admscript.detail", String.valueOf(s.version()), s.permissions()) + "\n\n" + s.sql()));
        connection.setValue(usable.getFirst());
        VBox box = new VBox(8, connection, list, detail);
        box.setPrefSize(640, 420);
        dialog.getDialogPane().setContent(box);
        ButtonType use = new ButtonType(I18n.t("admscript.open"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(use, ButtonType.CLOSE);
        AdminScript chosen = dialog.showAndWait().orElse(ButtonType.CLOSE) == use
                ? list.getSelectionModel().getSelectedItem() : null;
        if (chosen != null) {
            open.accept(connection.getValue(), chosen.sql() + "\n");
        }
    }

    private static List<AdminScript> scripts(AppContext app, ConnectionProfile p) {
        return app.plugins().byId(p.driverId()).map(DatabasePlugin::adminScripts).orElse(List.of());
    }

    private static String description(AdminScript s) {
        String key = "admscript.desc." + s.id();
        return I18n.t(key);
    }
}
