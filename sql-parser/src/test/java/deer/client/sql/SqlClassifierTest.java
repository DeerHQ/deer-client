package deer.client.sql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class SqlClassifierTest {
    @Test
    void riconosceLeLetture() {
        assertEquals(StatementKind.QUERY, SqlClassifier.classify("  -- commento\n select * from t"));
        assertEquals(StatementKind.QUERY, SqlClassifier.classify("WITH x AS (SELECT 1) SELECT * FROM x"));
    }

    @Test
    void unDeleteSenzaWhereEDistruttivo() {
        assertEquals(StatementKind.DESTRUCTIVE, SqlClassifier.classify("DELETE FROM clienti"));
        assertEquals(StatementKind.DML, SqlClassifier.classify("DELETE FROM clienti WHERE id = 3"));
        assertEquals(StatementKind.DESTRUCTIVE, SqlClassifier.classify("update t set a = 1"));
    }

    @Test
    void dropETruncateSonoDistruttivi() {
        assertEquals(StatementKind.DESTRUCTIVE, SqlClassifier.classify("DROP TABLE t"));
        assertEquals(StatementKind.DESTRUCTIVE, SqlClassifier.classify("truncate table t"));
        assertEquals(StatementKind.DESTRUCTIVE, SqlClassifier.classify("ALTER TABLE t DROP COLUMN c"));
        assertEquals(StatementKind.DDL, SqlClassifier.classify("ALTER TABLE t ADD c int"));
    }

    @Test
    void unWithCheScriveEUnaModifica() {
        assertEquals(StatementKind.DML, SqlClassifier.classify("WITH x AS (SELECT 1) INSERT INTO t SELECT * FROM x"));
    }

    @Test
    void laParolaWhereInUnaStringaNonContaComeWhere() {
        assertEquals(StatementKind.DESTRUCTIVE, SqlClassifier.classify("UPDATE t SET note = 'where'"));
    }

    /** Un testo che il driver esegue come più istruzioni conta con la più grave. */
    @Test
    void unIstruzioneNascostaDopoUnaLetturaContaConLaSuaGravita() {
        // SQL Server: a capo, senza punto e virgola, è un batch di due istruzioni.
        assertEquals(StatementKind.DESTRUCTIVE, SqlClassifier.classify("SELECT 1\nDROP TABLE t"));
        // PostgreSQL: «AS begin» fa credere allo splitter a un blocco, e il testo arriva intero.
        assertEquals(StatementKind.DESTRUCTIVE, SqlClassifier.classify("SELECT 1 AS begin, 2; DROP TABLE t"));
        assertEquals(StatementKind.DML, SqlClassifier.classify("SELECT 1\nINSERT INTO t VALUES (1)"));
        assertEquals(StatementKind.DESTRUCTIVE, SqlClassifier.classify("UPDATE t SET a = 1 WHERE id = 2\nDELETE FROM u"));
        assertEquals(StatementKind.DESTRUCTIVE, SqlClassifier.classify("EXPLAIN (ANALYZE) DELETE FROM t"));
    }

    @Test
    void ilWhereDiUnaSottoqueryNonFiltraLaModifica() {
        assertEquals(StatementKind.DESTRUCTIVE, SqlClassifier.classify(
                "UPDATE t SET a = (SELECT max(b) FROM u WHERE u.id = 1)"));
        assertEquals(StatementKind.DML, SqlClassifier.classify(
                "UPDATE t SET a = (SELECT max(b) FROM u) WHERE id IN (SELECT id FROM v)"));
        assertEquals(StatementKind.DESTRUCTIVE, SqlClassifier.classify("WITH x AS (DELETE FROM t RETURNING *) SELECT * FROM x"));
        assertEquals(StatementKind.DML, SqlClassifier.classify("WITH x AS (DELETE FROM t WHERE a = 1 RETURNING *) SELECT * FROM x"));
    }

    @Test
    void selectIntoECommentiEseguibiliScrivono() {
        assertEquals(StatementKind.DML, SqlClassifier.classify("SELECT * INTO nuova FROM t"));
        assertEquals(StatementKind.DML, SqlClassifier.classify("SELECT * FROM t /*!50000 INTO OUTFILE '/tmp/x' */"));
        assertEquals(StatementKind.QUERY, SqlClassifier.classify("SELECT 1 /* INTO nulla: un commento */"));
    }

    @Test
    void lePragmaConArgomentoScrivonoSalvoQuelleCheLeggono() {
        assertEquals(StatementKind.OTHER, SqlClassifier.classify("PRAGMA user_version(5)"));
        assertEquals(StatementKind.OTHER, SqlClassifier.classify("PRAGMA writable_schema = 1"));
        assertEquals(StatementKind.QUERY, SqlClassifier.classify("PRAGMA table_info(clienti)"));
        assertEquals(StatementKind.QUERY, SqlClassifier.classify("PRAGMA main.index_list('t')"));
        assertEquals(StatementKind.QUERY, SqlClassifier.classify("PRAGMA user_version"));
    }

    /** Le parole di modifica che fanno parte dell'istruzione non la cambiano. */
    @Test
    void leParoleDiModificaDentroUnIstruzioneNonSonoIstruzioni() {
        assertEquals(StatementKind.QUERY, SqlClassifier.classify("SELECT * FROM t FOR UPDATE"));
        assertEquals(StatementKind.QUERY, SqlClassifier.classify("SELECT replace(a, 'x', 'y'), s.update FROM t s"));
        assertEquals(StatementKind.QUERY, SqlClassifier.classify("EXPLAIN DELETE FROM t"));
        assertEquals(StatementKind.DDL, SqlClassifier.classify(
                "CREATE TABLE o (id int REFERENCES c(id) ON DELETE CASCADE ON UPDATE SET NULL)"));
        assertEquals(StatementKind.DML, SqlClassifier.classify(
                "INSERT INTO t VALUES (1) ON CONFLICT (id) DO UPDATE SET a = 2"));
        assertEquals(StatementKind.DML, SqlClassifier.classify("INSERT INTO t VALUES (1) ON DUPLICATE KEY UPDATE a = 2"));
        assertEquals(StatementKind.DML, SqlClassifier.classify("MERGE INTO t USING s ON t.id = s.id WHEN MATCHED THEN "
                + "UPDATE SET a = s.a WHEN NOT MATCHED THEN INSERT VALUES (s.id, s.a)"));
        assertEquals(StatementKind.DDL, SqlClassifier.classify("GRANT SELECT, INSERT, UPDATE ON t TO ada WITH GRANT OPTION"));
        assertEquals(StatementKind.DDL, SqlClassifier.classify("CREATE OR REPLACE VIEW v AS SELECT * FROM t"));
        assertEquals(StatementKind.DDL, SqlClassifier.classify(
                "CREATE TRIGGER tr AFTER INSERT OR UPDATE OF a ON t FOR EACH ROW BEGIN DELETE FROM log; END"));
        assertEquals(StatementKind.DDL, SqlClassifier.classify(
                "CREATE PROCEDURE p AS BEGIN UPDATE t SET a = 1; DROP TABLE x; END"));
        assertEquals(StatementKind.DESTRUCTIVE, SqlClassifier.classify(
                "ALTER TABLE t DROP COLUMN a, ALTER COLUMN b TYPE int"));
        assertEquals(StatementKind.DDL, SqlClassifier.classify("ALTER TABLE t ALTER COLUMN b TYPE bigint"));
        assertEquals(StatementKind.TRANSACTION, SqlClassifier.classify("BEGIN"));
        assertEquals(StatementKind.QUERY, SqlClassifier.classify("WITH x AS (SELECT 1) SELECT * FROM x"));
    }

    /** In MySQL {@code #} commenta: un WHERE lì dentro non limita niente. */
    @Test
    void unWhereInUnCommentoConIlCancellettoNonConta() {
        String all = "DELETE FROM x # WHERE id = 1";
        assertEquals(StatementKind.DESTRUCTIVE, SqlClassifier.classify(all, SqlFlavor.MYSQL));
        assertEquals(StatementKind.DML, SqlClassifier.classify(all + "\nWHERE id = 2", SqlFlavor.MYSQL));
        assertEquals(StatementKind.TRANSACTION, SqlClassifier.classify("# fine\nCOMMIT", SqlFlavor.MYSQL));
        assertEquals(StatementKind.DESTRUCTIVE,
                SqlClassifier.classify("UPDATE t SET a = 'l\\' WHERE id = 1'", SqlFlavor.MYSQL));
        // Altrove # è un operatore o l'inizio di un nome.
        assertEquals(StatementKind.DML, SqlClassifier.classify("DELETE FROM #temp WHERE id = 1", SqlFlavor.STANDARD));
        assertEquals(StatementKind.DML,
                SqlClassifier.classify("DELETE FROM t WHERE a #> '{b}' = '1'", SqlFlavor.POSTGRESQL));
        assertEquals(false, SqlWrites.writes("SELECT 1 # INTO x", SqlFlavor.MYSQL));
    }

    @Test
    void unLottoDiSqlServerValeLaPiuGraveDelleSueIstruzioni() {
        assertEquals(StatementKind.QUERY, lotto("DECLARE @a int = 1; SET @a = 2; SELECT @a"));
        assertEquals(StatementKind.QUERY, lotto("DECLARE @a int = 1\nSELECT * FROM t WHERE id = @a"));
        assertEquals(StatementKind.DML, lotto("DECLARE @a int = 1; UPDATE t SET x = 1 WHERE id = @a; SELECT @a"));
        assertEquals(StatementKind.DML, lotto("DECLARE @a int = 1; SELECT @a AS x INTO copia"));
        assertEquals(StatementKind.DESTRUCTIVE, lotto("DECLARE @a int = 1; SELECT @a; DROP TABLE t"));
        assertEquals(StatementKind.DESTRUCTIVE, lotto("DECLARE @a int = 1 DELETE FROM t SELECT 1 WHERE @a = 1"));
        for (String altro : List.of("EXEC p @a", "SET NOCOUNT ON", "KILL 53", "p", "BEGIN TRAN", "USE altro",
                "WHILE @a < 3 SET @a = @a + 1", "BACKUP DATABASE d TO DISK = 'x'")) {
            assertEquals(StatementKind.OTHER, lotto("DECLARE @a int = 1; SELECT @a; " + altro), altro);
        }
        assertTrue(SqlWrites.writes("DECLARE @a int = 1; DELETE FROM t WHERE id = @a", SqlFlavor.SQLSERVER));
        assertFalse(SqlWrites.writes("DECLARE @a int = 1; SELECT @a", SqlFlavor.SQLSERVER));
    }

    @Test
    void unNomeTraParentesiQuadreNonEUnIstruzione() {
        assertEquals(StatementKind.QUERY, lotto("SELECT 1 AS [a; drop table t]"));
        assertEquals(StatementKind.DESTRUCTIVE, lotto("SELECT 1 AS [a] DROP TABLE t"));
    }

    private static StatementKind lotto(String sql) {
        return SqlClassifier.classify(sql, SqlFlavor.SQLSERVER);
    }

    @Test
    void leRigheRestituiteSonoQuelleModificateSoloSeLaModificaEFuori() {
        for (String sql : List.of("DELETE FROM t WHERE id < 3 RETURNING id",
                "with x as (select 1 as id) update t set v = 1 from x where t.id = x.id returning t.id",
                "INSERT INTO t SELECT * FROM u RETURNING *", "DELETE FROM t OUTPUT deleted.id WHERE id = 1")) {
            assertTrue(SqlClassifier.returnsChangedRows(sql, SqlFlavor.POSTGRESQL), sql);
        }
        for (String sql : List.of("WITH d AS (DELETE FROM t RETURNING id) SELECT count(*) FROM d",
                "DELETE FROM t WHERE nota = 'RETURNING'", "SELECT * FROM t",
                "UPDATE t SET v = 1 -- RETURNING id", "EXPLAIN ANALYZE DELETE FROM t RETURNING id")) {
            assertFalse(SqlClassifier.returnsChangedRows(sql, SqlFlavor.POSTGRESQL), sql);
        }
    }
}
