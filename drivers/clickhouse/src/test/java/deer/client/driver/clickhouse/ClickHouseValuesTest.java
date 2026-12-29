package deer.client.driver.clickhouse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ClickHouseValuesTest {
    private static Object[] tuple(Object... values) {
        return values;
    }

    @Test
    void unaTuplaSiScriveComeLaScriveIlServer() {
        assertEquals("(1,'sì')", ClickHouseValues.text(tuple((short) 1, "sì")));
        assertEquals("(1,(2,'l\\'a \\\\ b\\n'),[3,4],NULL)",
                ClickHouseValues.text(tuple(1, tuple(2, "l'a \\ b\n"), List.of(3, 4), null)));
        assertEquals("(1.50,nan,-inf,2,true)", ClickHouseValues.text(
                tuple(new BigDecimal("1.50"), Double.NaN, Double.NEGATIVE_INFINITY, 2.0, true)));
        assertEquals("('2024-01-02 03:04:05.12')", ClickHouseValues.text(tuple(
                ZonedDateTime.of(2024, 1, 2, 3, 4, 5, 120_000_000, ZoneId.of("Europe/Rome")))));
    }

    @Test
    void unPuntoEUnaTuplaEUnAnelloUnArrayDiPunti() {
        assertEquals("(1.5,2.5)", ClickHouseValues.text(new double[] {1.5, 2.5}));
        assertEquals("[(0,0),(1,2)]", ClickHouseValues.text(new double[][] {{0, 0}, {1, 2}}));
    }

    @Test
    void soloLeMappeConUnaTuplaCambiano() {
        assertEquals("{'k':(1,'z')}", ClickHouseValues.text(Map.of("k", tuple(1, "z"))));
        assertNull(ClickHouseValues.text(Map.of("k", 1)));
        assertNull(ClickHouseValues.text(new byte[] {1}));
        assertNull(ClickHouseValues.text("testo"));
    }
}
