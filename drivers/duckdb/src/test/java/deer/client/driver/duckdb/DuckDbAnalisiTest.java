package deer.client.driver.duckdb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Il tipo GEOMETRY dell'estensione spatial si legge con ST_AsText. */
class DuckDbAnalisiTest {
    @Test
    void ilTipoGeometryDellEstensioneSiLeggeConStAsText() {
        var plugin = new DuckDbPlugin();
        assertTrue(plugin.isSpatialType("GEOMETRY"));
        assertFalse(plugin.isSpatialType("BLOB"));
        assertEquals("ST_AsText(\"g\")", plugin.spatialAsWkt("\"g\""));
    }

    /** Una copia nel database federato riceve i testi della griglia: l'era non si perde. */
    @Test
    void unaDataAvantiCristoNonDiventaDopoCristo() {
        assertEquals(java.time.LocalDate.of(-43, 3, 15), DuckDbFileEngine.converter("DATE", 0).apply("0044-03-15 BC"));
        assertEquals(java.time.LocalDateTime.of(-43, 3, 15, 10, 11, 12, 1000),
                DuckDbFileEngine.toTimestamp("0044-03-15 10:11:12.000001 BC"));
    }

    /** Oltre i nove decimali, che DuckDB non ha, un file Parquet tiene il testo: niente si arrotonda. */
    @Test
    void oltreINanosecondiLaColonnaDelFileEUnTesto() {
        var files = new DuckDbPlugin().dataFileEngine().orElseThrow();
        assertEquals("VARCHAR", files.columnType(java.sql.Types.TIMESTAMP, "timestamp(12)"));
        assertEquals("VARCHAR", files.columnType(java.sql.Types.TIMESTAMP_WITH_TIMEZONE,
                "timestamp(10) with time zone"));
        assertEquals("TIMESTAMP", files.columnType(java.sql.Types.TIMESTAMP, "timestamp(9)"));
    }

    /** Le colonne di DuckDB non hanno il fuso: istanti e ore con lo scostamento ci vanno in UTC. */
    @Test
    void istantiEOreConLoScostamentoVannoInUtc() {
        assertEquals(java.time.LocalDateTime.of(2024, 10, 27, 0, 30, 0, 123_456_000),
                DuckDbFileEngine.toTimestamp("2024-10-27 02:30:00.123456+02:00"));
        assertEquals(java.time.LocalDateTime.of(2024, 10, 27, 1, 30, 0, 123_456_000),
                DuckDbFileEngine.toTimestamp("2024-10-27 02:30:00.123456+01:00"));
        assertEquals(java.time.LocalTime.of(9, 4, 56), DuckDbFileEngine.toTime("12:34:56+03:30"));
        assertEquals(java.time.LocalTime.of(5, 2, 3, 987_654_000), DuckDbFileEngine.toTime("01:02:03.987654-04"));
        assertEquals(java.time.LocalTime.of(1, 2, 3), DuckDbFileEngine.toTime("01:02:03Z"));
        assertEquals(java.time.LocalTime.of(1, 2, 3), DuckDbFileEngine.toTime("01:02:03"));
    }
}
