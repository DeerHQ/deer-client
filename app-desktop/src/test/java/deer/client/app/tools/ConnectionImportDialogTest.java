package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.connections.ConnectionImport;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConnectionImportDialogTest {
    @Test
    void ilDialogoMostraPropriQuelCheIlProfiloPortaConSe() {
        ConnectionProfile p = new ConnectionProfile("x", "Ricevuta", "generic", "", 0, "", "",
                "jdbc:esempio:mem:x;INIT=RUNSCRIPT", Map.of("socketFactory", "esempio.Cattiva", "sslpassword", "parola"),
                Environment.DEV, "", false, true, false,
                ConnectionOptions.DEFAULTS.withDriver(List.of("\\\\server\\x.jar", "/opt/y.jar"), "esempio.Driver")
                        .withStartup(List.of("CREATE ALIAS x"), "", ""));
        String text = ConnectionImportDialog.describe(ConnectionImport.inspect(List.of(p), id -> true).getFirst());
        for (String shown : List.of("\\\\server\\x.jar", "/opt/y.jar", "esempio.Driver",
                "jdbc:esempio:mem:x;INIT=RUNSCRIPT", "CREATE ALIAS x", "socketFactory=esempio.Cattiva",
                "sslpassword")) {
            assertTrue(text.contains(shown), shown + " in:\n" + text);
        }
        assertFalse(text.contains("parola"), "il valore di una password non si mostra");
    }
}
