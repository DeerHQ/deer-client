package deer.client.app.automation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.analysis.composite.CompositeTask;
import deer.client.app.tools.SavedTasks;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.db.ExecutionResult;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import deer.client.sql.SqlFlavor;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Le transazioni di un'attività su un server vero, che dopo un errore
 * rifiuta tutto fino al rollback. Gira solo con {@code DEER_CLIENT_TEST_PG};
 * crea uno schema e lo toglie.
 */
@Tag("servizio")
class AttivitaPostgresIntegrationTest {
    private static final String TABLE = "dcagenda_attivita.clienti";
    private static final String READ = "SELECT nome FROM " + TABLE + " WHERE id = 1";

    @TempDir
    private Path dir;
    private DatabaseSession outside;
    private DatabaseSession editor;
    private DatabaseSession task;
    private TaskEngine engine;

    @BeforeEach
    void open() throws Exception {
        outside = open(true);
        editor = open(false);
        task = open(false);
        run(outside, "DROP SCHEMA IF EXISTS dcagenda_attivita CASCADE");
        run(outside, "CREATE SCHEMA dcagenda_attivita");
        run(outside, "CREATE TABLE " + TABLE + " (id int PRIMARY KEY, nome text)");
        run(outside, "INSERT INTO " + TABLE + " VALUES (1, 'Ada')");
        engine = new TaskEngine(id -> Optional.of(task.profile()), p -> task, new SavedTasks(dir), 100, 100, false)
                .withFlavors(p -> SqlFlavor.POSTGRESQL);
    }

    @AfterEach
    void close() {
        if (editor != null) {
            editor.close();
            task.close();
            run(outside, "DROP SCHEMA IF EXISTS dcagenda_attivita CASCADE");
            outside.close();
        }
    }

    @Test
    void dopoUnErroreDiLetturaIlPassoSeguenteRiesceELEditorRestaComEra() throws Exception {
        run(editor, "UPDATE " + TABLE + " SET nome = 'Prova' WHERE id = 1");
        Path csv = dir.resolve("nomi.csv");
        for (int i = 0; i < 2; i++) {
            engine.execute(CompositeTask.Step.queryExport("pg", READ, csv.toString(), false), line -> { });
            assertTrue(Files.readString(csv).contains("Ada"), Files.readString(csv));
            Path bad = Files.writeString(dir.resolve("rotto.sql"), "SELECT * FROM tabella_inesistente;");
            assertThrows(java.io.IOException.class, () -> engine.execute(
                    CompositeTask.Step.script("pg", bad.toString(), false), line -> { }));
            assertThrows(Exception.class, () -> engine.execute(CompositeTask.Step.queryExport("pg",
                    "SELECT * FROM tabella_inesistente", csv.toString(), false), line -> { }));
            assertTrue(Files.readString(csv).contains("Ada"));
        }
        assertTrue(editor.transactionPending());
        assertEquals("Ada", first(outside));
        editor.rollback().join();
        assertEquals("Ada", first(editor));
    }

    @Test
    void ilRollbackDopoLaQueryEsportataAnnulla() throws Exception {
        Path csv = dir.resolve("nomi.csv");
        String update = "UPDATE " + TABLE + " SET nome = 'Prova' WHERE id = 1;\n";
        assertEquals(0, engine.runScript(task.profile(), update + READ + ";\nROLLBACK;", csv, line -> { }).failed());
        assertTrue(Files.readString(csv).contains("Prova"));
        assertEquals("Ada", first(outside));
        var failed = engine.runScript(task.profile(), update + "COMMIT;\nSELECT 1/0;", null, line -> { });
        assertEquals(new TaskEngine.ScriptResult(1, ScriptChanges.State.MAYBE_SAVED), failed);
        assertEquals("Prova", first(outside));
    }

    @Test
    void unBeginInAutoCommitNonRestaApertoDopoUnErrore() throws Exception {
        task.setAutoCommit(true).join();
        String begin = "BEGIN;\nUPDATE " + TABLE + " SET nome = 'Prova' WHERE id = 1;\n";
        assertThrows(TaskEngine.RefusedException.class, () -> engine.runScript(task.profile(),
                begin + READ + ";\nROLLBACK;", dir.resolve("no.csv"), line -> { }));
        assertFalse(Files.exists(dir.resolve("no.csv")));
        assertEquals(1, engine.runScript(task.profile(), begin + "SELECT 1/0;", null, line -> { }).failed());
        assertEquals("Ada", first(task));
        assertEquals("Ada", first(outside));
    }

    private DatabaseSession open(boolean autoCommit) throws Exception {
        String url = System.getenv("DEER_CLIENT_TEST_PG");
        assumeTrue(url != null && !url.isBlank(), "DEER_CLIENT_TEST_PG non impostato");
        URI u = URI.create(url);
        ConnectionProfile profile = new ConnectionProfile("pg", "prova", "postgresql", u.getHost(), u.getPort(),
                u.getPath().substring(1), u.getUserInfo(), "", Map.of(), Environment.DEV, "", false, autoCommit,
                false);
        try (Secret pw = Secret.of(System.getenv().getOrDefault("DEER_CLIENT_TEST_PG_PASSWORD", ""))) {
            return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir)).open(profile, pw);
        }
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static String first(DatabaseSession s) {
        var rows = (ExecutionResult.Rows) s.execute(READ, ExecutionOptions.DEFAULT).join();
        return String.valueOf(rows.rows().getFirst().getFirst());
    }
}
