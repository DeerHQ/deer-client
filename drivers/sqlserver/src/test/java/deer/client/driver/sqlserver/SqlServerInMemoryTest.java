package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SqlServerInMemoryTest {
    @Test
    void catenaLungaSoloOltreDue() {
        assertTrue(SqlServerInMemory.longChain("7"));
        assertFalse(SqlServerInMemory.longChain("1"));
        assertFalse(SqlServerInMemory.longChain(""));
    }
}
