package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.driver.postgresql.CopyText.Kind;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class CopyTextTest {

    private static String written(CopyText text) {
        return new String(text.bytes(), 0, text.length(), StandardCharsets.UTF_8);
    }

    private static String one(Kind kind, Object value) {
        CopyText text = new CopyText();
        assertTrue(text.row(new Kind[] {kind}, Arrays.asList(value)), kind + " " + value);
        return written(text);
    }

    private static void refused(Kind kind, Object value) {
        CopyText text = new CopyText();
        assertFalse(text.row(new Kind[] {kind}, List.of(value)), kind + " " + value);
        assertEquals(0, text.length());
    }

    @Test
    void ilTestoProteggeISeparatoriELaBarra() {
        assertEquals("a\\tb\\nc\\rd\\\\N\n", one(Kind.TEXT, "a\tb\nc\rd\\N"));
        assertEquals("\\\\.\n", one(Kind.TEXT, "\\."));
        assertEquals("città\\t😀\\\\\n", one(Kind.TEXT, "città\t😀\\"));
    }

    @Test
    void nullEVuotoSonoDiversi() {
        assertEquals("\\N\n", one(Kind.TEXT, null));
        assertEquals("\n", one(Kind.TEXT, ""));
    }

    @Test
    void ogniTipoHaIlSuoTesto() {
        CopyText text = new CopyText();
        assertTrue(text.row(new Kind[] {Kind.INTEGER, Kind.NUMERIC, Kind.BOOLEAN, Kind.DATE, Kind.TIMESTAMP,
                Kind.TIMESTAMPTZ}, List.of(7L, new BigDecimal("1.50"), true, LocalDate.of(2026, 1, 2),
                LocalDateTime.of(2026, 1, 2, 3, 4, 5), OffsetDateTime.of(2026, 1, 2, 3, 4, 5, 1000,
                        ZoneOffset.ofHours(2)))));
        assertEquals("7\t1.50\tt\t2026-01-02\t2026-01-02T03:04:05\t2026-01-02T03:04:05.000001+02:00\n",
                written(text));
    }

    @Test
    void cioCheNonDarebbeLoStessoValoreSiRifiuta() {
        refused(Kind.NUMERIC, 0.1);
        refused(Kind.INTEGER, new BigDecimal("1.5"));
        refused(Kind.TEXT, 1);
        refused(Kind.FLOAT4, 1e300);
        refused(Kind.FLOAT4, 1e-300);
        refused(Kind.DATE, LocalDate.of(0, 1, 1));
        refused(Kind.DATE, LocalDate.of(10_000, 1, 1));
        refused(Kind.TIMESTAMP, LocalDateTime.of(2026, 1, 1, 0, 0, 0, 1));
        refused(Kind.TIMESTAMP, OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC));
    }

    @Test
    void unaRigaRifiutataNonLasciaPezzi() {
        CopyText text = new CopyText();
        Kind[] kinds = {Kind.TEXT, Kind.NUMERIC};
        assertTrue(text.row(kinds, List.of("a", BigDecimal.ONE)));
        assertFalse(text.row(kinds, List.of("b", 0.5)));
        assertEquals("a\t1\n", written(text));
    }

    @Test
    void unTestoPiuGrandeDelBufferCiSta() {
        String big = "\\".repeat(100_000);
        assertEquals(200_001, one(Kind.TEXT, big).length());
    }

    @Test
    void iTipiSconosciutiNonSiScrivono() {
        assertNull(Kind.of("money"));
        assertNull(Kind.of("bytea"));
        assertNull(Kind.of("_int4"));
    }
}
