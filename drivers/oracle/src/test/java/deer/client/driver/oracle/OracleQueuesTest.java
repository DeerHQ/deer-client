package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class OracleQueuesTest {
    @Test
    void laCodaDiErroreSiRiconosce() {
        assertTrue(OracleQueues.exception(Map.of("QUEUE_TYPE", "EXCEPTION_QUEUE")));
        assertFalse(OracleQueues.exception(Map.of("QUEUE_TYPE", "NORMAL_QUEUE")));
    }
}
