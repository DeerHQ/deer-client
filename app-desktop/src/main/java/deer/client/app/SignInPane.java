package deer.client.app;

import deer.client.connections.CredentialKeys;
import deer.client.connections.SignInService;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.core.SignIn;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Set;
import java.util.function.Supplier;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;

/** La scheda «Accesso» della finestra di connessione: tipo, identità in uso, «Cambia utente» ed «Esci». */
final class SignInPane {
    private final AppContext app;
    private final String profileId;
    /** Il profilo come è scritto ora nella finestra. */
    private final Supplier<ConnectionProfile> profile;

    private final ComboBox<SignIn.Kind> kind = new ComboBox<>();
    private final TextField authorizationUrl = new TextField();
    private final TextField tokenUrl = new TextField();
    private final TextField clientId = new TextField();
    private final TextField scope = new TextField();
    private final PasswordField secret = new PasswordField();
    private final Label account = new Label();
    private final Button changeUser = new Button(I18n.t("signIn.changeUser"));
    private final Button signOut = new Button(I18n.t("signIn.signOut"));
    private final GridPane grid = new GridPane();
    private boolean busy;
    private final javafx.scene.control.Button certificate =
            new javafx.scene.control.Button(I18n.t("signIn.certificate"));

    SignInPane(AppContext app, String profileId, Supplier<ConnectionProfile> profile) {
        this.app = app;
        this.profileId = profileId;
        this.profile = profile;
        kind.setId("conn-signin-kind");
        account.setId("conn-signin-account");
        account.setWrapText(true);
        kind.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(SignIn.Kind k) {
                if (k == null) {
                    return "";
                }
                String key = "signIn.kind." + k.name();
                return I18n.t(key);
            }

            @Override
            public SignIn.Kind fromString(String text) {
                return null;
            }
        });
        grid.setHgap(8);
        grid.setVgap(8);
        grid.setPadding(new javafx.geometry.Insets(12, 2, 4, 2));
        ColumnConstraints labels = new ColumnConstraints();
        labels.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        ColumnConstraints fields = new ColumnConstraints();
        fields.setHgrow(Priority.ALWAYS);
        grid.getColumnConstraints().addAll(labels, fields);
        row(0, "signIn.kind", kind);
        row(1, "signIn.authorizationUrl", authorizationUrl);
        row(2, "signIn.tokenUrl", tokenUrl);
        row(3, "signIn.clientId", clientId);
        row(4, "signIn.scope", scope);
        row(5, "signIn.secret", secret);
        secret.setPromptText(I18n.t("signIn.secretKept"));
        certificate.visibleProperty().bind(secret.visibleProperty());
        certificate.managedProperty().bind(secret.visibleProperty());
        certificate.setOnAction(e -> chooseCertificate());
        grid.add(certificate, 2, 5);
        grid.add(account, 1, 6);
        grid.add(new HBox(8, changeUser, signOut), 1, 7);
        kind.valueProperty().addListener((o, a, b) -> adapt());
        changeUser.setOnAction(e -> changeUser());
        signOut.setOnAction(e -> {
            if (leave()) {
                adapt();
            }
        });
    }

    private void row(int r, String key, Node field) {
        Label label = new Label(I18n.t(key));
        label.setLabelFor(field);
        label.visibleProperty().bind(field.visibleProperty());
        label.managedProperty().bind(field.visibleProperty());
        field.managedProperty().bind(field.visibleProperty());
        grid.addRow(r, label, field);
    }

    Node node() {
        return grid;
    }

    ComboBox<SignIn.Kind> kindBox() {
        return kind;
    }

    /** Vero se si entra con un gettone: la password non serve. */
    boolean token() {
        return kind.getValue() != null && kind.getValue() != SignIn.Kind.STANDARD;
    }

    void fill(SignIn s) {
        if (kind.getItems().isEmpty()) {
            kind.getItems().setAll(s.kind());
        }
        kind.setValue(s.kind());
        authorizationUrl.setText(s.authorizationUrl());
        tokenUrl.setText(s.tokenUrl());
        clientId.setText(s.clientId());
        scope.setText(s.scope());
        adapt();
    }

    /** I tipi che il motore scelto dichiara. */
    void offer(Set<SignIn.Kind> kinds) {
        SignIn.Kind chosen = kind.getValue();
        kind.getItems().setAll(kinds.stream().sorted().toList());
        kind.setValue(chosen != null && kinds.contains(chosen) ? chosen : SignIn.Kind.STANDARD);
    }

    SignIn value() {
        return !token() ? SignIn.STANDARD : new SignIn(kind.getValue(), authorizationUrl.getText(),
                tokenUrl.getText(), clientId.getText(), scope.getText());
    }

    /** Il certificato prende il posto del segreto, e come quello va solo nell'archivio credenziali. */
    private void chooseCertificate() {
        var file = deer.client.app.shell.FileDialogs.open(
                deer.client.app.shell.FileDialogs.Kind.OTHER, new javafx.stage.FileChooser(),
                grid.getScene().getWindow());
        if (file == null) {
            return;
        }
        Fx.on(app.<String>inBackground(() -> {
            try {
                return deer.client.connections.ClientCertificate.fromPem(java.nio.file.Files.readString(file.toPath()));
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }), value -> {
            secret.setText(value);
            account.setText(I18n.t("signIn.certificateRead", file.getName()));
        }, e -> account.setText(I18n.t("signIn.certificateBad")));
    }

    /** Il segreto scritto vale da subito per la prova; va nell'archivio solo con «OK». */
    void keepSecret(ConnectionProfile p, boolean persist) {
        if (p.options().signIn().kind() != SignIn.Kind.APPLICATION || secret.getText().isEmpty()) {
            return;
        }
        try (Secret typed = Secret.of(secret.getText())) {
            var change = app.signIn().rememberingClientSecret(p, typed, persist);
            if (persist) {
                app.saveCredentials(change, "conn.saveFailed");
                secret.clear();
            }
        }
    }

    /** La finestra si chiude senza salvare. */
    void discard() {
        if (!secret.getText().isEmpty()) {
            app.credentials().forgetSessionSecret(CredentialKeys.signInSecret(profileId));
            secret.clear();
        }
    }

    private void adapt() {
        SignIn.Kind k = kind.getValue();
        boolean browser = k == SignIn.Kind.BROWSER;
        boolean token = token();
        authorizationUrl.setVisible(browser);
        tokenUrl.setVisible(token);
        clientId.setVisible(token);
        scope.setVisible(browser || k == SignIn.Kind.APPLICATION);
        secret.setVisible(k == SignIn.Kind.APPLICATION);
        account.setVisible(token);
        changeUser.setVisible(browser);
        changeUser.setDisable(busy);
        signOut.setVisible(token);
        signOut.setDisable(busy);
        account.setText(app.signIn().status(profileId).map(SignInPane::describe)
                .orElseGet(() -> I18n.t("signIn.none")));
    }

    private static String describe(SignInService.Status s) {
        return I18n.t("signIn.account", s.account(), DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
                .withZone(ZoneId.systemDefault()).format(s.expires()));
    }

    /** Chiude le connessioni e toglie i gettoni: nessuna scheda resta con l'account di prima. */
    private boolean leave() {
        if (!app.sessions().disconnect(profileId)) {
            return false;
        }
        app.saveCredentials(app.signIn().signOut(profileId), "conn.saveFailed");
        return true;
    }

    private void changeUser() {
        ConnectionProfile p = profile.get();
        if (!leave()) {
            return;
        }
        busy = true;
        adapt();
        account.setText(I18n.t("signIn.waiting"));
        var window = grid.getScene().getWindow();
        Fx.on(app.inBackground(() -> {
            java.util.Arrays.fill(app.signIn().token(p, true, () -> !window.isShowing()), '\0');
            return p;
        }), done -> {
            busy = false;
            adapt();
        }, e -> {
            busy = false;
            adapt();
            account.setText("✗ " + Fx.message(e));
        });
    }
}
