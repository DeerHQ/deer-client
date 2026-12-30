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
    void ilPuntoEVirgolaContaSoloFuoriDaTestiECommenti() {
        var pg = deer.client.sql.SqlFlavor.POSTGRESQL;
        for (String one : List.of("SELECT 1", "SELECT 1;", "SELECT ';' AS a", "SELECT 'a;b' FROM t; ",
                "SELECT 'città'; -- fine\n -- altro\n", "SELECT a€ FROM t;")) {
            assertTrue(InstanceQuery.nothingAfterSemicolon(one, pg), one);
        }
        for (String two : List.of("SELECT 1; COMMIT", "SELECT 1 AS a€$$; DELETE FROM t; COMMIT; --$$",
                "SELECT 1 AS a\u2003$$; DELETE FROM t --$$", "SELECT 1; -- a; b\nCOMMIT", "SELECT 1; -- a\nCOMMIT",
                "SELECT 1 /* /* */ ; DELETE FROM t --*/ */", "SELECT 'a\\'; DROP TABLE t; -- '", "SELECT 1;; COMMIT")) {
            assertFalse(InstanceQuery.nothingAfterSemicolon(two, pg), two);
        }
    }

    @Test
    void cioCheUnDialettoLeggeInModoDiversoNonNascondeUnaScrittura() {
        for (var flavor : List.of(deer.client.sql.SqlFlavor.STANDARD, deer.client.sql.SqlFlavor.POSTGRESQL,
                deer.client.sql.SqlFlavor.MYSQL, deer.client.sql.SqlFlavor.SQLSERVER,
                deer.client.sql.SqlFlavor.ORACLE)) {
            for (String sql : List.of("SELECT 1 // '\n; DROP TABLE t //'", "SELECT 1eDELETE FROM t",
                    "SELECT 0xTRUNCATE TABLE t", "SELECT 1 /* /* */ INTO OUTFILE '/tmp/f' -- */",
                    "SELECT 1 --1 INTO OUTFILE '/tmp/f'", "SELECT 1 /*M! INTO OUTFILE '/tmp/f' */",
                    "SELECT 1 FROM t /* /* */ FOR UPDATE -- */", "SELECT * FROM OLD TABLE (DELETE FROM t)",
                    "WITH a AS (SELECT 1) --\rDELETE FROM t")) {
                assertFalse(InstanceQuery.accepts(sql, flavor), flavor.name() + ": " + sql);
            }
            for (String sql : List.of("SELECT updated_at, created FROM t -- le più recenti", "SELECT 1; /* fine */",
                    "SELECT 'update' AS a, 1e5, 0xFF FROM t", "SELECT città FROM t;")) {
                assertTrue(InstanceQuery.accepts(sql, flavor), flavor.name() + ": " + sql);
            }
        }
    }

    @Test
    void doveIlServerEsegueUnLottoLaSecondaIstruzioneNonVuoleIlPuntoEVirgola() {
        var ms = deer.client.sql.SqlFlavor.SQLSERVER;
        assertFalse(InstanceQuery.accepts("SELECT 1 AS a DELETE FROM t COMMIT", ms));
        assertFalse(InstanceQuery.accepts("SELECT 1 EXEC sp_who", ms));
        assertTrue(InstanceQuery.accepts("SELECT [nome], 'x' FROM t ORDER BY 1 OFFSET 0 ROWS -- tutti", ms));
    }

    @Test
    void cioCheScriveEUnaSecondaIstruzioneNonArrivanoAlServer(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = sqlite(dir)) {
            for (String sql : List.of("DELETE FROM t", "INSERT INTO t VALUES (1, 'a')", "DROP TABLE t",
                    "SELECT 1; DROP TABLE t", "SELECT 1; SELECT 2",
                    "SELECT 1 AS begin, 2; DROP TABLE t", "SELECT 1 AS begin, 2; DO $x$ BEGIN END $x$; COMMIT", "CREATE INDEX i ON t (id)", " ")) {
                assertThrows(CompletionException.class, QueryCheck.run(s, sql, null)::join, sql);
            }
            assertEquals(2, QueryCheck.run(s, "SELECT * FROM t", null).join().columns().orElseThrow().size());
        }
    }
}
