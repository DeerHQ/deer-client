package deer.client.sql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class SqlScriptSplitterTest {
    private static List<String> split(SqlFlavor flavor, String script) {
        return new SqlScriptSplitter(flavor).split(script).stream().map(SqlStatement::text).toList();
    }

    @Test
    void ilPuntoEVirgolaDentroStringheECommentiNonDivide() {
        assertEquals(List.of("SELECT 'a;b' -- c;d\nFROM t", "SELECT \"x;y\" FROM u"),
                split(SqlFlavor.STANDARD, "SELECT 'a;b' -- c;d\nFROM t; SELECT \"x;y\" FROM u;"));
    }

    @Test
    void ilPuntoEVirgolaDopoUnApiceProtettoNonDivide() {
        assertEquals(List.of("SELECT 'un\\'altra; via'", "SELECT 2"),
                split(SqlFlavor.MYSQL, "SELECT 'un\\'altra; via'; SELECT 2;"));
        assertEquals(List.of("SELECT E'un\\'altra; via'", "SELECT '\\'", "SELECT 3"),
                split(SqlFlavor.POSTGRESQL, "SELECT E'un\\'altra; via'; SELECT '\\'; SELECT 3;"));
        assertEquals(List.of("SELECT 1 # uno; due\n, 2", "SELECT 3"),
                split(SqlFlavor.MYSQL, "SELECT 1 # uno; due\n, 2; SELECT 3;"));
    }

    @Test
    void ilBeginDiUnaTransazioneNonApreUnBlocco() {
        assertEquals(List.of("BEGIN", "UPDATE t SET a = 1", "COMMIT"),
                split(SqlFlavor.POSTGRESQL, "BEGIN;\nUPDATE t SET a = 1;\nCOMMIT;"));
        assertEquals(List.of("BEGIN IMMEDIATE TRANSACTION", "DELETE FROM t WHERE a = 1", "COMMIT"),
                split(SqlFlavor.SQLITE, "BEGIN IMMEDIATE TRANSACTION;\nDELETE FROM t WHERE a = 1;\nCOMMIT;"));
    }

    private static final List<SqlFlavor> FLAVORS = List.of(SqlFlavor.STANDARD, SqlFlavor.POSTGRESQL,
            SqlFlavor.ORACLE, SqlFlavor.SQLITE, SqlFlavor.MYSQL, SqlFlavor.SQLSERVER);

    @Test
    void unaRigaVuotaChiudeLIstruzioneSeDopoNeCominciaUnAltra() {
        for (SqlFlavor flavor : FLAVORS) {
            for (List<String> two : List.of(
                    List.of("SELECT 1", "SELECT 2"),
                    List.of("SELECT * FROM t", "DELETE FROM t WHERE id = 1"),
                    List.of("DELETE FROM t WHERE id = 1", "UPDATE t SET a = 1 WHERE id = 2"),
                    List.of("UPDATE t SET a = 1", "SET x = 2"),
                    List.of("INSERT INTO t VALUES (1)", "SELECT * FROM t"),
                    List.of("INSERT INTO t SELECT * FROM u", "SELECT * FROM t"),
                    List.of("WITH a AS (SELECT 1) SELECT * FROM a", "SELECT 2"),
                    List.of("SELECT 1", "WITH a AS (SELECT 1) SELECT * FROM a"),
                    List.of("SELECT 1", "WITH a (n) AS (SELECT 1) SELECT * FROM a"),
                    List.of("CREATE TABLE t (id int)", "CREATE INDEX i ON t (id)"),
                    List.of("CREATE TABLE t (id int)", "INSERT INTO t VALUES (1)"),
                    List.of("ALTER TABLE t ADD c int", "DROP TABLE u"),
                    List.of("GRANT SELECT ON t TO u", "REVOKE SELECT ON t FROM v"),
                    List.of("SELECT * FROM", "SELECT 2"),
                    List.of("SELECT", "SELECT 2"),
                    List.of("DELETE FROM t", "COMMIT"))) {
                assertEquals(two, split(flavor, String.join("\n\n", two)), flavor.name());
                assertEquals(two, split(flavor, String.join("\r\n \t\r\n", two) + "\n\n;"), flavor.name());
                assertEquals(two, split(flavor, two.get(0) + "\n\n-- nota\n\n" + two.get(1)), flavor.name());
            }
            assertEquals(List.of("SELECT 1"), split(flavor, "SELECT 1\n\n-- fine\n"), flavor.name());
        }
    }

    @Test
    void unaRigaVuotaDentroUnIstruzioneNonLaSpezza() {
        for (SqlFlavor flavor : FLAVORS) {
            for (String one : List.of(
                    "DELETE FROM ordini\n\nWHERE id = 1",
                    "DELETE FROM ordini\n\n-- solo i vecchi\n\nWHERE id = 1",
                    "UPDATE t\n\nSET a = 1\n\nWHERE id = 1",
                    "SELECT a,\n\nb\n\nFROM t\n\nJOIN u ON t.id = u.id\n\nWHERE a = 1\n\nAND b = 2\n\nORDER BY a\n\nDESC",
                    "SELECT a,\n\nreplace(b, 'x', 'y'),\n\ncomment, c FROM t",
                    "SELECT 1\n\nUNION ALL\n\nSELECT 2\n\nEXCEPT\n\nSELECT 3",
                    "SELECT * FROM t WHERE id IN (\n\nSELECT id FROM u\n\n)",
                    "SELECT * FROM t ORDER BY a OFFSET 5 ROWS\n\nFETCH NEXT 5 ROWS ONLY",
                    "SELECT * FROM t FOR\n\nUPDATE",
                    "INSERT INTO t (a)\n\nSELECT a FROM u",
                    "INSERT INTO t (a)\n\nVALUES (1)",
                    "INSERT INTO t\n\nWITH x AS (SELECT 1)\n\nSELECT * FROM x",
                    "INSERT INTO t VALUES (1) ON CONFLICT (a) DO\n\nUPDATE\n\nSET a = 2",
                    "INSERT INTO t VALUES (1) ON DUPLICATE KEY\n\nUPDATE a = 2",
                    "WITH x AS (SELECT 1)\n\n, y AS (SELECT 2)\n\nDELETE FROM t\n\nWHERE id IN (SELECT * FROM x)",
                    "EXPLAIN\n\nDELETE FROM t",
                    "EXPLAIN ANALYZE VERBOSE\n\nDELETE FROM t WHERE id = 1",
                    "CREATE TABLE t AS\n\nSELECT 1",
                    "CREATE VIEW v AS SELECT a FROM t\n\nWITH CHECK OPTION",
                    "ALTER TABLE t\n\nDROP COLUMN a,\n\nDROP COLUMN b",
                    "ALTER TABLE t ALTER COLUMN a\n\nSET NOT NULL",
                    "SELECT a,\n\nsystem FROM t WHERE\n\nopen IS NULL AND NOT\n\nlock",
                    "CREATE VIEW v AS\nWITH x AS (SELECT 1)\n\nSELECT * FROM x",
                    "ALTER TABLE t ADD FOREIGN KEY (a) REFERENCES u (a) ON\n\nDELETE\n\nSET NULL",
                    "GRANT SELECT,\n\nINSERT\n\nON t TO u",
                    "MERGE INTO t USING u ON (t.id = u.id) WHEN MATCHED THEN\n\nUPDATE\n\nSET a = 1\n\n"
                            + "WHEN NOT MATCHED THEN\n\nINSERT (a)\n\nVALUES (1)")) {
                assertEquals(List.of(one), split(flavor, one), flavor.name());
                assertEquals(List.of(one, "SELECT 9"), split(flavor, one + "\n\nSELECT 9"), flavor.name());
                assertEquals(List.of("SELECT 0", one), split(flavor, "SELECT 0\n\n" + one + "\n\n"), flavor.name());
            }
        }
    }

    @Test
    void unaRigaVuotaNonSpezzaLeFormeDiUnSoloDatabase() {
        assertWhole(SqlFlavor.ORACLE, "MERGE INTO t USING s ON (t.id = s.id) WHEN MATCHED THEN UPDATE SET t.a = s.a"
                + "\n\nDELETE WHERE s.flag = 1");
        assertWhole(SqlFlavor.ORACLE, "INSERT ALL\n INTO a VALUES (x)\n\nINTO b VALUES (x)\n\nSELECT x FROM s");
        assertWhole(SqlFlavor.MYSQL, "LOAD DATA INFILE 'f' INTO TABLE t (@a, b)\n\nSET a = UPPER(@a)");
        assertWhole(SqlFlavor.MYSQL, "CREATE EVENT e ON SCHEDULE EVERY 1 DAY COMMENT 'x'\n\nDO DELETE FROM t");
        assertWhole(SqlFlavor.MYSQL, "CREATE TABLE t (a int) ORDER BY a TTL d + INTERVAL 1 DAY"
                + "\n\nDELETE SETTINGS index_granularity = 1");
        assertWhole(SqlFlavor.POSTGRESQL, "ALTER DEFAULT PRIVILEGES IN SCHEMA s\n\nGRANT SELECT\n\nON TABLES TO r");
        assertWhole(SqlFlavor.POSTGRESQL, "CREATE RULE r AS ON UPDATE TO t\n\nDO ALSO\n\nNOTIFY x");
        assertWhole(SqlFlavor.POSTGRESQL, "INSERT INTO t (a) OVERRIDING SYSTEM VALUE\n\nVALUES (1)");
        assertEquals(List.of("CREATE TABLE t (a int)", "DO $$ BEGIN NULL; END $$"),
                split(SqlFlavor.POSTGRESQL, "CREATE TABLE t (a int)\n\nDO $$ BEGIN NULL; END $$"));
    }

    @Test
    void leRigheVuoteFraMoltiCommentiNonSeparanoIlWhere() {
        String sql = "DELETE FROM ordini" + "\n\n-- nota".repeat(5000) + "\n\nWHERE id = 1";
        assertWhole(SqlFlavor.POSTGRESQL, sql);
    }

    @Test
    void ilWhereInUnCommentoEseguibileRestaConIlDelete() {
        for (String condition : List.of("/*! WHERE id = 1 */", "/*!50000 WHERE id = 1 */", "/*M! WHERE id = 1 */")) {
            String sql = "DELETE FROM ordini\n\n-- solo un ordine\n" + condition;
            assertEquals(List.of(sql), split(SqlFlavor.MYSQL, sql + ";"));
            assertWhole(SqlFlavor.MYSQL, sql);
        }
    }

    private static void assertWhole(SqlFlavor flavor, String one) {
        assertEquals(List.of(one, "SELECT 9"), split(flavor, one + "\n\nSELECT 9"), flavor.name());
    }

    /** Senza punto e virgola SQL Server esegue tutto ciò che riceve: unire due istruzioni le fa partire insieme. */
    @Test
    void inSqlServerLaRigaVuotaTieneSeparateLeIstruzioniComplete() {
        for (String first : List.of("SET NOCOUNT ON", "SET XACT_ABORT ON", "SET IDENTITY_INSERT t ON",
                "ALTER DATABASE d SET ANSI_NULLS ON", "ALTER SEQUENCE s RESTART", "ALTER SCHEMA s TRANSFER dbo.t",
                "ALTER AUTHORIZATION ON t TO u", "ALTER TABLE t DISABLE TRIGGER ALL", "UPDATE STATISTICS t",
                "SELECT a, count(*) FROM t GROUP BY ALL a", "SELECT @on", "SELECT * FROM t", "EXEC p", "EXEC p @a = 1",
                "IF @open = 1 DELETE FROM t WHERE id = 1",
                "WHILE 1 = 0 BREAK", "WHILE 1 = 0 CONTINUE", "INSERT INTO t DEFAULT VALUES", "TRUNCATE TABLE t",
                "CREATE TABLE t (a int)", "MERGE INTO t USING u ON t.a = u.a WHEN MATCHED THEN DELETE")) {
            for (String second : List.of("DELETE FROM t", "UPDATE t SET a = 1", "TRUNCATE TABLE t", "DROP TABLE t",
                    "WITH c AS (SELECT 1 a) DELETE FROM c", "SET NOCOUNT ON", "SELECT 2", "EXEC p", "COMMIT",
                    "IF 1 = 1 DELETE FROM t")) {
                assertEquals(List.of(first, second), split(SqlFlavor.SQLSERVER, first + "\n\n" + second));
            }
        }
    }

    @Test
    void inSqlServerUnaQueryTraParentesiDopoUnComandoStaASe() {
        assertEquals(List.of("COMMIT", "(SELECT 1)"), split(SqlFlavor.SQLSERVER, "COMMIT\n\n(SELECT 1)"));
        assertWhole(SqlFlavor.SQLSERVER, "INSERT INTO t\n\n(SELECT a FROM u)");
        assertWhole(SqlFlavor.SQLSERVER, "DELETE FROM t WHERE id IN\n\n(SELECT a FROM u)");
    }

    @Test
    void returnTieneLeIstruzioniSuccessiveFinoAlGo() {
        for (String exit : List.of("RETURN;", "IF 1 = 1 RETURN;", "IF 1 = 0 RETURN (1)", "IF 1 = 0\n\nRETURN")) {
            String batch = exit + "\n\nDELETE FROM t";
            assertEquals(List.of("SELECT 1", batch, "SELECT 2"),
                    split(SqlFlavor.SQLSERVER, "SELECT 1;\n" + batch + ";\nGO\nSELECT 2;"));
            assertEquals(StatementKind.DESTRUCTIVE, SqlClassifier.classify(batch, SqlFlavor.SQLSERVER));
        }
        assertEquals(List.of("SELECT 'RETURN'", "SELECT 2"),
                split(SqlFlavor.SQLSERVER, "SELECT 'RETURN'; SELECT 2;"));
    }

    @Test
    void unDeleteConLaRigaVuotaPrimaDelWhereNonRisultaSenzaWhere() {
        List<String> statements = split(SqlFlavor.POSTGRESQL, "DELETE FROM ordini\n\nWHERE id = 1");
        assertEquals(1, statements.size());
        assertEquals(StatementKind.DML, SqlClassifier.classify(statements.getFirst(), SqlFlavor.POSTGRESQL));
    }

    @Test
    void inSqlServerLaRigaVuotaNonStaccaIlComandoDalSuoIf() {
        for (String one : List.of("IF EXISTS (SELECT 1 FROM t)\n\nDELETE FROM t",
                "IF @open = 1\n\nDELETE FROM t", "WHILE 1 = 0\n\nBREAK",
                "IF @x = @start AND kill = 2\n\nTRUNCATE TABLE t",
                "WHILE @close < 10\n\nDELETE TOP (1) FROM t",
                "IF OBJECT_ID('t') IS NOT NULL\n\nDROP TABLE t",
                "IF @@ROWCOUNT = 0\n\nPRINT 'a'\n\nELSE\n\nDELETE FROM t",
                "DROP TABLE\n\nIF EXISTS t")) {
            assertEquals(List.of(one, "SELECT 1"), split(SqlFlavor.SQLSERVER, one + "\n\nSELECT 1"));
        }
        assertEquals(List.of("SET IDENTITY_INSERT t ON", "INSERT INTO t (id) VALUES (1)", "EXEC p"),
                split(SqlFlavor.SQLSERVER, "SET IDENTITY_INSERT t ON\n\nINSERT INTO t (id) VALUES (1)\n\nEXEC p"));
        assertEquals(List.of("SELECT 1", "IF 1 = 1 DELETE FROM t"),
                split(SqlFlavor.SQLSERVER, "SELECT 1\n\nIF 1 = 1 DELETE FROM t"));
    }

    @Test
    void unaRigaVuotaStaccaSempreIComandiDelClient() {
        assertEquals(List.of("@set a = 1", "SELECT 1", "@export f.csv\nDELETE FROM t\n\nWHERE id = 1", "SELECT 2"),
                split(SqlFlavor.SQLITE, "@set a = 1\n\nSELECT 1\n\n@export f.csv\nDELETE FROM t\n\nWHERE id = 1"
                        + "\n\nSELECT 2"));
        assertEquals(List.of("SELECT * FROM t WHERE a =\n\n@p"),
                split(SqlFlavor.SQLSERVER, "SELECT * FROM t WHERE a =\n\n@p"));
    }

    @Test
    void leStringheDollaroDiPostgresRestanoIntere() {
        String fn = "CREATE FUNCTION f() RETURNS int AS $body$ BEGIN; RETURN 1; END; $body$ LANGUAGE plpgsql";
        assertEquals(List.of(fn, "SELECT f()"), split(SqlFlavor.POSTGRESQL, fn + ";\nSELECT f();"));
    }

    @Test
    void unBloccoOracleSiChiudeConLoSlash() {
        String block = "CREATE OR REPLACE PROCEDURE p IS\nBEGIN\n  NULL;\nEND;";
        assertEquals(List.of(block, "SELECT 1 FROM dual"),
                split(SqlFlavor.ORACLE, block + "\n/\nSELECT 1 FROM dual;"));
    }

    @Test
    void unBloccoAnonimoNonSiSpezzaSuiPuntiEVirgolaInterni() {
        String block = "BEGIN\n  UPDATE t SET a = 1 WHERE id = 1;\n  COMMIT;\nEND;";
        assertEquals(List.of(block), split(SqlFlavor.ORACLE, block + "\n/"));
    }

    @Test
    void lIstruzioneCorrenteEQuellaSottoIlCursore() {
        String script = "SELECT 1;\nSELECT 22;\nSELECT 333;";
        var splitter = new SqlScriptSplitter(SqlFlavor.STANDARD);
        assertEquals("SELECT 22", splitter.statementAt(script, script.indexOf("22")).orElseThrow().text());
        assertEquals("SELECT 333", splitter.statementAt(script, script.length()).orElseThrow().text());
    }

    @Test
    void leQStringOracleNonSiChiudonoSulPrimoApice() {
        assertEquals(List.of("SELECT q'[it's; ok]' FROM dual", "SELECT 2 FROM dual"),
                split(SqlFlavor.ORACLE, "SELECT q'[it's; ok]' FROM dual; SELECT 2 FROM dual;"));
    }

    @Test
    void leParentesiQuadreDiSqlServerRestanoIntereESenzaParametri() {
        String text = "SELECT 1 AS [prova;anno]; SELECT 2 AS [prova:anno]; SELECT 3 AS [a]];b];";
        assertEquals(List.of("SELECT 1 AS [prova;anno]", "SELECT 2 AS [prova:anno]", "SELECT 3 AS [a]];b]"),
                split(SqlFlavor.SQLSERVER, text));
        assertTrue(new SqlLexer(SqlFlavor.SQLSERVER).tokenize(text).stream()
                .noneMatch(t -> t.type() == TokenType.PARAMETER));
    }

    @Test
    void unDeclareRestaConLeIstruzioniCheNeUsanoLeVariabili() {
        assertEquals(List.of("DECLARE @utente int = 2; SELECT @utente"),
                split(SqlFlavor.SQLSERVER, "DECLARE @utente int = 2; SELECT @utente;"));
        assertEquals(List.of("SELECT 0", "DECLARE @a int = 1, @b int;\nSET @b = 2;\n\nSELECT 5;\nSELECT @B",
                "DELETE FROM t WHERE id = 1"), split(SqlFlavor.SQLSERVER, "SELECT 0;\nDECLARE @a int = 1, @b int;\n"
                + "SET @b = 2;\n\nSELECT 5;\nSELECT @B;\nDELETE FROM t WHERE id = 1;"));
        assertEquals(List.of("DECLARE @a int = 1; DECLARE @b int = @a; SELECT @b"),
                split(SqlFlavor.SQLSERVER, "DECLARE @a int = 1; DECLARE @b int = @a; SELECT @b;"));
        assertEquals(List.of("DECLARE @a int = 1; IF @a = 2 SELECT 1; ELSE SELECT 2", "SELECT 3"),
                split(SqlFlavor.SQLSERVER, "DECLARE @a int = 1; IF @a = 2 SELECT 1; ELSE SELECT 2; SELECT 3;"));
        assertEquals(List.of("DECLARE c CURSOR FOR SELECT 1; OPEN c; CLOSE c", "SELECT @@ROWCOUNT"),
                split(SqlFlavor.SQLSERVER, "DECLARE c CURSOR FOR SELECT 1; OPEN c; CLOSE c; SELECT @@ROWCOUNT;"));
    }

    @Test
    void unDeclareNonPassaIlGoNeUnaRoutineConLoStessoParametro() {
        assertEquals(List.of("DECLARE @a int = 1; SELECT @a", "SELECT @a"),
                split(SqlFlavor.SQLSERVER, "DECLARE @a int = 1; SELECT @a;\nGO\nSELECT @a;"));
        assertEquals(List.of("DECLARE @a int = 1; SELECT @a", "DECLARE @a int = 2; SELECT @a"),
                split(SqlFlavor.SQLSERVER, "DECLARE @a int = 1; SELECT @a; DECLARE @a int = 2; SELECT @a;"));
        String routine = "CREATE PROCEDURE p @a int AS BEGIN DECLARE @b int = @a; SELECT @b; END";
        assertEquals(List.of("DECLARE @a int = 1; SELECT @a", routine, "EXEC p @a = 1, @b = 2"),
                split(SqlFlavor.SQLSERVER, "DECLARE @a int = 1; SELECT @a; " + routine + "; EXEC p @a = 1, @b = 2;"));
        String open = "CREATE PROCEDURE p AS DECLARE @b int = 1; SELECT @b; SELECT 2";
        assertEquals(List.of(open, "SELECT 3"), split(SqlFlavor.SQLSERVER, open + ";\ngo\nSELECT 3"));
    }

    @Test
    void ilGoDaSoloSullaRigaDivideENonArrivaAlServer() {
        assertEquals(List.of("SELECT 1", "SELECT 2", "SELECT 3", "SELECT 4"),
                split(SqlFlavor.SQLSERVER, "SELECT 1\nGO\nSELECT 2;\n  go  \r\nSELECT 3\nGo -- fine\nSELECT 4\nGO"));
        assertEquals(List.of("SELECT 1 AS go", "SELECT 'a\nGO\nb' /*\nGO\n*/, [x\nGO\n]", "SELECT going\nFROM t"),
                split(SqlFlavor.SQLSERVER, "SELECT 1 AS go;\nSELECT 'a\nGO\nb' /*\nGO\n*/, [x\nGO\n];\n"
                        + "SELECT going\nFROM t"));
        assertEquals(List.of("SELECT 1\nGO\nSELECT 2"), split(SqlFlavor.STANDARD, "SELECT 1\nGO\nSELECT 2"));
    }

    @Test
    void ilBeginTranDiSqlServerNonApreUnBlocco() {
        assertEquals(List.of("BEGIN TRAN", "UPDATE t SET a = 1", "COMMIT"),
                split(SqlFlavor.SQLSERVER, "BEGIN TRAN;\nUPDATE t SET a = 1;\nCOMMIT;"));
    }

    @Test
    void soloUnLottoConPiuIstruzioniHaPiuRisultati() {
        assertFalse(SqlScriptSplitter.severalResults("SELECT 1", SqlFlavor.SQLSERVER));
        assertFalse(SqlScriptSplitter.severalResults("DECLARE @a int = (SELECT 1); SELECT @a UNION ALL SELECT 2",
                SqlFlavor.SQLSERVER));
        assertTrue(SqlScriptSplitter.severalResults("DECLARE @a int = 1; SELECT @a; SELECT 2", SqlFlavor.SQLSERVER));
        assertTrue(SqlScriptSplitter.severalResults("DECLARE @a int = 1; UPDATE t SET x = @a WHERE id = 1; SELECT @a",
                SqlFlavor.SQLSERVER));
        assertFalse(SqlScriptSplitter.severalResults("DECLARE a CURSOR FOR SELECT 1; SELECT 2", SqlFlavor.POSTGRESQL));
    }
}
