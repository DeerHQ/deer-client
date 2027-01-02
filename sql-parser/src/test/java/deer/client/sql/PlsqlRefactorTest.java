package deer.client.sql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PlsqlRefactorTest {
    private static final String CODE = """
            CREATE OR REPLACE PROCEDURE p IS
                v NUMBER := 0;
                spare NUMBER;
            BEGIN
                v := v + 1;
                DECLARE
                    v NUMBER;
                BEGIN
                    v := 2;
                END;
            END p;
            """;

    private static PlsqlRefactor of(String code) {
        return new PlsqlRefactor(code, SqlFlavor.ORACLE);
    }

    @Test
    void siRinominaSoloLaVariabileScelta() {
        String out = of(CODE).rename(CODE.indexOf("v :="), "total");
        assertTrue(out.contains("total := total + 1;"), out);
        assertTrue(out.contains("v := 2;"), out);
    }

    @Test
    void leTracceSiTolgonoSenzaLasciareSegni() {
        PlsqlRefactor code = of(CODE);
        String traced = code.addTraces(code.traceable());
        assertTrue(traced.contains("DBMS_OUTPUT"), traced);
        assertEquals(CODE, PlsqlRefactor.removeTraces(traced));
    }

    @Test
    void lEstrazionePassaLeVariabiliLocali() {
        int from = CODE.indexOf("v := v + 1;");
        String out = of(CODE).extract(from, from + "v := v + 1;".length(), "step");
        assertTrue(out.contains("PROCEDURE step(v IN OUT NUMBER) IS"), out);
        assertTrue(out.contains("step(v);"), out);
        String function = of(CODE).extract(from, from + "v := v + 1;".length(), "step", true);
        assertTrue(function.contains("v := step(v);"), function);
    }
}
