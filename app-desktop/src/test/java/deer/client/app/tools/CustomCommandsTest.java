package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CustomCommandsTest {
    @Test
    void unValoreRestaNelSuoArgomentoENonSiRisostituisce() {
        List<String> missing = new ArrayList<>();
        assertEquals(List.of("--in", "a b; rm {server}", "{password}", ""),
                CustomCommands.expand(List.of("--in", "{selection}", "{password}", "{file}"),
                        Map.of("selection", "a b; rm {server}", "server", "x"), missing));
        assertEquals(List.of("{file}"), missing);
    }

    @Test
    void ilNomeSiCitaParteAParte() {
        assertEquals("\"dbo\".\"a\"\"; drop\"",
                CustomCommands.quoted("[dbo].a\"; drop", s -> '"' + s.replace("\"", "\"\"") + '"'));
    }
}
