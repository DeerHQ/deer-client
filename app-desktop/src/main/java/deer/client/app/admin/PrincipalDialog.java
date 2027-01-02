package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.PrincipalAction;
import java.util.List;
import java.util.function.Consumer;
import javafx.scene.Node;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.util.StringConverter;

/** Utenti senza accesso, ruoli del server e ruoli applicazione. */
final class PrincipalDialog {
    private PrincipalDialog() {}

    static void show(AppContext app, ConnectionProfile profile, AdminDialect admin, Consumer<String> openInEditor,
            Runnable done) {
        ComboBox<PrincipalAction> action = new ComboBox<>();
        action.getItems().setAll(admin.principalActions());
        action.setConverter(new StringConverter<>() {
            @Override
            public String toString(PrincipalAction a) {
                if (a == null) {
                    return "";
                }
                String key = "admin.principal." + a.name();
                return I18n.t(key);
            }

            @Override
            public PrincipalAction fromString(String text) {
                return null;
            }
        });
        action.getSelectionModel().selectFirst();
        TextField name = new TextField();
        TextField member = new TextField();
        PasswordField password = new PasswordField();
        password.disableProperty().bind(action.valueProperty().isNotEqualTo(PrincipalAction.APP_ROLE_CREATE));
        GridPane form = new GridPane();
        form.setHgap(8);
        form.setVgap(6);
        String[] keys = {"admin.principal.action", "objects.name", "admin.principal.member", "admin.role.password"};
        Node[] fields = {action, name, member, password};
        for (int i = 0; i < keys.length; i++) {
            String key = keys[i];
            Label label = new Label(I18n.t(key));
            label.setLabelFor(fields[i]);
            form.addRow(i, label, fields[i]);
        }
        AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t("admin.principal.title"),
                I18n.t("admin.login.header"), form, () -> {
                    if (name.getText().isBlank()) {
                        return List.of();
                    }
                    try (Secret secret = password.getText().isEmpty() ? null : Secret.of(password.getText())) {
                        return List.of(admin.principal(action.getValue(), name.getText(), member.getText(), secret));
                    }
                }, List.of(action.valueProperty(), name.textProperty(), member.textProperty(),
                        password.textProperty())),
                openInEditor, () -> {
                    password.clear();
                    done.run();
                });
    }
}
