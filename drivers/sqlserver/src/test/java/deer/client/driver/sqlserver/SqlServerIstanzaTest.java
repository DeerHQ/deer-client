package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SqlServerIstanzaTest {
    @Test
    void ilPassaggioSiOffreSoloAUnaReplicaSincronizzata() {
        Map<String, String> row = new HashMap<>(Map.of("IS_LOCAL", "1", "ROLE", "SECONDARY",
                "AVAILABILITY_MODE", "SYNCHRONOUS_COMMIT", "FAILOVER_READY", "1", "NOT_SYNCHRONIZED", "0"));
        assertTrue(SqlServerInstance.failoverRefusal(row).isEmpty());
        row.put("NOT_SYNCHRONIZED", "1");
        assertEquals(SqlServerInstanceText.NOT_SYNCHRONIZED,
                SqlServerInstance.failoverRefusal(row).orElseThrow().code());
    }
}
