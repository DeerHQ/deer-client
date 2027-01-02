package deer.client.engine.script;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class ScriptVariablesTest {
    @Test
    void unBloccoUsaUnaSolaVariabileLocalePerNome() {
        var v = new ScriptVariables();
        v.declare("n", "NUMBER", "");
        assertEquals("DECLARE\n  deer_N NUMBER := ?;\nBEGIN\nBEGIN deer_N := 1; deer_N := deer_N + 1; END;\n"
                + "  ? := deer_N;\nEND;", v.binds("BEGIN :n := 1; :N := :n + 1; END;").orElseThrow().sql());
        assertEquals("SELECT ? FROM dual", v.binds("SELECT :n FROM dual").orElseThrow().sql());
        assertTrue(v.binds("SELECT ':n' FROM dual").isEmpty());
    }

    @Test
    void breakToglieIValoriRipetuti() {
        var layout = new ScriptLayout();
        layout.command("BREAK", "ON a SKIP 1");
        var printer = layout.new Printer(List.of("a", "b"));
        assertEquals(List.of("x\t1"), printer.row(List.of("x", 1)));
        assertEquals(List.of("\t2"), printer.row(List.of("x", 2)));
        assertEquals(List.of("", "y\t3"), printer.row(List.of("y", 3)));
    }
}
