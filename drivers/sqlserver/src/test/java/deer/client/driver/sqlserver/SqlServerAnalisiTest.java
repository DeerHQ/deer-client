package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** L'SQL dell'analisi dei risultati per SQL Server: tabelle derivate, limite e geometrie. */
class SqlServerAnalisiTest {
    private final SqlServerPlugin plugin = new SqlServerPlugin();

    @Test
    void unOrderByNellaTabellaDerivataPrendeOffsetZero() {
        assertEquals("(\nSELECT * FROM t ORDER BY a\nOFFSET 0 ROWS\n) deer_q",
                plugin.derivedTable("SELECT * FROM t ORDER BY a;"));
        assertEquals("(\nSELECT TOP 5 * FROM t ORDER BY a\n) deer_q", plugin.derivedTable("SELECT TOP 5 * FROM t ORDER BY a"));
        assertEquals("(\nSELECT * FROM t\n) deer_q", plugin.derivedTable("SELECT * FROM t"));
    }

    @Test
    void ilLimiteUsaOffsetFetchConUnOrdineNeutroSeManca() {
        assertEquals("SELECT * FROM t\nORDER BY (SELECT NULL)\nOFFSET 0 ROWS FETCH NEXT 10 ROWS ONLY",
                plugin.analysisLimit("SELECT * FROM t", 10));
        String top = plugin.topValuesQuery("SELECT * FROM t ORDER BY a", "a", 10);
        assertTrue(top.endsWith("ORDER BY COUNT(*) DESC\nOFFSET 0 ROWS FETCH NEXT 10 ROWS ONLY"), top);
        assertFalse(top.contains("LIMIT"));
    }

    @Test
    void geometryEGeographySiLeggonoConStAsText() {
        assertTrue(plugin.isSpatialType("geometry"));
        assertTrue(plugin.isSpatialType("GEOGRAPHY"));
        assertFalse(plugin.isSpatialType("varbinary"));
        String g = plugin.quoteIdentifier("forma");
        assertEquals("SELECT " + plugin.quoteIdentifier("id") + ", " + g + ".STAsText() AS " + g
                + "\nFROM (\nSELECT * FROM t\n) deer_q",
                plugin.spatialWktQuery("SELECT * FROM t", List.of("id", "forma"), Set.of("forma")));
    }
}
