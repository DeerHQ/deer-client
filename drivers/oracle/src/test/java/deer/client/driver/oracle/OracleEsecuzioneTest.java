package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ServerMessage;
import java.util.List;
import org.junit.jupiter.api.Test;

/** DBMS_OUTPUT e limite di Oracle, senza un server: il blocco, le righe lette e la sintassi. */
class OracleEsecuzioneTest {

    @Test
    void ilBloccoLeggeConGetLinesEUnisceLeRighe() {
        assertTrue(OracleServerOutput.GET_LINES.contains("DBMS_OUTPUT.GET_LINES(l, n)"));
        assertTrue(OracleServerOutput.ENABLE.contains("DBMS_OUTPUT.ENABLE(NULL)"));
        assertEquals(List.of(new ServerMessage(ServerMessage.Kind.OUTPUT, "uno"),
                new ServerMessage(ServerMessage.Kind.OUTPUT, ""),
                new ServerMessage(ServerMessage.Kind.OUTPUT, "tre")), OracleServerOutput.lines("3:uno0:3:tre", 3));
        assertEquals(List.of(), OracleServerOutput.lines(null, 0));
        assertEquals(List.of(new ServerMessage(ServerMessage.Kind.OUTPUT, "a:\n🚲"),
                new ServerMessage(ServerMessage.Kind.OUTPUT, "ultimo")), OracleServerOutput.lines("5:a:\n🚲6:ultimo", 2));
    }

    @Test
    void ilLimiteEFetchFirstEIlDdlNonETransazionale() {
        OraclePlugin plugin = new OraclePlugin();
        assertEquals("SELECT * FROM t ORDER BY 1\nFETCH FIRST 10 ROWS ONLY",
                plugin.limitQuery("SELECT * FROM t ORDER BY 1;", 10));
        assertFalse(plugin.transactionalDdl());
    }
}
