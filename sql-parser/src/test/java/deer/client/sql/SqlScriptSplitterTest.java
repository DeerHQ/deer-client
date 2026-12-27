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

    @Test
    void unaRigaVuotaChiudeLIstruzione() {
        assertEquals(List.of("SELECT 1", "SELECT 2"), split(SqlFlavor.STANDARD, "SELECT 1\n\nSELECT 2"));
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
