package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** L'SQL dell'analisi dei risultati per Oracle: limite e geometrie. */
class OracleAnalisiTest {
    private final OraclePlugin plugin = new OraclePlugin();

    @Test
    void ilLimiteEFetchFirst() {
        assertEquals("SELECT * FROM t\nFETCH FIRST 10 ROWS ONLY", plugin.analysisLimit("SELECT * FROM t;", 10));
        assertTrue(plugin.topValuesQuery("SELECT * FROM t", "A", 5).endsWith("FETCH FIRST 5 ROWS ONLY"));
    }

    @Test
    void sdoGeometrySiLeggeConToWktGeometry() {
        assertTrue(plugin.isSpatialType("MDSYS.SDO_GEOMETRY"));
        assertTrue(plugin.isSpatialType("sdo_geometry"));
        assertFalse(plugin.isSpatialType("BLOB"));
        assertEquals("SDO_UTIL.TO_WKTGEOMETRY(\"G\")", plugin.spatialAsWkt("\"G\""));
    }

    @Test
    void laTabellaDerivataNonUsaAs() {
        assertFalse(plugin.derivedTable("SELECT 1 FROM dual").contains(" AS "));
    }
}
