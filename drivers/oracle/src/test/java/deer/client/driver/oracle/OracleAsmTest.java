package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class OracleAsmTest {
    @Test
    void senzaMargineIlDiscoNonSiToglie() {
        assertTrue(OracleAsm.removal(Map.of("GROUP_NAME", "DATA", "GROUP_FREE_MB", "100", "TOTAL_MB", "200",
                "GROUP_REQUIRED_MB", "0")).isPresent());
        assertTrue(OracleAsm.removal(Map.of("GROUP_NAME", "DATA", "GROUP_FREE_MB", "900", "TOTAL_MB", "200",
                "GROUP_REQUIRED_MB", "200")).isEmpty());
        assertEquals(1, OracleAsm.actions("ora.asm.files", new OraclePlugin()).size() + 1);
    }
}
