package deer.client.app;

import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.layout.VBox;

/** Chiede la password di una connessione che non la salva. */
public final class PasswordPrompt {
    /** Una password e se l'utente vuole salvarla nell'archivio del sistema. */
    public record Answer(Secret password, boolean save) {}

    private PasswordPrompt() {}

    /**
     * La password di una connessione: dalla memoria o dall'archivio del
     * sistema, altrimenti chiesta. L'archivio si legge fuori dal thread JavaFX: può fermarsi, per esempio
     * finché l'utente non lo sblocca.
     *
     * @param wanted se la password serve ancora: a un'apertura annullata non si chiede
     * @return vuoto se l'utente annulla, o se non serve più
     */
    public static CompletableFuture<Optional<Secret>> obtain(AppContext app, ConnectionProfile profile,
            BooleanSupplier wanted) {
        return app.inBackground(() -> app.credentials().password(profile)).thenCompose(known -> known.isPresent()
                ? CompletableFuture.completedFuture(known)
                : app.questions().ask(() -> wanted.getAsBoolean() ? ask(profile) : Optional.empty()));
    }

    public static Optional<Secret> ask(ConnectionProfile profile) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("password.title"));
        dialog.setHeaderText(I18n.t("password.header", profile.name(), profile.user()));
        PasswordField field = new PasswordField();
        dialog.getDialogPane().setContent(new VBox(8, new Label(I18n.t("password.label")), field));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Fx.focusOnShow(dialog, field);
        Optional<ButtonType> answer = dialog.showAndWait();
        if (answer.isPresent() && answer.get() == ButtonType.OK) {
            Secret s = Secret.of(field.getText());
            field.clear();
            return Optional.of(s);
        }
        return Optional.empty();
    }

    /** Chiede una password che non è di una connessione, con la scelta di salvarla. */
    public static Optional<Answer> ask(String header, String saveLabel) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("password.title"));
        dialog.setHeaderText(header);
        PasswordField field = new PasswordField();
        javafx.scene.control.CheckBox save = new javafx.scene.control.CheckBox(saveLabel);
        dialog.getDialogPane().setContent(new VBox(8, new Label(I18n.t("password.label")), field, save));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Fx.focusOnShow(dialog, field);
        Optional<ButtonType> answer = dialog.showAndWait();
        if (answer.isPresent() && answer.get() == ButtonType.OK) {
            Answer a = new Answer(Secret.of(field.getText()), save.isSelected());
            field.clear();
            return Optional.of(a);
        }
        field.clear();
        return Optional.empty();
    }
}
