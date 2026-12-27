package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlScriptSplitter;
import java.util.List;
import org.junit.jupiter.api.Test;

/** «Copia SQL» del log delle query dà uno script rieseguibile. */
class QueryLogCopyTest {
    @Test
    void ilPuntoEVirgolaNonFinisceNelCommentoDiRiga() {
        String script = QueryLogView.script(List.of("SELECT 54 AS a -- secondo", "SELECT 52 AS a -- primo"));
        assertEquals("SELECT 54 AS a -- secondo\n;\nSELECT 52 AS a -- primo\n;", script);
        for (SqlFlavor flavor : List.of(SqlFlavor.POSTGRESQL, SqlFlavor.SQLITE, SqlFlavor.MYSQL)) {
            assertEquals(2, new SqlScriptSplitter(flavor).split(script).size(), flavor.name());
        }
    }

    @Test
    void ancheSeIlCommentoFinisceColPuntoEVirgola() {
        assertEquals("SELECT 1 -- x;\n;", QueryLogView.script(List.of("SELECT 1 -- x;")));
        assertEquals("SELECT 1 # x;\n;", QueryLogView.script(List.of("SELECT 1 # x;")));
    }

    @Test
    void laBarraInversaFraApiciNonAggiungeUnSecondoPuntoEVirgola() {
        assertEquals("SELECT 'C:\\';", QueryLogView.script(List.of("SELECT 'C:\\';")));
        assertEquals("SELECT 'it\\'s';", QueryLogView.script(List.of("SELECT 'it\\'s';")));
    }

    @Test
    void senzaCommentoDiRigaIlPuntoEVirgolaRestaSullaRiga() {
        assertEquals("SELECT 1;\nSELECT 2;\nSELECT '-- no';\nSELECT 3 /* c */;\nSELECT 4; -- fatto",
                QueryLogView.script(List.of("SELECT 1", " SELECT 2; ", "SELECT '-- no'", "SELECT 3 /* c */",
                        "SELECT 4; -- fatto")));
    }
}
