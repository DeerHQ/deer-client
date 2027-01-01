package deer.client.engine.script;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ScriptDialect;
import deer.client.sql.SqlFlavor;
import java.nio.file.NoSuchFileException;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ScriptProgramTest {
    private static ScriptProgram oracle(String script) {
        var dialect = new ScriptDialect(ScriptDialect.Style.SQLPLUS, Set.of("DEFINE", "CONNECT", "SET", "SPOOL"));
        return ScriptProgram.parse(script, new ScriptProgram.Options(dialect, SqlFlavor.ORACLE, false, null,
                file -> {
                    throw new NoSuchFileException(file.toString());
                }));
    }

    @Test
    void diConnectRestaIlSoloNomeDellaConnessione() {
        var program = oracle("CONNECT scott/segretissima@Prova\nSELECT 1 FROM dual\nconn a/altrasegreta@Due;\n");
        assertEquals(List.of("Prova", "Due"), program.connections());
        assertFalse((program.nodes() + " " + program.issues()).contains("segret"));
    }

    @Test
    void variabiliDaChiedereEComandiSegnalati() {
        var program = oracle("DEFINE a = 1\nUPDATE t\nSET x = &a, y = &manca;\nHOST rm -rf x\nVARIABLE n NUMBER\n");
        assertEquals(Set.of("MANCA"), program.variables().keySet());
        assertEquals(List.of("UPDATE t\nSET x = &a, y = &manca"), program.statements());
        assertTrue(program.blocked());
        assertEquals(List.of(4, 5), program.issues().stream().map(ScriptProgram.Issue::line).toList());
    }

    @Test
    void conSqlcmdSpentoIlTestoRestaTesto() {
        var dialect = new ScriptDialect(ScriptDialect.Style.SQLCMD, Set.of(":SETVAR"));
        var program = ScriptProgram.parse(":setvar a 1\nSELECT '$(a)'", new ScriptProgram.Options(dialect,
                SqlFlavor.SQLSERVER, false, null, file -> ""));
        assertTrue(program.variables().isEmpty());
        assertTrue(program.statements().getFirst().startsWith(":setvar"));
    }
}
