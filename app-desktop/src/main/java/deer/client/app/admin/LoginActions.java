package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.LoginAction;
import deer.client.db.admin.LoginSpec;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.util.StringConverter;

/** I pulsanti dell'elenco degli accessi del server. */
final class LoginActions {
    private LoginActions() {}

    static List<Node> buttons(AppContext app, ConnectionProfile profile, AdminDialect admin,
            Supplier<Optional<String>> selected, Consumer<String> openInEditor, Runnable done) {
        Button add = new Button(I18n.t("admin.login.new"));
        add.setOnAction(e -> create(app, profile, admin, openInEditor, done));
        List<Node> out = new java.util.ArrayList<>(List.of(add));
        for (LoginAction action : LoginAction.values()) {
            String key = "admin.login." + action.name();
            Button b = new Button(I18n.t(key));
            b.setOnAction(e -> selected.get()
                    .ifPresent(login -> act(app, profile, admin, action, login, openInEditor, done)));
            out.add(b);
        }
        if (!admin.principalActions().isEmpty()) {
            Button other = new Button(I18n.t("admin.principal.button"));
            other.setOnAction(e -> PrincipalDialog.show(app, profile, admin, openInEditor, done));
            out.add(other);
        }
        return out;
    }

    private static void act(AppContext app, ConnectionProfile profile, AdminDialect admin, LoginAction action,
            String login, Consumer<String> openInEditor, Runnable done) {
        TextField user = new TextField();
        boolean named = action == LoginAction.CREATE_USER || action == LoginAction.MAP_USER;
        GridPane form = new GridPane();
        form.setHgap(8);
        if (named) {
            user.setText(login);
            Label label = new Label(I18n.t("admin.role.user"));
            label.setLabelFor(user);
            form.addRow(0, label, user);
        }
        String key = "admin.login." + action.name();
        AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t(key) + " " + login,
                I18n.t("admin.login.header"), named ? form : null,
                () -> admin.loginAction(action, login, user.getText()), List.of(user.textProperty())),
                openInEditor, done);
    }

    private static void create(AppContext app, ConnectionProfile profile, AdminDialect admin,
            Consumer<String> openInEditor, Runnable done) {
        TextField name = new TextField();
        ComboBox<LoginSpec.Kind> kind = new ComboBox<>();
        kind.getItems().setAll(admin.loginKinds());
        kind.setConverter(new StringConverter<>() {
            @Override
            public String toString(LoginSpec.Kind k) {
                if (k == null) {
                    return "";
                }
                String key = "admin.login.kind." + k.name();
                return I18n.t(key);
            }

            @Override
            public LoginSpec.Kind fromString(String text) {
                return null;
            }
        });
        kind.getSelectionModel().selectFirst();
        PasswordField password = new PasswordField();
        password.disableProperty().bind(kind.valueProperty().isNotEqualTo(LoginSpec.Kind.PASSWORD));
        TextField certificate = new TextField();
        certificate.disableProperty().bind(kind.valueProperty().isNotEqualTo(LoginSpec.Kind.CERTIFICATE));
        TextField database = new TextField();
        TextField language = new TextField();
        GridPane form = new GridPane();
        form.setHgap(8);
        form.setVgap(6);
        String[] keys = {"objects.name", "admin.login.kind", "admin.role.password", "admin.login.certificate",
            "admin.login.database", "admin.login.language"};
        Node[] fields = {name, kind, password, certificate, database, language};
        for (int i = 0; i < keys.length; i++) {
            String key = keys[i];
            Label label = new Label(I18n.t(key));
            label.setLabelFor(fields[i]);
            form.addRow(i, label, fields[i]);
        }
        AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t("admin.login.newTitle"),
                I18n.t("admin.login.header"), form, () -> {
                    if (name.getText().isBlank()
                            || kind.getValue() == LoginSpec.Kind.PASSWORD && password.getText().isEmpty()) {
                        return List.of();
                    }
                    try (Secret secret = password.getText().isEmpty() ? null : Secret.of(password.getText())) {
                        AdminStatement s = admin.createLogin(new LoginSpec(name.getText(), kind.getValue(), secret,
                                certificate.getText(), database.getText(), language.getText()));
                        return List.of(s);
                    }
                }, List.of(name.textProperty(), kind.valueProperty(), password.textProperty(),
                        certificate.textProperty(), database.textProperty(), language.textProperty())),
                openInEditor, () -> {
                    password.clear();
                    done.run();
                });
    }
}
