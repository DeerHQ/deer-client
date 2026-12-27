package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.ExecutionResult;
import deer.client.driver.sqlite.SqlitePlugin;
import deer.client.drivers.DriverLibrary;
import deer.client.sql.SqlFlavor;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Le istruzioni di ripristino del piano di esecuzione girano sempre, anche dopo un errore. */
class PianoDiEsecuzioneTest {

    /** SQLite con un piano che lascia un segno da togliere dopo, come SET SHOWPLAN_ALL di SQL Server. */
    private static final class ConRipristino implements DatabasePlugin {
        private final SqlitePlugin sqlite = new SqlitePlugin();

        @Override
        public String id() {
            return "sqlite-ripristino";
        }

        @Override
        public String displayName() {
            return "SQLite con ripristino";
        }

        @Override
        public int defaultPort() {
            return 0;
        }

        @Override
        public boolean fileBased() {
            return true;
        }

        @Override
        public SqlFlavor flavor() {
            return sqlite.flavor();
        }

        @Override
        public DriverSource driverSource() {
            return sqlite.driverSource();
        }

        @Override
        public String jdbcUrl(ConnectionProfile profile) {
            return sqlite.jdbcUrl(profile);
        }

        @Override
        public Properties connectionProperties(ConnectionProfile profile, char[] password) {
            return sqlite.connectionProperties(profile, password);
        }

        @Override
        public List<String> explain(String sql, boolean analyze) {
            return List.of("INSERT INTO stato VALUES ('acceso')", "EXPLAIN QUERY PLAN " + sql);
        }

        @Override
        public List<String> explainCleanup(boolean analyze) {
            return List.of("DELETE FROM stato");
        }
    }

    @Test
    void lImpostazioneDelPianoSiSpegneAncheSeLIstruzioneFallisce(@TempDir Path dir) throws Exception {
        var profile = new ConnectionProfile("t", "prova", "sqlite-ripristino", "", 0, dir.resolve("p.db").toString(),
                "", "", Map.of(), Environment.DEV, "", false, true, false);
        var factory = new ConnectionFactory(new PluginRegistry(List.of(new ConRipristino())),
                new DriverLibrary(dir.resolve("drivers")));
        try (var s = factory.open(profile, null)) {
            s.execute("CREATE TABLE stato (valore TEXT)", ExecutionOptions.DEFAULT).join();
            ExecutionResult.Rows plan = s.explain("SELECT * FROM stato", false, ExecutionOptions.DEFAULT).join();
            assertFalse(plan.rows().isEmpty());
            assertEquals(0, rows(s));
            try {
                s.explain("SELECT * FROM non_esiste", false, ExecutionOptions.DEFAULT).join();
            } catch (java.util.concurrent.CompletionException expected) {
                // La tabella non esiste: il piano fallisce, il ripristino gira lo stesso.
            }
            assertEquals(0, rows(s));
        }
    }

    private static int rows(DatabaseSession s) {
        return ((ExecutionResult.Rows) s.execute("SELECT * FROM stato", ExecutionOptions.DEFAULT).join()).rows()
                .size();
    }
}
