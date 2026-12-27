package deer.client.app.network;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.DatabasePlugin;
import java.util.Optional;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextArea;
import javafx.scene.layout.VBox;

/**
 * La password è scaduta: mostra come il plugin la cambia (l'istruzione, con
 * la password nascosta, o la nuova password data all'accesso) e chiede la
 * password nuova due volte. Il cambio lo esegue
 * {@link deer.client.engine.ConnectionFactory#changeExpiredPassword}.
 */
public final class ChangePasswordDialog {
    private ChangePasswordDialog() {}

    /** Ciò che il plugin eseguirà, con la password al posto di asterischi. */
    public static String preview(DatabasePlugin plugin, ConnectionProfile profile) {
        char[] masked = "********".toCharArray();
        Optional<String> sql = plugin.changePasswordSql(profile.user(), masked);
        if (sql.isPresent()) {
            return sql.get();
        }
        return plugin.changePasswordProperties(masked).isEmpty() ? "" : I18n.t("conn.expired.atLogin");
    }

    /** Chiede la password nuova; vuoto se l'utente annulla. */
    public static Optional<Secret> ask(DatabasePlugin plugin, ConnectionProfile profile) {
        Dialog<ButtonType> dialog = build(plugin, profile);
        PasswordField next = (PasswordField) dialog.getDialogPane().lookup("#expired-new");
        PasswordField again = (PasswordField) dialog.getDialogPane().lookup("#expired-repeat");
        Optional<ButtonType> answer = dialog.showAndWait();
        try {
            if (answer.isPresent() && answer.get() == ButtonType.OK) {
                return Optional.of(Secret.of(next.getText()));
            }
            return Optional.empty();
        } finally {
            next.clear();
            again.clear();
        }
    }

    /** La finestra, non ancora mostrata; i campi hanno gli id {@code expired-new} e {@code expired-repeat}. */
    public static Dialog<ButtonType> build(DatabasePlugin plugin, ConnectionProfile profile) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("conn.expired.title"));
        dialog.setHeaderText(I18n.t("conn.expired.header", profile.user(), profile.name()));
        PasswordField next = new PasswordField();
        next.setId("expired-new");
        PasswordField again = new PasswordField();
        again.setId("expired-repeat");
        TextArea sql = new TextArea(preview(plugin, profile));
        sql.setEditable(false);
        sql.setWrapText(true);
        sql.setPrefRowCount(3);
        sql.setId("expired-sql");
        Label hint = new Label(I18n.t("conn.expired.hint"));
        hint.setWrapText(true);
        hint.setMaxWidth(480);
        dialog.getDialogPane().setContent(new VBox(8, hint, sql, new Label(I18n.t("conn.expired.new")), next,
                new Label(I18n.t("conn.expired.repeat")), again));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Button ok = (Button) dialog.getDialogPane().lookupButton(ButtonType.OK);
        ok.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(
                () -> next.getText().isEmpty() || !next.getText().equals(again.getText()), next.textProperty(),
                again.textProperty()));
        Fx.focusOnShow(dialog, next);
        return dialog;
    }
}
