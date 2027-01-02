package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class SqlServerLogShippingTest {
    @Test
    void oltreLaSogliaOMaiAvvenutoEInRitardo() {
        assertTrue(SqlServerLogShipping.late(Map.of("L", "61", "THRESHOLD_MINUTES", "60"), "L"));
        assertTrue(SqlServerLogShipping.late(Map.of("L", "", "THRESHOLD_MINUTES", "60"), "L"));
        assertFalse(SqlServerLogShipping.late(Map.of("L", "5", "THRESHOLD_MINUTES", "60"), "L"));
    }
}
