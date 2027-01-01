package deer.client.driver.duckdb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.engine.BoundStatement;
import deer.client.engine.CascadeCount;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** L'effetto a catena di un DELETE su DuckDB, dove il vincolo blocca. */
class DuckDbCascataTest {
    @Test
    void segnalaIlVincoloCheBlocca(@TempDir Path dir) throws Exception {
        assumeTrue(DuckDbConformanceTest.nativeHere(), "DuckDB non ha la libreria nativa per questa piattaforma");
        ConnectionProfile p = new ConnectionProfile("id-c", "catena", "duckdb", "", 0,
                dir.resolve("catena.duckdb").toString(), "", "", Map.of(), Environment.DEV, "", false, true, false);
        try (DatabaseSession s = new ConnectionFactory(PluginRegistry.load(), DuckDbConformanceTest.library(dir))
                .open(p, null)) {
            for (String sql : List.of("CREATE TABLE a (id INT PRIMARY KEY)",
                    "CREATE TABLE b (id INT PRIMARY KEY, a_id INT REFERENCES a(id))", "INSERT INTO a VALUES (1)",
                    "INSERT INTO b VALUES (1, 1)")) {
                s.execute(sql, ExecutionOptions.DEFAULT).join();
            }
            CascadeCount.Report r = CascadeCount.run(s, List.of(new BoundStatement("DELETE FROM a", List.of())),
                    CascadeCount.Limits.DEFAULT).join();
            assertTrue(r.blocked());
            assertEquals(1, r.entries().stream()
                    .filter(e -> e.effect() == CascadeCount.Effect.BLOCK && e.table().toLowerCase().endsWith("b"))
                    .mapToLong(CascadeCount.Entry::rows).sum());
        }
    }
}
