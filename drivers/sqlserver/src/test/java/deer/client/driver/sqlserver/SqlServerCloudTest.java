package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SqlServerCloudTest {

    @Test
    void lIndirizzoRifiutatoELeRegoleTroppoAmpie() {
        assertEquals("203.0.113.7", SqlServerCloud.blockedAddress(40615, "Cannot open server 'x'. Client with IP"
                + " address '203.0.113.7' is not allowed to access the server.").orElseThrow());
        assertTrue(SqlServerCloud.broad("0.0.0.0", "255.255.255.255"));
        assertFalse(SqlServerCloud.broad("203.0.113.7", "203.0.113.7"));
    }
}
