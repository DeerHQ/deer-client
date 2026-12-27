package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.TextArea;

/**
 * Le password trovate in un file (un file di password, un URL in un
 * {@code .env}): si salvano nell'archivio delle credenziali del sistema solo
 * dopo una domanda il cui pulsante predefinito è «no», e mai si mostrano.
 */
final class FoundPasswords {
    private FoundPasswords() {}

    /** Un profilo con la password da salvare per lui. */
    record Pending(ConnectionProfile profile, Secret password) {}

    /**
     * Chiede se salvare; il predefinito è «Annulla».
     *
     * @param header la domanda
     * @param lines che cosa si salverebbe: nomi e indirizzi, mai password
     */
    static boolean ask(String header, List<String> lines) {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, "", ButtonType.OK, ButtonType.CANCEL);
        if (Fx.owner() != null) {
            alert.initOwner(Fx.owner());
        }
        alert.setTitle(I18n.t("found.passwords.title"));
        alert.setHeaderText(header);
        TextArea area = new TextArea(String.join("\n", lines));
        area.setEditable(false);
        area.setWrapText(false);
        area.setPrefRowCount(Math.min(12, Math.max(3, lines.size())));
        area.setAccessibleText(I18n.t("found.passwords.list"));
        alert.getDialogPane().setContent(area);
        ((Button) alert.getDialogPane().lookupButton(ButtonType.OK)).setDefaultButton(false);
        ((Button) alert.getDialogPane().lookupButton(ButtonType.CANCEL)).setDefaultButton(true);
        Optional<ButtonType> answer = alert.showAndWait();
        return answer.isPresent() && answer.get() == ButtonType.OK;
    }

    /**
     * Salva le password: il profilo che non aveva «salva password» lo riceve,
     * poi la password va nell'archivio, fuori dal thread JavaFX; se
     * l'archivio la rifiuta lo dice un messaggio.
     *
     * @return quante sono arrivate nell'archivio, quando ha risposto per tutte
     */
    static CompletableFuture<Integer> store(AppContext app, List<Pending> pending) {
        CompletableFuture<Integer> stored = CompletableFuture.completedFuture(0);
        boolean changed = false;
        for (Pending p : pending) {
            if (p.password() == null || p.password().isEmpty()) {
                continue;
            }
            try {
                ConnectionProfile profile = withSavePassword(p.profile());
                if (!p.profile().savePassword()) {
                    app.connections().keep(profile);
                    changed = true;
                }
                var written = app.saveCredentials(app.credentials().remembering(profile, p.password()));
                Fx.on(written, done -> { }, e -> failed(profile, e));
                stored = stored.thenCombine(written.handle((done, e) -> e == null ? 1 : 0), Integer::sum);
            } catch (IOException e) {
                failed(p.profile(), e);
            }
        }
        if (changed) {
            app.saveConnections();
        }
        return stored;
    }

    private static void failed(ConnectionProfile profile, Throwable e) {
        Fx.error(I18n.t("found.passwords.title"), I18n.t("found.passwords.failed", profile.name(), Fx.message(e)));
    }

    /** Il profilo con «salva password». */
    static ConnectionProfile withSavePassword(ConnectionProfile p) {
        return new ConnectionProfile(p.id(), p.name(), p.driverId(), p.host(), p.port(), p.database(), p.user(),
                p.customUrl(), p.properties(), p.environment(), p.folder(), p.readOnly(), p.autoCommit(), true, p.options());
    }
}
