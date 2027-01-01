package deer.client.engine.project;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class SegretiPacchettiTest {
    @Test
    void iValoriSensibiliSiMascherano() {
        assertTrue(Sensitive.name("ApiToken"));
        assertEquals("Password=••••; x ••••", Sensitive.mask("Password=abc123; x segreto", List.of("segreto")));
    }

    @Test
    void loStessoScriptIgnoraICommenti() {
        assertTrue(DeployReport.sameScript("/* a */\nDROP TABLE t;", "/* b */\n\nDROP TABLE t;"));
    }
}
