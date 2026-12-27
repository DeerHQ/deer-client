package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.NativeTool;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.NativeCommand;
import deer.client.engine.NativeToolRunner;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Backup e ripristino con i programmi veri di MySQL e MariaDB. La cartella con i programmi è
 * {@code DEER_CLIENT_TEST_TOOLS}, come la «Cartella degli strumenti» della finestra: senza, la prova si salta.
 */
@Tag(LiveEngine.TAG)
class LiveNativeToolsTest {
    private static final ExecutionOptions YES = ExecutionOptions.DEFAULT.confirm();
    private static final String COPY = "dc_ripristino";

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, YES).join();
    }

    private static void run(NativeTool tool, ConnectionProfile profile, Path file) throws Exception {
        List<String> output = Collections.synchronizedList(new ArrayList<>());
        int code = exitCode(tool, profile, file, output);
        assertEquals(0, code, tool.program() + "\n" + String.join("\n", output));
    }

    private static int exitCode(NativeTool tool, ConnectionProfile profile, Path file, List<String> output)
            throws Exception {
        Path exe = NativeCommand.locate(tool, Path.of(System.getenv("DEER_CLIENT_TEST_TOOLS"))).orElseThrow();
        String password = System.getenv("DEER_CLIENT_TEST_ENGINE_PASSWORD");
        return new NativeToolRunner().start(NativeCommand.build(tool, exe, profile, 3306, file,
                password == null ? null : password.toCharArray()), output::add).join();
    }

    @Test
    void ilBackupSiRipristinaInUnAltroDatabase(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("mysql") || engine.id().equals("mariadb"), "le prove sono di MySQL e MariaDB");
        String tools = System.getenv("DEER_CLIENT_TEST_TOOLS");
        assumeTrue(tools != null && !tools.isBlank(), "DEER_CLIENT_TEST_TOOLS non impostato");
        ConnectionProfile from = engine.profile();
        ConnectionProfile to = new ConnectionProfile(from.id(), from.name(), from.driverId(), from.host(),
                from.port(), COPY, from.user(), "", from.properties(), from.environment(), "", false, true, false);
        Path file = dir.resolve("copia di prova.sql");
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin plugin = s.plugin();
            LiveEngine.attempt(s, "DROP TABLE dc_ordini");
            LiveEngine.attempt(s, "DROP PROCEDURE dc_conta");
            LiveEngine.attempt(s, "DROP DATABASE " + COPY);
            exec(s, "CREATE DATABASE " + COPY);
            exec(s, "CREATE TABLE dc_ordini (id INT PRIMARY KEY, nota VARCHAR(40), dati BLOB) CHARACTER SET utf8mb4");
            exec(s, "INSERT INTO dc_ordini VALUES (1, 'caffè 🌱', x'00ff0d0a'), (2, NULL, NULL)");
            exec(s, "CREATE PROCEDURE dc_conta() SELECT COUNT(*) FROM dc_ordini");
            exec(s, "CREATE TRIGGER dc_prima BEFORE INSERT ON dc_ordini FOR EACH ROW SET NEW.nota = UPPER(NEW.nota)");
            try {
                run(plugin.backupTool().orElseThrow(), from, file);
                assertFalse(plugin.interruptedBackup(file), "il backup è intero");
                run(plugin.restoreTool(from, file).orElseThrow(), to, file);
                String rows = "SELECT id, nota, HEX(dati) FROM ";
                assertEquals(LiveEngine.rows(s, rows + "dc_ordini ORDER BY id"),
                        LiveEngine.rows(s, rows + COPY + ".dc_ordini ORDER BY id"));
                assertEquals(List.of(List.of("dc_conta")), LiveEngine.rows(s, "SELECT ROUTINE_NAME FROM "
                        + "information_schema.ROUTINES WHERE ROUTINE_SCHEMA = '" + COPY + "'"));
                assertEquals(List.of(List.of("dc_prima")), LiveEngine.rows(s, "SELECT TRIGGER_NAME FROM "
                        + "information_schema.TRIGGERS WHERE TRIGGER_SCHEMA = '" + COPY + "'"));
            } finally {
                LiveEngine.attempt(s, "DROP TABLE dc_ordini");
                LiveEngine.attempt(s, "DROP PROCEDURE dc_conta");
                LiveEngine.attempt(s, "DROP DATABASE " + COPY);
            }
        }
    }

    /** Il client di MariaDB, da solo, prosegue dopo un errore ed esce con 0. */
    @Test
    void unRipristinoConUnErroreSiFermaEFallisce(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("mysql") || engine.id().equals("mariadb"), "le prove sono di MySQL e MariaDB");
        String tools = System.getenv("DEER_CLIENT_TEST_TOOLS");
        assumeTrue(tools != null && !tools.isBlank(), "DEER_CLIENT_TEST_TOOLS non impostato");
        Path file = Files.writeString(dir.resolve("incompleto.sql"), """
                CREATE TABLE dc_passi(id INT PRIMARY KEY);
                INSERT INTO dc_passi(id) VALUES (1);
                INSERT INTO dc_assente(id) VALUES (2);
                INSERT INTO dc_passi(id) VALUES (3);
                """);
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE dc_passi");
            try {
                List<String> output = Collections.synchronizedList(new ArrayList<>());
                assertEquals(1, exitCode(s.plugin().restoreTool(engine.profile(), file).orElseThrow(),
                        engine.profile(), file, output), String.join("\n", output));
                assertTrue(String.join("\n", output).contains("dc_assente"), String.join("\n", output));
                assertEquals(1, LiveEngine.rows(s, "SELECT id FROM dc_passi").size());
            } finally {
                LiveEngine.attempt(s, "DROP TABLE dc_passi");
            }
        }
    }
}
