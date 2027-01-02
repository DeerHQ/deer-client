package deer.client.sql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.TsqlProblem.Code;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class TsqlCheckerTest {
    /** Le forme valide, ognuna provata in più contesti. */
    private static final List<String> VALID = List.of("SELECT 1", "SELECT TOP (10) * FROM dbo.t AS a WHERE a.x = 1",
            "SELECT a, b FROM t ORDER BY a DESC OFFSET 10 ROWS FETCH NEXT 5 ROWS ONLY",
            "SELECT COUNT(*) FROM t GROUP BY a HAVING COUNT(*) > 1",
            "SELECT a FROM t WITH (NOLOCK) INNER HASH JOIN u ON u.id = t.id OPTION (FORCE ORDER)",
            "SELECT PERCENTILE_CONT(0.5) WITHIN GROUP (ORDER BY a) OVER () FROM t",
            "SELECT CASE WHEN a = 1 THEN 'x' ELSE 'y' END AS k FROM t",
            ";WITH c AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM c WHERE n < 5) SELECT * FROM c",
            "INSERT INTO t (a, b) VALUES (1, N'x'), (2, NULL)", "INSERT t DEFAULT VALUES",
            "INSERT INTO t SELECT a FROM u", "UPDATE t SET a += 1 OUTPUT inserted.a WHERE b <> 2",
            "DELETE TOP (5) FROM t WHERE EXISTS (SELECT 1 FROM u WHERE u.id = t.id)",
            "MERGE t USING u ON t.id = u.id WHEN MATCHED THEN UPDATE SET t.a = u.a WHEN NOT MATCHED THEN"
                    + " INSERT (id, a) VALUES (u.id, u.a);",
            "DECLARE @a int = 1, @b nvarchar(20) = N'x' SELECT @a, @b", "DECLARE @a AS int; SET @a = 2; SELECT @@ROWCOUNT",
            "DECLARE @t TABLE (id int PRIMARY KEY, n nvarchar(20),) INSERT @t VALUES (1, 'a') SELECT x.n FROM @t x",
            "DECLARE c CURSOR FOR SELECT a FROM t; OPEN c; FETCH NEXT FROM c; CLOSE c; DEALLOCATE c",
            "CREATE TABLE #tmp (id int, nome varchar(10),); SELECT t.id, t.nome FROM #tmp AS t; DROP TABLE #tmp",
            "SELECT a INTO #x FROM t; SELECT y.a FROM #x y", "DROP TABLE IF EXISTS dbo.t", "TRUNCATE TABLE t",
            "EXEC sp_who", "EXEC dbo.p @param = 1, @altro = N'x'", "DECLARE @r int EXEC @r = dbo.p",
            "EXEC sys.sp_executesql N'SELECT @x', N'@x int', @x = 1", "EXEC('SELECT 1')",
            "IF 1 = 1 PRINT 'si' ELSE PRINT 'no'", "WHILE 1 = 0 BEGIN BREAK END",
            "BEGIN TRANSACTION; COMMIT TRANSACTION", "BEGIN TRY SELECT 1/0 END TRY BEGIN CATCH THROW; END CATCH",
            "BEGIN TRY SELECT 1 END TRY BEGIN CATCH END CATCH", "RAISERROR('x %d', 16, 1, 5)",
            "THROW 50000, 'x', 1;", "SET NOCOUNT ON", "SET TRANSACTION ISOLATION LEVEL READ COMMITTED",
            "SET IDENTITY_INSERT dbo.t ON", "GRANT CREATE VIEW, CREATE PROCEDURE TO utente",
            "WAITFOR DELAY '00:00:01'", "USE master", "DBCC CHECKDB WITH NO_INFOMSGS",
            "BACKUP DATABASE d TO DISK = 'x.bak' WITH INIT",
            "ALTER TABLE t ADD c int NULL CONSTRAINT df DEFAULT (0)", "CREATE INDEX i ON t (a) INCLUDE (b)",
            "SELECT geography::Point(1, 2, 4326)", "SELECT * FROM OPENJSON(N'[]') WITH (a int '$.a')",
            "SELECT [ordine]]x], \"b\" FROM [t]", "SELECT a FROM t FOR XML PATH(''), TYPE",
            "SELECT a FROM t FOR SYSTEM_TIME AS OF '2020-01-01'", "SELECT a FROM t PIVOT (SUM(v) FOR k IN ([1], [2])) p",
            "SELECT 1 WHERE 1 IS DISTINCT FROM 2", "SELECT a FROM t GROUP BY GROUPING SETS ((a), ())",
            "SELECT ${colonna} FROM t WHERE a = ${valore}", "/* commento /* annidato */ */ SELECT 1",
            "GRANT SELECT, INSERT ON t TO utente", "DECLARE @a int = CASE WHEN 1 = 1 THEN 1 ELSE 2 END, @b int SELECT @b");

    /** Le forme che devono stare da sole nel loro lotto. */
    private static final List<String> ALONE = List.of(
            "CREATE PROCEDURE dbo.p @a int = 1, @b nvarchar(10) OUTPUT AS SET NOCOUNT ON; SELECT @a, @b",
            "CREATE OR ALTER PROC p (@a int) WITH EXECUTE AS CALLER AS BEGIN RETURN @a END",
            "CREATE FUNCTION dbo.f (@n int) RETURNS @t TABLE (n int) AS BEGIN INSERT @t VALUES (@n) RETURN END",
            "CREATE FUNCTION dbo.g (@n AS int) RETURNS int AS BEGIN RETURN @n + 1 END",
            "CREATE TRIGGER tr ON dbo.t AFTER INSERT, UPDATE AS IF UPDATE(a) SELECT 1 FROM inserted",
            "CREATE VIEW v AS SELECT a FROM t WITH CHECK OPTION", "sp_who", "sp_help 'dbo.t'");

    @Test
    void nessunErroreCertoSuTrecentoScriptValidi() {
        List<String> scripts = new ArrayList<>(ALONE);
        for (String s : VALID) {
            String end = s.endsWith(";") ? s : s + ";";
            scripts.add(s);
            scripts.add("BEGIN\n" + s + "\nEND");
            scripts.add("IF 1 = 1\nBEGIN\n" + s + "\nEND");
            scripts.add("BEGIN TRY\n" + s + "\nEND TRY\nBEGIN CATCH\n  THROW;\nEND CATCH");
            scripts.add("CREATE PROCEDURE p AS\nBEGIN\n" + end + "\nEND");
            scripts.add(s + "\nGO\n" + s);
        }
        assertTrue(scripts.size() >= 300, "script: " + scripts.size());
        for (String s : scripts) {
            assertEquals(List.of(), TsqlChecker.check(s).stream().filter(TsqlProblem::certain).toList(), s);
        }
    }

    @Test
    void gliErroriSonoSullaRigaGiusta() {
        error("SELECT a,\n b,\nFROM t", Code.EXPECTED_ITEM, 3);
        error("SELECT *\nFROM t\nWHERE\nORDER BY a", Code.EXPECTED_VALUE, 4);
        error("BEGIN\n  SELECT 1", Code.MISSING_END, 2);
        error("SELECT 1\nEND", Code.END_WITHOUT_BEGIN, 2);
        error("SELECT (1 + 2", Code.UNCLOSED_PAREN, 1);
        error("SELECT 1)", Code.UNOPENED_PAREN, 1);
        error("SELECT 'aperta", Code.UNTERMINATED_STRING, 1);
        error("DECLARE @a int\nSET @a 1", Code.EXPECTED_ASSIGNMENT, 2);
        error("SELECT 1\nCREATE VIEW v AS SELECT 1", Code.MUST_BE_FIRST, 2);
        error("SELECT @manca", Code.UNDECLARED, 1);
        error("DECLARE @a int\nDECLARE @a int", Code.DECLARED_TWICE, 2);
        error("CREATE TABLE #t (id int)\nGO\nSELECT x.nome FROM #t x", Code.UNKNOWN_TEMP_COLUMN, 3);
    }

    @Test
    void dopoGoLaVariabileNonCePiuELaTabellaTemporaneaResta() {
        var problems = TsqlChecker.check("DECLARE @a int\nCREATE TABLE #t (id int)\nGO\nSELECT @a, t.id FROM #t t");
        assertEquals(List.of(Code.OTHER_BATCH), problems.stream().map(TsqlProblem::code).toList());
    }

    @Test
    void unErroreNelPrimoLottoNonNascondeQuelloNelTerzo() {
        var problems = TsqlChecker.check("SELECT FROM t\nGO\nSELECT 1\nGO\nSELECT a, FROM t");
        assertEquals(2, problems.size(), problems.toString());
    }

    @Test
    void unaFormaSconosciutaHaSoloUnaNota() {
        var problems = TsqlChecker.check("SELECT 1; FORMA nuova, ,;");
        assertEquals(List.of(Code.UNRECOGNIZED), problems.stream().map(TsqlProblem::code).toList());
    }

    @Test
    void iLottiContanoLeRighe() {
        var batches = TsqlChecker.batches("SELECT 1\nGO 3\n\nSELECT 2\nGO\n");
        assertEquals(List.of(1, 3), batches.stream().map(TsqlChecker.Batch::line).toList());
    }

    @Test
    void leColonneDiSelectIntoEAlterSiControllano() {
        String script = "SELECT id, name AS n INTO #a FROM dbo.t\nALTER TABLE #a ADD extra int\n"
                + "SELECT id, n, extra FROM #a\nSELECT nope FROM #a\nUPDATE #a SET boh = 1";
        assertEquals(List.of("nope", "boh"), TsqlChecker.check(script).stream().map(TsqlProblem::detail).toList());
    }

    @Test
    void cinquemilaRighe() {
        String script = "SELECT a, b FROM t WHERE a = 1;\n".repeat(5000);
        TsqlChecker.check(script);
        long start = System.nanoTime();
        assertEquals(List.of(), TsqlChecker.check(script));
        long ms = (System.nanoTime() - start) / 1_000_000;
        System.out.println("TsqlChecker, 5000 righe: " + ms + " ms");
        assertTrue(ms < 2000, ms + " ms");
    }

    private static void error(String script, Code code, int line) {
        var certain = TsqlChecker.check(script).stream().filter(TsqlProblem::certain).toList();
        assertEquals(1, certain.size(), script + " -> " + certain);
        assertEquals(code, certain.getFirst().code(), script);
        assertEquals(line, script.substring(0, certain.getFirst().start()).split("\n", -1).length, script);
    }
}
