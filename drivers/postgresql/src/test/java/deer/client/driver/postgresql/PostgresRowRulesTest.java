package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PostgresRowRulesTest {
    @Test
    void bloccaTuttiSoloSenzaCriteri() {
        assertTrue(PostgresRowRules.blocksAll("t", "0"));
        assertFalse(PostgresRowRules.blocksAll("t", "1"));
        assertFalse(PostgresRowRules.blocksAll("f", "0"));
    }
}
