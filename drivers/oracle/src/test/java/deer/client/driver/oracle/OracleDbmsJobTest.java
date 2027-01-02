package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class OracleDbmsJobTest {

    @Test
    void lIntervalloDiDbmsJobDiventaUnaRipetizione() {
        assertEquals("FREQ=DAILY;INTERVAL=1", OracleJobObjects.repeat("SYSDATE + 1"));
        assertEquals("FREQ=MINUTELY;INTERVAL=5", OracleJobObjects.repeat("sysdate+5/1440"));
        assertEquals("FREQ=HOURLY;INTERVAL=1", OracleJobObjects.repeat("SYSDATE+1/24"));
        assertEquals("", OracleJobObjects.repeat(null));
        assertNull(OracleJobObjects.repeat("TRUNC(SYSDATE)+1"));
    }
}
