package deer.client.driver.duckdb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.DryRun;
import deer.client.engine.ExecutionEstimates;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Le stime, il limite e la prova senza salvare su DuckDB, il cui DDL sta nella transazione. */
class DuckDbEsecuzioneTest {

    @BeforeEach
    void soloDoveDuckDbHaLaLibreriaNativa() {
        assumeTrue(DuckDbConformanceTest.nativeHere(), "DuckDB non ha la libreria nativa per questa piattaforma");
    }

    private static DatabaseSession open(Path dir) throws Exception {
        return new ConnectionFactory(PluginRegistry.load(), DuckDbConformanceTest.library(dir))
                .open(new ConnectionProfile("id-e", "prova", "duckdb", "", 0, dir.resolve("e.duckdb").toString(),
                        "utente", "", Map.of(), Environment.DEV, "", false, true, false), null);
    }

    private static long count(DatabaseSession s, String sql) {
        var r = (ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join();
        return ((Number) r.rows().getFirst().getFirst()).longValue();
    }

    @Test
    void stimeLimiteEProvaConDdl(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir)) {
            s.execute("CREATE TABLE ordini AS SELECT range AS id FROM range(400)", ExecutionOptions.DEFAULT).join();
            assertEquals(OptionalLong.of(400), ExecutionEstimates.tableRows(s, new MetaNode(MetaKind.TABLE, "ordini",
                    null, null, null, null, "", false)).join());
            var r = (ExecutionResult.Rows) s.execute(s.plugin().limitQuery("SELECT * FROM ordini", 12),
                    ExecutionOptions.DEFAULT).join();
            assertEquals(12, r.rows().size());
            assertTrue(s.plugin().transactionalDdl());
            DryRun.Outcome o = DryRun.run(s, List.of("CREATE TABLE prova (a INT)", "INSERT INTO prova VALUES (1)",
                    "DELETE FROM ordini WHERE id < 100")).join();
            assertEquals(101, o.affected());
            assertEquals(0, count(s, "SELECT COUNT(*) FROM duckdb_tables() WHERE table_name = 'prova'"));
            assertEquals(400, count(s, "SELECT COUNT(*) FROM ordini"));
        }
    }
}
