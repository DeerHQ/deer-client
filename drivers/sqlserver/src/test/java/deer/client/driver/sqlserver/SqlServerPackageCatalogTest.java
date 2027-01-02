package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class SqlServerPackageCatalogTest {

    @Test
    void ilValoreSensibileNonSiMostra() {
        var statement = SqlServerPackageCatalog.execute(Map.of("folder", "f", "project", "p", "package", "a.dtsx"),
                Map.of("reference", "", "values", "Righe=10", "sensitiveName", "Chiave",
                        "sensitiveValue", "segreto'1")).getFirst();
        assertTrue(statement.sql().contains("segreto''1"));
        assertFalse(statement.shown().contains("segreto"));
    }
}
