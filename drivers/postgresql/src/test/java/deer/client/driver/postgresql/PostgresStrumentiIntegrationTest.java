package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.IsolationLevel;
import deer.client.core.Secret;
import deer.client.db.ExecutionResult;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.NativeCommand;
import deer.client.engine.NativeToolRunner;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Lock, statistiche, isolamento, modalità smart e backup/ripristino con
 * pg_dump e psql su un PostgreSQL vero (le stesse variabili di
 * {@link PostgresIntegrationTest}; pg_dump e psql nel PATH).
 */
@org.junit.jupiter.api.Tag("servizio")
class PostgresStrumentiIntegrationTest {

    private static ConnectionProfile profile(URI u) {
        return PostgresIntegrationTest.profile(u.getHost(), u.getPort(), u.getPath().substring(1), u.getUserInfo(),
                true);
    }

    @Test
    void lockStatisticheEIsolamentoSuUnServerVero(@TempDir Path dir) throws Exception {
        URI u = PostgresIntegrationTest.server();
        ConnectionProfile p = profile(u).withOptions(profile(u).options().withSmartCommit(true));
        try (Secret pw = PostgresIntegrationTest.password(); DatabaseSession s = PostgresIntegrationTest.open(p, pw,
                dir)) {
            var plugin = s.plugin();
            var locks = s.metadata().query(plugin.locksQuery().orElseThrow(), 100).join();
            assertFalse(locks.columns().isEmpty());
            var stats = s.metadata().query(plugin.statsQuery().orElseThrow(), 1).join();
            assertEquals(1, stats.rows().size());
            assertTrue(Double.parseDouble(stats.rows().getFirst().get(0)) >= 1, "almeno questa sessione");
            Double.parseDouble(stats.rows().getFirst().get(1));
            Double.parseDouble(stats.rows().getFirst().get(2));

            s.setIsolation(IsolationLevel.SERIALIZABLE).join();
            assertEquals(IsolationLevel.SERIALIZABLE, s.currentIsolation().join());
            var r = (ExecutionResult.Rows) s.execute("SHOW transaction_isolation", ExecutionOptions.DEFAULT).join();
            assertEquals("serializable", r.rows().getFirst().getFirst());

            s.execute("CREATE TEMP TABLE prova_smart (n int)", ExecutionOptions.DEFAULT).join();
            assertTrue(s.hasOpenTransaction(), "anche il DDL è una modifica: su PostgreSQL è transazionale");
            s.commit().join();
            assertFalse(s.hasOpenTransaction());
            assertTrue(s.isAutoCommit(), "dopo il commit si torna al commit automatico");
            s.execute("INSERT INTO prova_smart VALUES (1)", ExecutionOptions.DEFAULT).join();
            assertTrue(s.hasOpenTransaction(), "la modalità smart apre la transazione alla prima modifica");
            assertEquals(1, s.transactionLog().size());
            s.rollback().join();
            assertFalse(s.hasOpenTransaction());
            assertTrue(s.isAutoCommit());
        }
    }

    @Test
    void pgDumpEPsqlFannoBackupERipristinoConLaPasswordNellAmbiente(@TempDir Path dir) throws Exception {
        URI u = PostgresIntegrationTest.server();
        ConnectionProfile p = profile(u);
        var plugin = new PostgresPlugin();
        var dump = NativeCommand.locate("pg_dump", null);
        var psql = NativeCommand.locate("psql", null);
        assumeTrue(dump.isPresent() && psql.isPresent(), "pg_dump o psql non nel PATH");
        Path file = dir.resolve("backup.sql");
        try (Secret pw = PostgresIntegrationTest.password()) {
            NativeCommand backup = NativeCommand.build(plugin.backupTool().orElseThrow(), dump.get(), p,
                    plugin.defaultPort(), file, pw.chars());
            assertFalse(String.join(" ", backup.command()).contains(pw.reveal()), "la password non è un argomento");
            List<String> out = new ArrayList<>();
            assertEquals(0, new NativeToolRunner().start(backup, out::add).join(), String.join("\n", out));
            assertTrue(Files.readString(file).contains("CREATE TABLE"), "il backup contiene lo schema");

            // Ripristino in un database nuovo.
            try (DatabaseSession s = PostgresIntegrationTest.open(p, pw, dir)) {
                s.execute("DROP DATABASE IF EXISTS deer_ripristino", new ExecutionOptions(100, 100, true)).join();
                s.execute("CREATE DATABASE deer_ripristino", ExecutionOptions.DEFAULT).join();
            }
            ConnectionProfile restored = PostgresIntegrationTest.profile(u.getHost(), u.getPort(), "deer_ripristino",
                    u.getUserInfo(), true);
            NativeCommand restore = NativeCommand.build(plugin.restoreTool().orElseThrow(), psql.get(), restored,
                    plugin.defaultPort(), file, pw.chars());
            out.clear();
            assertEquals(0, new NativeToolRunner().start(restore, out::add).join(), String.join("\n", out));
            try (DatabaseSession s = PostgresIntegrationTest.open(restored, pw, dir)) {
                var n = (ExecutionResult.Rows) s.execute("SELECT count(*) FROM clienti", ExecutionOptions.DEFAULT)
                        .join();
                assertTrue(((Number) n.rows().getFirst().getFirst()).longValue() > 0);
            }
        }
    }
}
