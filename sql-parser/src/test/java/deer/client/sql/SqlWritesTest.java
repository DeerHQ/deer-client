package deer.client.sql;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SqlWritesTest {
    @Test
    void leLettureNonScrivono() {
        assertFalse(SqlWrites.writes("SELECT * FROM clienti WHERE nome = 'into'"));
        assertFalse(SqlWrites.writes("WITH x AS (SELECT 1) SELECT * FROM x"));
        assertFalse(SqlWrites.writes("EXPLAIN SELECT * FROM t"));
        assertFalse(SqlWrites.writes("EXPLAIN ANALYZE SELECT * FROM t"));
        assertFalse(SqlWrites.writes("SHOW search_path"));
        assertFalse(SqlWrites.writes("SELECT * FROM t WHERE id IN (SELECT id INTO x FROM y)"));
        assertFalse(SqlWrites.writes("   "));
    }

    @Test
    void leModificheDelClassificatoreScrivono() {
        assertTrue(SqlWrites.writes("INSERT INTO t VALUES (1)"));
        assertTrue(SqlWrites.writes("update t set a = 1 where id = 2"));
        assertTrue(SqlWrites.writes("DELETE FROM t"));
        assertTrue(SqlWrites.writes("CREATE TABLE t (a int)"));
        assertTrue(SqlWrites.writes("DROP TABLE t"));
        assertTrue(SqlWrites.writes("WITH x AS (SELECT 1) INSERT INTO t SELECT * FROM x"));
        assertTrue(SqlWrites.writes("BEGIN UPDATE t SET a = 1; END;"));
        assertTrue(SqlWrites.writes("VACUUM"));
        assertTrue(SqlWrites.writes("PRAGMA journal_mode = WAL"));
    }

    @Test
    void explainAnalyzeDiUnaModificaScrive() {
        assertTrue(SqlWrites.writes("EXPLAIN ANALYZE DELETE FROM t WHERE id = 1"));
        assertTrue(SqlWrites.writes("explain (analyze, buffers) update t set a = 1 where id = 1"));
    }

    @Test
    void selectIntoScrive() {
        assertTrue(SqlWrites.writes("SELECT * INTO copia FROM clienti"));
        assertTrue(SqlWrites.writes("WITH x AS (SELECT 1 AS a) SELECT a INTO nuova FROM x"));
    }

    @Test
    void leTransazioniNonScrivonoDaSole() {
        assertFalse(SqlWrites.writes("COMMIT"));
        assertFalse(SqlWrites.writes("ROLLBACK"));
        assertFalse(SqlWrites.writes("BEGIN"));
    }
}
