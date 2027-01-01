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
}
