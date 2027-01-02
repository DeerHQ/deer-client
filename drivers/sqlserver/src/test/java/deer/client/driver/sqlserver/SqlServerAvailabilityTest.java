package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import deer.client.db.admin.ToolText;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SqlServerAvailabilityTest {
    @Test
    void senzaRecuperoCompletoIlGruppoNonSiCrea() {
        Map<String, String> row = Map.of("HADR", "1", "RECOVERY_MODEL", "SIMPLE");
        assertEquals(ToolText.AG_NOT_FULL.text(), SqlServerAvailability.missing(row).orElseThrow());
    }

    @Test
    void leParoleChiaveFuoriElencoSiRifiutano() {
        assertThrows(IllegalArgumentException.class, () -> SqlServerAvailability.oneOf("x; DROP", "NONE"));
    }
}
