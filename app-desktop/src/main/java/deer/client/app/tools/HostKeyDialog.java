package deer.client.app.tools;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.automation.Notifications;
import deer.client.engine.HostKeyPrompt;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import javafx.application.Platform;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;

/**
 * Chiede se fidarsi della chiave di un server SSH mai visto, mostrandone
 * l'impronta. Il pulsante predefinito è «Non fidarti»: la chiave entra in
 * {@code known_hosts} solo con una scelta esplicita.
 */
public final class HostKeyDialog {
    private HostKeyDialog() {}

    /**
     * Mostra la domanda e aspetta la risposta. Si può chiamare da qualunque
     * thread: fuori dal thread di JavaFX aspetta che l'utente risponda.
     *
     * @return vero se l'utente si fida della chiave
     */
    public static boolean ask(String host, int port, String keyType, String fingerprint) {
        if (Platform.isFxApplicationThread()) {
            return show(host, port, keyType, fingerprint);
        }
        CompletableFuture<Boolean> answer = new CompletableFuture<>();
        try {
            Platform.runLater(() -> {
                try {
                    answer.complete(show(host, port, keyType, fingerprint));
                } catch (RuntimeException e) {
                    answer.complete(false);
                }
            });
        } catch (IllegalStateException e) {
            // JavaFX non è partito: nessuno può rispondere, quindi no.
            return false;
        }
        return answer.join();
    }

    /** {@link #ask} per le connessioni, con l'avviso se la chiave accettata non si è potuta registrare. */
    public static HostKeyPrompt prompt() {
        return new HostKeyPrompt() {
            @Override
            public boolean accept(String host, int port, String keyType, String fingerprint) {
                return ask(host, port, keyType, fingerprint);
            }

            @Override
            public void notRecorded(String host, int port, Path knownHosts, Throwable error) {
                Notifications.notify(Notifications.Level.WARNING, I18n.t("ssh.hostKey.notRecorded.title"),
                        I18n.t("ssh.hostKey.notRecorded", host + ":" + port, knownHosts));
            }
        };
    }

    private static boolean show(String host, int port, String keyType, String fingerprint) {
        ButtonType trust = new ButtonType(I18n.t("ssh.hostKey.trust"), ButtonBar.ButtonData.OTHER);
        ButtonType refuse = new ButtonType(I18n.t("ssh.hostKey.refuse"), ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert alert = new Alert(Alert.AlertType.WARNING, message(host, port, keyType, fingerprint), refuse, trust);
        alert.initOwner(Fx.owner());
        alert.setTitle(I18n.t("ssh.hostKey.title"));
        alert.setHeaderText(I18n.t("ssh.hostKey.header", host + ":" + port));
        alert.setResizable(true);
        ((javafx.scene.control.Button) alert.getDialogPane().lookupButton(refuse)).setDefaultButton(true);
        ((javafx.scene.control.Button) alert.getDialogPane().lookupButton(trust)).setDefaultButton(false);
        Optional<ButtonType> answer = alert.showAndWait();
        return answer.isPresent() && answer.get() == trust;
    }

    /** Il testo della domanda: tipo e impronta della chiave, e che cosa farne. */
    public static String message(String host, int port, String keyType, String fingerprint) {
        return I18n.t("ssh.hostKey.message", host + ":" + port, keyType, fingerprint);
    }
}
