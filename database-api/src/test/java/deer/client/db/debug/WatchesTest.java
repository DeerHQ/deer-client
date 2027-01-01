package deer.client.db.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.debug.DebugSession.Variable;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class WatchesTest {
    private final List<Variable> variables = List.of(new Variable("riga", "t", "(1)", false,
            List.of(new Variable("voci", "integer[]", "{7}", false,
                    List.of(new Variable("[1]", "integer", "7", false))))));

    @Test
    void siLeggonoCampiEdElementiEIlFuoriVisibilita() {
        assertEquals("7", Watches.resolve(variables, "RIGA.voci[1]").variable().value());
        assertEquals(Watches.Status.OUT_OF_SCOPE, Watches.resolve(variables, "altra").status());
        assertEquals(Watches.Status.NO_SUCH_PART, Watches.resolve(variables, "riga.manca").status());
        assertEquals(false, Watches.valid("nextval('s')"));
    }

    @Test
    void sottoIlCursoreSiPrendeFinoAllaParteToccata() {
        assertEquals("riga", Watches.at("x := riga.voci[1];", 6).orElseThrow());
        assertEquals("riga.voci", Watches.at("x := riga.voci[1];", 12).orElseThrow());
    }

    @Test
    void siSegnaSoloCiòCheÈCambiato() {
        assertEquals(Set.of("riga.voci[1]"),
                Watches.changed(Map.of("riga", "(1)", "riga.voci[1]", "6"), variables));
    }
}
