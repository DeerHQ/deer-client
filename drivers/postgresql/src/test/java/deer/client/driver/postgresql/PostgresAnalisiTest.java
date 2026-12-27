package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** L'SQL dell'analisi dei risultati per PostgreSQL e PostGIS. */
class PostgresAnalisiTest {
    private final PostgresPlugin plugin = new PostgresPlugin();

    @Test
    void geometryEGeographyDiPostgisSiLeggonoConStAsText() {
        assertTrue(plugin.isSpatialType("geometry"));
        assertTrue(plugin.isSpatialType("geography"));
        assertTrue(plugin.isSpatialType("\"public\".\"geometry\""));
        assertFalse(plugin.isSpatialType("bytea"));
        assertEquals("SELECT \"id\", ST_AsText(\"geom\") AS \"geom\"\nFROM (\nSELECT * FROM luoghi\n) deer_q",
                plugin.spatialWktQuery("SELECT * FROM luoghi", List.of("id", "geom"), Set.of("geom")));
    }

    @Test
    void ilLimiteELimit() {
        assertEquals("SELECT 1\nLIMIT 3", plugin.analysisLimit("SELECT 1", 3));
    }
}
