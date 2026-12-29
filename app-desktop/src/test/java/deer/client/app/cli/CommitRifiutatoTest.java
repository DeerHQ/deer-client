package deer.client.app.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Un vincolo differito si controlla alla conferma: se la rifiuta, si dice che le modifiche non ci sono. */
class CommitRifiutatoTest {
    @TempDir
    Path dir;
    private AppDirectories dirs;
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    @BeforeEach
    void prepara() throws Exception {
        dirs = new AppDirectories(dir.resolve("config"), dir.resolve("data"), dir.resolve("cache"),
                dir.resolve("logs"), false);
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("anagrafe.db"));
                var st = c.createStatement()) {
            st.execute("CREATE TABLE comuni (id INTEGER PRIMARY KEY)");
            st.execute("CREATE TABLE sedi (id INTEGER PRIMARY KEY, comune INTEGER REFERENCES comuni(id) "
                    + "DEFERRABLE INITIALLY DEFERRED)");
        }
        ConnectionStore store = new ConnectionStore(dirs.config());
        store.load();
        store.save(new ConnectionProfile("m", "Manuale", "sqlite", "", 0, dir.resolve("anagrafe.db").toString(), "",
                "", Map.of("foreign_keys", "true"), Environment.DEV, "", false, false, false,
                ConnectionOptions.DEFAULTS));
    }

    private String failing(String sql, String... export) throws Exception {
        err.reset();
        Path script = Files.writeString(dir.resolve("sedi.sql"), sql);
        assertEquals(Cli.FAILED, new Cli(() -> new CliContext(dirs, new SessionCredentialStore(), null),
                new PrintStream(new ByteArrayOutputStream()), new PrintStream(err, true, StandardCharsets.UTF_8))
                .run(Stream.concat(Stream.of("run", "--connection", "Manuale", "--script", script.toString()),
                        Stream.of(export)).toList()));
        return err.toString(StandardCharsets.UTF_8);
    }

    private long rows() throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("anagrafe.db"));
                var st = c.createStatement(); var rs = st.executeQuery("SELECT COUNT(*) FROM sedi")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    @Test
    void seIlDatabaseRifiutaLaConfermaDiceCheLeModificheSonoAnnullate() throws Exception {
        String log = failing("INSERT INTO sedi VALUES (1, 8);");
        assertTrue(log.contains("[1/1] ok"), log);
        assertTrue(log.contains("FOREIGN KEY constraint failed"), log);
        assertTrue(log.contains("le modifiche sono state annullate"), log);
        assertEquals(0, rows());
    }

    @Test
    void ancheConUnExportEIlFileDiPrimaResta() throws Exception {
        Path csv = Files.writeString(dir.resolve("sedi.csv"), "righe di ieri");
        String log = failing("INSERT INTO sedi VALUES (1, 8);\nSELECT * FROM sedi;", "--export", csv.toString());
        assertTrue(log.contains("le modifiche sono state annullate"), log);
        assertEquals("righe di ieri", Files.readString(csv));
        assertEquals(0, rows());
    }

    @Test
    void unCommitDelloScriptRestaSalvato() throws Exception {
        String log = failing("INSERT INTO comuni VALUES (8);\nINSERT INTO sedi VALUES (1, 8);\nCOMMIT;\n"
                + "INSERT INTO sedi VALUES (2, 9);");
        assertTrue(log.contains("potrebbero essere già state salvate"), log);
        assertEquals(1, rows());
    }
}
