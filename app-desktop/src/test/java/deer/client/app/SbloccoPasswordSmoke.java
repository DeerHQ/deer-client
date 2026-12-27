package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.fx;

import deer.client.app.tools.MasterPasswordDialog;
import deer.client.connections.CredentialService;
import deer.client.connections.MasterPassword;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.PasswordField;

/**
 * I passi di «finestre-ferme» per lo sblocco della password principale:
 * ricavare la chiave è lento apposta, e il thread JavaFX non lo aspetta.
 */
final class SbloccoPasswordSmoke {
    private static final String RIGHT = "una password lunga";

    private final AppContext app;
    private final ProvaFile prova;

    SbloccoPasswordSmoke(AppContext app, ProvaFile prova) {
        this.app = app;
        this.prova = prova;
    }

    void steps() throws Exception {
        Path dir = Files.createTempDirectory("sblocco");
        MasterPassword master = new MasterPassword(dir);
        new CredentialService(app.platform().credentials(), master).enableMasterPassword(RIGHT.toCharArray(),
                List.of());
        master.lock();
        Dialog<ButtonType> dialog = fx(() -> {
            Dialog<ButtonType> d = MasterPasswordDialog.unlockDialog(master);
            d.show();
            return d;
        });
        prova.check(!answer(dialog, master, "sbagliata"), "una password sbagliata sblocca");
        prova.check(await(() -> fx(() -> I18n.t("mp.unlock.retry").equals(dialog.getHeaderText())
                && !field(dialog).isDisabled() && field(dialog).getText().isEmpty())),
                "dopo una password sbagliata la finestra non la chiede di nuovo");

        prova.check(!answer(dialog, master, RIGHT), "la chiave si ricava sul thread JavaFX");
        prova.check(await(() -> fx(() -> master.unlocked() && !dialog.isShowing())),
                "con la password giusta la finestra non sblocca e non si chiude");
        prova.check(fx(() -> field(dialog).getText().isEmpty()), "la password resta nel campo");
    }

    /** Preme OK e dice se la chiave c'è già: vero solo se la si è ricavata dentro il clic. */
    private static boolean answer(Dialog<ButtonType> dialog, MasterPassword master, String password) throws Exception {
        return fx(() -> {
            field(dialog).setText(password);
            ((Button) dialog.getDialogPane().lookupButton(ButtonType.OK)).fire();
            return master.unlocked();
        });
    }

    private static PasswordField field(Dialog<ButtonType> dialog) {
        return (PasswordField) dialog.getDialogPane().lookup("#mp-unlock");
    }
}
