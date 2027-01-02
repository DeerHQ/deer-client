package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OracleCatalogObjectsTest {
    @Test
    void unaClasseJavaSiEliminaConIlSuoTipo() {
        var actions = OracleCatalogObjects.actions("ora.catalog.java", new OraclePlugin());
        assertEquals("DROP JAVA CLASS \"A\".\"x/Y\";", actions.getLast().statements()
                .apply(Map.of("OWNER", "A", "NAME", "x/Y", "OBJECT_TYPE", "JAVA CLASS"), List.of()).getFirst().sql());
    }
}
