package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class PostgresDebuggerTest {
    @Test
    void ilCorpoComincia_nellaRigaDelDelimitatoreDiOgniDefinizione() {
        String text = "CREATE OR REPLACE FUNCTION a()\n RETURNS void\nAS $function$\nBEGIN\nEND\n$function$;\n\n"
                + "CREATE OR REPLACE PROCEDURE a(x integer)\nAS $procedure$\nBEGIN\nEND\n$procedure$;\n";
        assertEquals(List.of(2, 8), new PostgresDebugger().bodyStarts(text));
    }

    @Test
    void laChiamataDiEsempioHaGliArgomentiInUnCommento() {
        assertEquals("CALL s.p(NULL /* x integer */)", PostgresDebugger.callTemplate("s.p", true, "x integer"));
        assertEquals("SELECT * FROM s.f()", PostgresDebugger.callTemplate("s.f", false, ""));
    }

    @Test
    void recordEVettoriSiApronoCampoPerCampo() {
        var fields = PostgresValues.fields(List.of(new String[] {"a", "integer"}, new String[] {"b", "text"},
                new String[] {"c", "text"}), "(1,\"x, \"\"y\"\"\",)", false);
        assertEquals("b", fields.get(1).name());
        assertEquals("x, \"y\"", fields.get(1).value());
        assertEquals(null, fields.get(2).value());
        var items = PostgresValues.elements("integer[]", "[0:1]={5,NULL}", false);
        assertEquals("[0]", items.getFirst().name());
        assertEquals(null, items.get(1).value());
        assertEquals("{3,4}", PostgresValues.elements("integer[]", "{{1,2},{3,4}}", false).get(1).value());
    }

    @Test
    void laProvaDiUnTriggerEUnaIstruzioneDellEventoGiusto() {
        assertEquals("INSERT INTO s.t DEFAULT VALUES", PostgresDebugger.triggerTemplate("s.t", 7, "id"));
        assertEquals("UPDATE s.t SET id = id WHERE NULL /* id = 1 */", PostgresDebugger.triggerTemplate("s.t", 19, "id"));
    }
}
