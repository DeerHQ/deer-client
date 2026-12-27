package deer.client.app.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.connections.ConnectionStore;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.ReadOnlyMode;
import deer.client.platform.AppDirectories;
import deer.client.platform.common.SessionCredentialStore;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** La riga di comando legge l'interruttore «Solo lettura» dell'applicazione dalla stessa cartella. */
class CliSolaLetturaTest {

    @AfterEach
    void spegni() {
        ReadOnlyMode.reset();
    }

    @Test
    void conSoloLetturaAccesoNelleImpostazioniLoScriptNonScrive(@TempDir Path dir) throws Exception {
        AppDirectories dirs = new AppDirectories(dir.resolve("config"), dir.resolve("data"), dir.resolve("cache"),
                dir.resolve("logs"), false);
        Path db = dir.resolve("negozio.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY, citta TEXT)");
            st.execute("INSERT INTO clienti (citta) VALUES ('Londra')");
        }
        ConnectionStore store = new ConnectionStore(dirs.config());
        store.load();
        store.save(new ConnectionProfile("dev", "Negozio", "sqlite", "", 0, db.toString(), "", "", Map.of(),
                Environment.DEV, "", false, true, false, ConnectionOptions.DEFAULTS));
        // L'interfaccia accende l'interruttore e lo salva nella cartella di configurazione.
        ReadOnlyMode.open(dirs.config());
        ReadOnlyMode.set(true);
        ReadOnlyMode.reset();

        Path script = dir.resolve("modifica.sql");
        Files.writeString(script, "UPDATE clienti SET citta = 'Roma' WHERE id = 1;");
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = new Cli(() -> new CliContext(dirs, new SessionCredentialStore(), null),
                new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8))
                .run(List.of("run", "--connection", "Negozio", "--script", script.toString(), "--yes-i-know"));
        String text = err.toString(StandardCharsets.UTF_8);
        assertEquals(Cli.REFUSED, code, text);
        assertTrue(text.contains("Solo lettura"), text);
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db); Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT citta FROM clienti WHERE id = 1")) {
            rs.next();
            assertEquals("Londra", rs.getString(1));
        }
    }
}
