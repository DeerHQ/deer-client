package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class OracleUpgradeTest {
    @Test
    void leRegoleDipendonoDallaDestinazione() {
        assertFalse(OracleUpgrade.sql(19).contains("NON-CDB"));
        assertTrue(OracleUpgrade.sql(21).contains("NON-CDB"));
        assertTrue(OracleUpgrade.sql(23).contains("TRADITIONAL AUDITING"));
    }
}
