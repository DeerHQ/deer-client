package deer.client.sql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class CodeStructureTest {
    private static final String BODY = """
            CREATE OR REPLACE PACKAGE BODY conti AS
              PROCEDURE chiudi(p_id IN NUMBER, p_nota IN VARCHAR2 DEFAULT 'x') IS
                v_n NUMBER := 0;
              BEGIN
                DECLARE
                  v_n VARCHAR2(10);
                BEGIN
                  v_n := 'a';
                END;
                v_n := 1;
                chiudi(1, 'b');
              END chiudi;
              FUNCTION saldo RETURN NUMBER IS
              BEGIN
                RETURN CASE WHEN 1 = 1 THEN 1 END;
              END;
              PROCEDURE rotta IS
              BEGIN
                IF THEN (;
            END conti;
            /
            """;

    @Test
    void leRoutineRestanoAncheConUnErrorePiuAvanti() {
        CodeStructure s = CodeStructure.parse(BODY, SqlFlavor.ORACLE);
        List<String> names = s.roots().getFirst().children().stream().map(CodeStructure.Node::name).toList();
        assertEquals(List.of("chiudi", "saldo", "rotta"), names);
    }

    @Test
    void laVariabileInternaNascondeQuellaEsterna() {
        CodeStructure s = CodeStructure.parse(BODY, SqlFlavor.ORACLE);
        assertEquals("VARCHAR2(10)", s.declarationAt(BODY.indexOf("v_n := 'a'")).orElseThrow().type());
        assertEquals("NUMBER", s.declarationAt(BODY.indexOf("v_n := 1")).orElseThrow().type());
        CodeStructure.Call call = s.callAt(BODY.indexOf("'b'")).orElseThrow();
        assertEquals(1, call.argument());
        assertEquals("p_nota IN VARCHAR2 = 'x'", call.overloads().getFirst().params().get(1).text());
    }

    @Test
    void parametriEVariabiliTransactSql() {
        String sql = "CREATE PROCEDURE dbo.p @a int, @b varchar(5) = 'x' OUTPUT AS\nBEGIN\n  DECLARE @c int;\n"
                + "  BEGIN\n    SET @c = @a;\n  END\nEND\nGO\nEXEC p 1, ";
        CodeStructure s = CodeStructure.parse(sql, SqlFlavor.SQLSERVER);
        assertEquals(2, s.roots().getFirst().params().size());
        assertEquals("int", s.declarationAt(sql.indexOf("@c = ")).orElseThrow().type());
        assertTrue(s.callAt(sql.length()).isPresent());
    }

    @Test
    void specificaECorpoSeparatiECopiaRinominata() {
        String both = "CREATE OR REPLACE PACKAGE a AS\n PROCEDURE p;\nEND a;\n/\n"
                + "CREATE OR REPLACE PACKAGE BODY a AS\n PROCEDURE p IS BEGIN NULL; END;\nEND a;\n/\n";
        assertEquals(2, CodeStructure.specAndBody(both, SqlFlavor.ORACLE).size());
        String copy = CodeStructure.renamed(both, "b", SqlFlavor.ORACLE);
        assertTrue(copy.startsWith("CREATE PACKAGE b AS"), copy);
        assertTrue(copy.contains("CREATE PACKAGE BODY b AS") && copy.contains("END b;"), copy);
    }

    @Test
    void unPackageDiMigliaiaDiRigheElencaTutteLeRoutine() {
        StringBuilder sql = new StringBuilder("CREATE OR REPLACE PACKAGE BODY grande AS\n");
        for (int i = 0; i < 1000; i++) {
            sql.append("  PROCEDURE p").append(i).append(" IS\n  BEGIN\n    IF 1 = 1 THEN NULL; END IF;\n")
                    .append("  END;\n\n");
        }
        CodeStructure s = CodeStructure.parse(sql.append("END;\n/\n").toString(), SqlFlavor.ORACLE);
        List<CodeStructure.Node> routines = s.roots().getFirst().children();
        assertEquals(1000, routines.size());
        assertEquals(1 + 999 * 5, routines.getLast().line());
    }
}
