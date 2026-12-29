package deer.client.app.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.connections.ConnectionStore;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.platform.AppDirectories;
import deer.client.platform.common.SessionCredentialStore;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Un'istruzione fallita che lascia una parte delle righe: chi rilancia lo script deve saperlo. */
class ScritturaParzialeCliTest {
    @TempDir
    Path dir;
    private AppDirectories dirs;
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    @BeforeEach
    void prepara() throws Exception {
        dirs = new AppDirectories(dir.resolve("config"), dir.resolve("data"), dir.resolve("cache"),
                dir.resolve("logs"), false);
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("vendite.db"));
                var st = c.createStatement()) {
            st.execute("CREATE TABLE ordini (id INTEGER PRIMARY KEY)");
            st.execute("INSERT INTO ordini VALUES (2)");
        }
        ConnectionStore store = new ConnectionStore(dirs.config());
        store.load();
        for (boolean auto : new boolean[] {true, false}) {
            store.save(new ConnectionProfile(auto ? "a" : "m", auto ? "Auto" : "Manuale", "sqlite", "", 0,
                    dir.resolve("vendite.db").toString(), "", "", Map.of(), Environment.DEV, "", false, auto, false,
                    ConnectionOptions.DEFAULTS));
        }
    }

    private String failing(String connection, String sql) throws Exception {
        err.reset();
        Path script = Files.writeString(dir.resolve("ordini.sql"), sql);
        assertEquals(Cli.FAILED, new Cli(() -> new CliContext(dirs, new SessionCredentialStore(), null),
                new PrintStream(new ByteArrayOutputStream()), new PrintStream(err, true, StandardCharsets.UTF_8))
                .run(List.of("run", "--connection", connection, "--script", script.toString())));
        return err.toString(StandardCharsets.UTF_8);
    }

    private long rows() throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("vendite.db"));
                var st = c.createStatement(); var rs = st.executeQuery("SELECT COUNT(*) FROM ordini")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    @Test
    void inAutoCommitDiceCheAlcuneModifichePossonoEssereSalvate() throws Exception {
        String log = failing("Auto", "SELECT COUNT(*) FROM ordini;\nINSERT OR FAIL INTO ordini VALUES (1), (2), (3);\n"
                + "INSERT INTO ordini VALUES (4);");
        assertTrue(log.contains("potrebbero essere già state salvate"), log);
        assertEquals(2, rows());
    }

    @Test
    void inCommitManualeDiceCheSonoStateAnnullate() throws Exception {
        String log = failing("Manuale", "INSERT OR FAIL INTO ordini VALUES (1), (2), (3);");
        assertTrue(log.contains("le modifiche sono state annullate"), log);
        assertEquals(1, rows());
    }

    @Test
    void senzaRigheRimasteNonParlaDiModifiche() throws Exception {
        String log = failing("Auto", "INSERT INTO ordini VALUES (1), (2), (3);");
        assertFalse(log.contains("modifiche"), log);
        assertEquals(1, rows());
    }
}
