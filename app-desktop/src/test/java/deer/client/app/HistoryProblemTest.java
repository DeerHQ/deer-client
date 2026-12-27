package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;

class HistoryProblemTest {

    @Test
    void laLibreriaNativaBloccataSiRiconosceDallaCausa() {
        var e = new SQLException("Error opening connection",
                new Exception("No native library found for os.name=Windows, os.arch=x86_64"));
        HistoryProblem p = HistoryProblem.of(e);
        assertTrue(p.nativeLibrary());
        assertEquals("Error opening connection: No native library found for os.name=Windows, os.arch=x86_64",
                p.cause());
    }

    @Test
    void unErroreDiLinkSiRiconosceAncheSenzaMessaggio() {
        assertTrue(HistoryProblem.of(new UnsatisfiedLinkError()).nativeLibrary());
    }

    @Test
    void unFileRovinatoNonEUnaLibreriaNativa() {
        HistoryProblem p = HistoryProblem.of(new SQLException("[SQLITE_NOTADB] file is not a database"));
        assertFalse(p.nativeLibrary());
        assertEquals("[SQLITE_NOTADB] file is not a database", p.cause());
    }

    @Test
    void iMessaggiRipetutiNellaCatenaSiScrivonoUnaVolta() {
        var inner = new SQLException("disk I/O error");
        assertEquals("disk I/O error", HistoryProblem.of(new SQLException("disk I/O error", inner)).cause());
    }
}
