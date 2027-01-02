package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ExplainedArgumentException;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OracleRestoreTest {
    @Test
    void unIstanteNonCopertoNonProduceLoScript() {
        var row = Map.of("FIRST_BACKUP", "2026-01-01 00:00:00", "LAST_REDO", "2026-02-01 00:00:00");
        assertThrows(ExplainedArgumentException.class, () -> OracleRestore.covered(row, "2025-12-31 23:59:59"));
        assertTrue(OracleRestore.database(OracleRestore.until(OracleRestore.covered(row, "2026-01-15 10:00:00")))
                .contains("SET UNTIL TIME \"TO_DATE('2026-01-15 10:00:00'"));
    }
}
