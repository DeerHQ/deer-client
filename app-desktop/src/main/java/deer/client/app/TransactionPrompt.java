package deer.client.app;

import java.util.Optional;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;

/** Chiede che cosa fare di una transazione aperta: commit, rollback o annulla. */
public final class TransactionPrompt {
    private TransactionPrompt() {}

    /** Vero per commit, falso per rollback, null se l'utente annulla. */
    public static Boolean ask(String connection) {
        ButtonType commit = new ButtonType("Commit", ButtonBar.ButtonData.YES);
        ButtonType rollback = new ButtonType("Rollback", ButtonBar.ButtonData.NO);
        Alert alert = new Alert(Alert.AlertType.WARNING, I18n.t("tx.pending.text", connection), commit, rollback,
                ButtonType.CANCEL);
        alert.initOwner(Fx.owner());
        alert.setTitle(I18n.t("tx.pending.title"));
        alert.setHeaderText(I18n.t("tx.pending.title"));
        // Commit scrive nel database: Invio non lo preme da solo, il pulsante predefinito è Annulla.
        for (ButtonType type : alert.getButtonTypes()) {
            if (alert.getDialogPane().lookupButton(type) instanceof javafx.scene.control.Button b) {
                b.setDefaultButton(type == ButtonType.CANCEL);
            }
        }
        Optional<ButtonType> answer = alert.showAndWait();
        if (answer.isEmpty() || answer.get() == ButtonType.CANCEL) {
            return null;
        }
        return answer.get() == commit;
    }
}
