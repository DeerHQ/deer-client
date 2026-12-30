package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.db.ColumnInfo;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class QueryCheckTest {
    private static DatabaseSession sqlite(Path dir) throws Exception {
        DatabaseSession s = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(TransazioniSmartTest.sqlite(dir.resolve("a.db"), true, ConnectionOptions.DEFAULTS), null);
        s.execute("CREATE TABLE t (id INTEGER, nome TEXT)", ExecutionOptions.DEFAULT).join();
        return s;
    }

    @Test
    void unaQueryCheNonFinirebbeSiProvaSubitoPercheNonParte(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = sqlite(dir)) {
            QueryCheck.Result r = QueryCheck.run(s, "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n) "
                    + "SELECT count(*) AS quanti FROM n;", null).get(20, TimeUnit.SECONDS);
            assertFalse(r.plan().isEmpty());
            assertEquals(List.of("quanti"), r.columns().orElseThrow().stream().map(ColumnInfo::label).toList());
        }
    }

    @Test
    void unaQuerySbagliataDaLErroreDelDatabase(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = sqlite(dir)) {
            var wrong = QueryCheck.run(s, "SELECT manca FROM t", null);
            CompletionException e = assertThrows(CompletionException.class, wrong::join);
            assertTrue(String.valueOf(e.getCause().getMessage()).contains("manca"), e.toString());
        }
    }

    @Test
    void cioCheScriveEUnaSecondaIstruzioneNonArrivanoAlServer(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = sqlite(dir)) {
            for (String sql : List.of("DELETE FROM t", "INSERT INTO t VALUES (1, 'a')", "DROP TABLE t",
                    "SELECT 1; DROP TABLE t", "SELECT 1; SELECT 2", "CREATE INDEX i ON t (id)", " ")) {
                assertThrows(CompletionException.class, QueryCheck.run(s, sql, null)::join, sql);
            }
            assertEquals(2, QueryCheck.run(s, "SELECT * FROM t", null).join().columns().orElseThrow().size());
        }
    }
}
