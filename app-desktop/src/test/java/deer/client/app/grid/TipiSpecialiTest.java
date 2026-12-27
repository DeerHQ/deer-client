package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ValueKind;
import deer.client.engine.DataEditor;
import java.math.BigDecimal;
import java.sql.Types;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class TipiSpecialiTest {

    @Test
    void arrayWithSemicolonDelimiter() {
        String boxes = "{(3,4),(1,2);(8,9),(6,7);NULL}";
        List<String> elements = ArrayText.parse(boxes, ';');
        assertEquals(java.util.Arrays.asList("(3,4),(1,2)", "(8,9),(6,7)", null), elements);
        assertEquals(boxes, ArrayText.format(elements, boxes, ';'));
    }

    @Test
    void gliArraySiDividonoESiRicomponganoConVirgoletteENull() {
        assertEquals(List.of("1", "2", "3"), ArrayText.parse("{1,2,3}"));
        assertEquals(Arrays.asList("a b", null, "NULL", "x,y", "q\"t", ""),
                ArrayText.parse("{\"a b\",NULL,\"NULL\",\"x,y\",\"q\\\"t\",\"\"}"));
        assertEquals(List.of(), ArrayText.parse("{}"));
        assertEquals(List.of(), ArrayText.parse(""));
        assertEquals(List.of("{1,2}", "{3,4}"), ArrayText.parse("{{1,2},{3,4}}"));
        List<String> back = Arrays.asList("a b", null, "NULL", "x,y", "q\"t", "", "semplice");
        assertEquals(back, ArrayText.parse(ArrayText.format(back)));
        assertEquals("{1,2}", ArrayText.format(List.of("1", "2")));
        assertThrows(IllegalArgumentException.class, () -> ArrayText.parse("{\"aperto}"));
    }

    @Test
    void unArrayAPiuDimensioniOConILimitiTornaUgualeDallaLista() {
        for (String text : List.of("{{1,2},{3,4}}", "{{\"a,b\",\"null\"},{\"q\\\"t\",\"\\\\\"}}", "[0:1]={7,8}",
                "[0:1][1:1]={{\"x y\"},{NULL}}", "{\"{1,2}\",\"{\"}", "{\"a,b\",\"null\",NULL,\"\"}", "{}")) {
            assertEquals(text, ArrayText.format(ArrayText.parse(text), text));
            assertNull(ValueEditors.problem(ValueKind.ARRAY, List.of(), text), text);
        }
        assertEquals(List.of("7", "8"), ArrayText.parse("[0:1]={7,8}"));
        assertEquals("{7}", ArrayText.format(List.of("7"), "[0:1]={7,8}"), "i limiti valgono per due elementi");
        assertEquals("{a}", ArrayText.format(List.of("a"), ""));
    }

    @Test
    void gliIntervalliSiLeggonoEScrivonoNelloStessoStile() {
        IntervalText words = IntervalText.parse("1 year 2 mons 3 days 04:05:06");
        assertEquals(1, words.years());
        assertEquals(2, words.months());
        assertEquals(3, words.days());
        assertEquals(4, words.hours());
        assertEquals("1 year 2 mons 3 days 04:05:06", words.format());
        IntervalText iso = IntervalText.parse("P1Y2M10DT2H30M");
        assertTrue(iso.iso());
        assertEquals("P1Y2M10DT2H30M", iso.format());
        assertEquals("P3DT1.5S", IntervalText.parse("P3DT1.5S").format());
        assertEquals(14, IntervalText.parse("P2W").days());
        assertEquals("-1 days -02:00:00", IntervalText.parse("-1 days -02:00:00").format());
        assertEquals("02:00:00", IntervalText.parse("2 hours").format());
        assertEquals("1 day", IntervalText.parse("1 day").format());
        assertEquals(-3, IntervalText.parse("3 days ago").days());
        assertEquals("1 day 02:00:00", IntervalText.parse("1 day").with(0, 0, 1, 2, 0, BigDecimal.ZERO).format());
        assertEquals("PT0S", IntervalText.parse("").format());
        IntervalText hour = IntervalText.parse("01:00:00");
        assertEquals("01:45:00", hour.with(0, 0, 0, 2, -15, BigDecimal.ZERO).format(), "segni diversi si sommano");
        assertEquals("-01:45:00", hour.with(0, 0, 0, -2, 15, BigDecimal.ZERO).format());
        assertEquals("-02:15:00", hour.with(0, 0, 0, -2, -15, BigDecimal.ZERO).format());
        assertEquals("1 day 00:59:59.75", hour.with(0, 0, 1, 1, 0, new BigDecimal("-0.25")).format());
        assertEquals("-00:00:01.5", hour.with(0, 0, 0, 0, 1, new BigDecimal("-61.5")).format());
        assertEquals("100:00:00", hour.with(0, 0, 0, 100, 0, BigDecimal.ZERO).format());
        assertEquals("00:00:00", hour.with(0, 0, 0, 1, -60, BigDecimal.ZERO).format());
        assertEquals("PT2H-15M", IntervalText.ZERO.with(0, 0, 0, 2, -15, BigDecimal.ZERO).format());
        assertFalse(IntervalText.isValid("domani"));
        assertTrue(IntervalText.isValid("00:30:00"));
    }

    @Test
    void ilControlloDeiTipiSpecialiPrimaDiSalvare() {
        assertNull(ValueEditors.problem(ValueKind.JSON, List.of(), "{\"a\": [1, 2]}"));
        assertNotNull(ValueEditors.problem(ValueKind.JSON, List.of(), "{a: 1"));
        assertNull(ValueEditors.problem(ValueKind.JSON, List.of(), null), "NULL è sempre ammesso");
        assertNull(ValueEditors.problem(ValueKind.JSON, List.of(), DataEditor.DEFAULT_TEXT));
        assertNull(ValueEditors.problem(ValueKind.UUID, List.of(), ValueEditors.newUuid()));
        assertNotNull(ValueEditors.problem(ValueKind.UUID, List.of(), "123"));
        assertNotNull(ValueEditors.problem(ValueKind.INTERVAL, List.of(), "presto"));
        assertNull(ValueEditors.problem(ValueKind.PLAIN, List.of("a", "b"), "a"));
        assertNotNull(ValueEditors.problem(ValueKind.PLAIN, List.of("a", "b"), "c"));
        assertNotNull(ValueEditors.problem(ValueKind.PLAIN, List.of("a", "b"), DataEditor.DEFAULT_TEXT));
        assertNull(ValueEditors.problem(ValueKind.PLAIN, List.of("a", "[DEFAULT]"), DataEditor.DEFAULT_TEXT));
        assertNotNull(ValueEditors.problem(ValueKind.ARRAY, List.of(), "{\"x"));
        assertTrue(ValueEditors.isUuid("123e4567-e89b-12d3-a456-426614174000"));
    }

    @Test
    void ilGenerePredefinitoGuardaTipoJdbcENomeDelTipo() {
        assertEquals(ValueKind.ARRAY, ValueKind.standard(Types.ARRAY, "_int4"));
        assertEquals(ValueKind.UUID, ValueKind.standard(Types.OTHER, "UUID"));
        assertEquals(ValueKind.INTERVAL, ValueKind.standard(Types.OTHER, "interval day to second"));
        assertEquals(ValueKind.JSON, ValueKind.standard(Types.OTHER, "jsonb"));
        assertEquals(ValueKind.PLAIN, ValueKind.standard(Types.VARCHAR, "text"));
        assertEquals(ValueKind.PLAIN, ValueKind.standard(Types.VARCHAR, null));
    }
}
