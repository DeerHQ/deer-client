package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class OracleApexTest {
    @Test
    void ilTestoCercatoEntraSoloComeLetterale() {
        String sql = OracleApex.search(new OraclePlugin().stringLiteral("a' OR 1=1 --"));
        assertTrue(sql.contains("UPPER('a'' OR 1=1 --')"));
    }
}
