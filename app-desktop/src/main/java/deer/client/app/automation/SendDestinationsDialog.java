package deer.client.app.automation;

import deer.client.analysis.send.SendDestination;
import deer.client.analysis.send.SendStore;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.tools.AdminGuard;
import deer.client.app.ui.A11y;
import deer.client.connections.CredentialService;
import deer.client.core.Secret;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import javafx.collections.FXCollections;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;

/** Le destinazioni di invio per posta o SFTP: nuove sono spente. La password va nell'archivio credenziali. */
final class SendDestinationsDialog {

    private SendDestinationsDialog() {}

    static void show(AppContext app) {
        String title = I18n.t("send.manage");
        if (AdminGuard.policy().forbidSending()) {
            Fx.error(title, I18n.t("send.forbidden"));
            return;
        }
        SendStore store = new SendStore(app.platform().directories().config());
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return store.all();
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, app.background()), all -> edit(app, store, all), e -> Fx.error(title, e));
    }

    private static void edit(AppContext app, SendStore store, List<SendDestination> all) {
        String title = I18n.t("send.manage");
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(title);
        dialog.setHeaderText(I18n.t("send.header"));
        ComboBox<String> name = A11y.name(new ComboBox<>(FXCollections.observableArrayList(
                all.stream().map(SendDestination::name).toList())), I18n.t("comp.name"));
        name.setEditable(true);
        ComboBox<SendDestination.Kind> kind = A11y.name(new ComboBox<>(FXCollections.observableArrayList(
                SendDestination.Kind.values())), I18n.t("comp.kind"));
        kind.setValue(SendDestination.Kind.MAIL);
        TextField host = field("send.host");
        TextField port = field("send.port");
        TextField user = field("send.user");
        PasswordField password = A11y.name(new PasswordField(), I18n.t("send.password"));
        password.setPromptText(I18n.t("send.password.keep"));
        CheckBox tls = new CheckBox(I18n.t("send.implicitTls"));
        TextField from = field("send.from");
        TextField recipients = field("send.recipients");
        TextField directory = field("send.directory");
        TextField privateKey = field("send.key");
        CheckBox enabled = new CheckBox(I18n.t("send.enabled"));
        CheckBox delete = new CheckBox(I18n.t("an.delete"));
        name.getSelectionModel().selectedItemProperty().addListener((o, a, v) -> all.stream()
                .filter(d -> d.name().equals(v)).findFirst().ifPresent(d -> {
                    kind.setValue(d.kind());
                    host.setText(d.host());
                    port.setText(d.port() == 0 ? "" : String.valueOf(d.port()));
                    user.setText(d.user());
                    tls.setSelected(d.implicitTls());
                    from.setText(d.from());
                    recipients.setText(String.join(", ", d.recipients()));
                    directory.setText(d.directory());
                    privateKey.setText(d.privateKey());
                    enabled.setSelected(d.enabled());
                }));
        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(6);
        int r = 0;
        grid.addRow(r++, new Label(I18n.t("comp.name")), name);
        grid.addRow(r++, new Label(I18n.t("comp.kind")), kind);
        grid.addRow(r++, new Label(I18n.t("send.host")), host);
        grid.addRow(r++, new Label(I18n.t("send.port")), port);
        grid.addRow(r++, new Label(I18n.t("send.user")), user);
        grid.addRow(r++, new Label(I18n.t("send.password")), password);
        grid.addRow(r++, new Label(), tls);
        grid.addRow(r++, new Label(I18n.t("send.from")), from);
        grid.addRow(r++, new Label(I18n.t("send.recipients")), recipients);
        grid.addRow(r++, new Label(I18n.t("send.directory")), directory);
        grid.addRow(r++, new Label(I18n.t("send.key")), privateKey);
        grid.addRow(r++, new Label(), enabled);
        grid.addRow(r, new Label(), delete);
        dialog.getDialogPane().setContent(grid);
        ButtonType save = new ButtonType(I18n.t("an.save"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) != save) {
            return;
        }
        String chosen = name.getEditor().getText().strip();
        if (chosen.isEmpty()) {
            return;
        }
        int number = port.getText().strip().matches("\\d{1,5}") ? Integer.parseInt(port.getText().strip()) : 0;
        SendDestination made = new SendDestination(chosen, kind.getValue(), host.getText(), number, user.getText(),
                tls.isSelected(), from.getText(),
                Arrays.stream(recipients.getText().split("[,;]")).map(String::strip).filter(s -> !s.isEmpty())
                        .toList(), directory.getText(), privateKey.getText(), enabled.isSelected());
        CredentialService credentials = app.credentials();
        // La password lascia subito il campo; l'archivio si scrive fuori dal thread dell'interfaccia.
        CredentialService.Change change;
        if (delete.isSelected()) {
            change = credentials.forgettingSecret(made.secretKey());
        } else if (password.getText().isEmpty()) {
            change = () -> { };
        } else {
            try (Secret secret = Secret.of(password.getText())) {
                change = credentials.rememberingSecret(made.secretKey(), secret, true);
            }
        }
        password.clear();
        boolean remove = delete.isSelected();
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                change.write();
                if (remove) {
                    store.delete(made.name());
                } else {
                    store.save(made);
                }
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }, app.background()), v -> { }, e -> Fx.error(title, e));
    }

    private static TextField field(String key) {
        String label = I18n.t(key);
        return A11y.name(new TextField(), label);
    }
}
