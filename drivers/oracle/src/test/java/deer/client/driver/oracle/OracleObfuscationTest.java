package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class OracleObfuscationTest {
    @Test
    void loScriptRicreaLOggettoEIlTriggerNonEAmmesso() {
        OracleObfuscation o = new OracleObfuscation(new OraclePlugin());
        assertEquals("CREATE OR REPLACE procedure p is begin null; end;\n/\n",
                o.script(List.of("procedure p is\n", " begin null; end;\n")).replace("\n begin", " begin"));
        assertTrue(!o.allowed("TRIGGER") && o.specification("PACKAGE"));
        assertTrue(o.obfuscated(List.of("procedure p wrapped \n")));
    }
}
