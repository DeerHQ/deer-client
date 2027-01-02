package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OracleRedefinitionTest {
    @Test
    void siControllanoIRequisitiPrimaDiCreare() {
        var sql = OracleRedefinition.start(new OraclePlugin(), Map.of("OWNER", "A", "TABLE_NAME", "T", "HAS_PK", "0"),
                List.of("", "", "", ""));
        assertTrue(sql.getFirst().sql().contains("CAN_REDEF_TABLE"));
        assertTrue(sql.getFirst().sql().contains("CONS_USE_ROWID"));
    }
}
