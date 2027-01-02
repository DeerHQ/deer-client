package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class OracleNetworkTest {
    @Test
    void lErroreDiSintassiHaLaSuaRiga() {
        var files = new OracleNetwork();
        assertEquals(0, files.errorLine("# (commento\nA=(B=\"(\")\n"));
        assertEquals(2, files.errorLine("\nA=(B=(C=1)\n"));
    }
}
