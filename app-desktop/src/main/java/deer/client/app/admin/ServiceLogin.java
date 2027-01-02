package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.connections.CredentialKeys;
import deer.client.core.Secret;
import javafx.scene.control.CheckBox;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;

/**
 * Indirizzo, utente e password di un servizio collegato a una connessione (server analitico o dei rapporti): si
 * ricordano solo se l'utente lo chiede, e solo nel portachiavi.
 */
final class ServiceLogin {

    private final AppContext app;
    private final String key;
    private final CheckBox remember = new CheckBox(I18n.t("service.remember"));

    ServiceLogin(AppContext app, String service, String profileId) {
        this.app = app;
        this.key = CredentialKeys.service(service, profileId);
    }

    CheckBox remember() {
        return remember;
    }

    /** Riempie i campi con ciò che si era ricordato, se l'utente non ha già scritto. */
    void load(TextField url, TextField user, PasswordField password) {
        String initial = url.getText();
        Fx.on(app.inBackground(() -> app.credentials().secret(key)), found -> found.ifPresent(secret -> {
            String[] parts = secret.reveal().split("\n", 3);
            secret.close();
            if (parts.length == 3 && url.getText().equals(initial) && user.getText().isEmpty()) {
                url.setText(parts[0]);
                user.setText(parts[1]);
                password.setText(parts[2]);
                remember.setSelected(true);
            }
        }), e -> { });
    }

    /** Alla connessione: ricorda, o dimentica se la casella è stata tolta. */
    void save(String url, String user, String password) {
        if (remember.isSelected()) {
            try (Secret secret = Secret.of(url + "\n" + user + "\n" + password)) {
                app.saveCredentials(app.credentials().rememberingSecret(key, secret, true), "conn.saveFailed");
            }
        } else {
            app.saveCredentials(app.credentials().forgettingSecret(key), "conn.saveFailed");
        }
    }
}
