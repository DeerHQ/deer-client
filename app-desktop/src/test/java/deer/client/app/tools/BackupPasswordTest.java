package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.I18n;
import deer.client.core.ConnectionCommand;
import deer.client.core.ConnectionHooks;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BackupPasswordTest {
    @Test
    void laRichiestaDicePercheLaPasswordServe() {
        String text = BackupDialog.passwordRequest(profile(ConnectionOptions.DEFAULTS));
        assertTrue(text.startsWith(I18n.t("tools.backup.askPassword", "ada", "Negozio")), text);
        assertTrue(text.endsWith(I18n.t("tools.backup.whyPassword")), text);
    }

    @Test
    void laPasswordDiUnComandoNonSiConserva() {
        String text = BackupDialog.passwordRequest(profile(ConnectionOptions.DEFAULTS.withHooks(
                new ConnectionHooks(null, null, new ConnectionCommand("cmd-di-prova", 0, "", 0)))));
        assertTrue(text.endsWith(I18n.t("tools.backup.whyCommand")), text);
    }

    private static ConnectionProfile profile(ConnectionOptions options) {
        return new ConnectionProfile("prova-585", "Negozio", "postgresql", "localhost", 5432, "negozio", "ada", "",
                Map.of(), Environment.DEV, "", false, true, false, options);
    }
}
