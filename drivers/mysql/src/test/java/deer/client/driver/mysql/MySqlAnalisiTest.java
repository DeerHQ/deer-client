package deer.client.driver.mysql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** I tipi spaziali di MySQL e MariaDB si leggono con ST_AsText. */
class MySqlAnalisiTest {
    @Test
    void iTipiSpazialiSiLeggonoConStAsText() {
        for (var plugin : new MySqlFamilyPlugin[] {new MySqlPlugin(), new MariaDbPlugin()}) {
            assertTrue(plugin.isSpatialType("GEOMETRY"));
            assertTrue(plugin.isSpatialType("point"));
            assertTrue(plugin.isSpatialType("MultiPolygon"));
            assertFalse(plugin.isSpatialType("BLOB"));
            assertEquals("ST_AsText(`g`)", plugin.spatialAsWkt("`g`"));
        }
    }
}
