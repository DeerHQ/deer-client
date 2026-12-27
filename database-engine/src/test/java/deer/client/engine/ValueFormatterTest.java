package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Time;
import java.sql.Types;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.TimeZone;
import org.junit.jupiter.api.Test;

/**
 * Che cosa diventa un valore di ogni tipo quando una pagina lo legge
 * ({@link ValueFormatter#read}): la classe e il valore, così come li vedono
 * la griglia, l'export e l'editing. Fissati qui perché chi rende più veloce
 * la conversione non li cambi. Su H2 in memoria; gli stessi
 * tipi su PostgreSQL vero, e il JSON (che il driver di H2 dà in byte), sono
 * in {@code LiveResultMetadataTest}.
 */
class ValueFormatterTest {

    /** Legge la prima riga di {@code SELECT <espressioni>} con il tipo JDBC che dà il driver. */
    private static List<Object> read(String expressions) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:h2:mem:", "sa", "");
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT " + expressions)) {
            ResultSetMetaData md = rs.getMetaData();
            rs.next();
            List<Object> out = new ArrayList<>();
            for (int i = 1; i <= md.getColumnCount(); i++) {
                out.add(ValueFormatter.read(rs, i, md.getColumnType(i)));
            }
            return out;
        }
    }

    private static Object one(String expression) throws Exception {
        return read(expression).getFirst();
    }

    @Test
    void gliInteriRestanoNumeriDellaLoroGrandezza() throws Exception {
        assertEquals(List.of(7, 42, 9_000_000_000L),
                read("CAST(7 AS SMALLINT), CAST(42 AS INTEGER), CAST(9000000000 AS BIGINT)"));
    }

    @Test
    void iDecimaliTengonoLaScala() throws Exception {
        Object v = one("CAST(1234.5 AS NUMERIC(12,2))");
        assertEquals(new BigDecimal("1234.50"), v);
        assertEquals("1234.50", v.toString());
        // Venti cifre: nessun passaggio da double.
        assertEquals(new BigDecimal("12345678901234567890.123456789"),
                one("CAST('12345678901234567890.123456789' AS NUMERIC(40,9))"));
    }

    @Test
    void iNumeriInVirgolaMobileRestanoFloatEDouble() throws Exception {
        assertEquals(List.of(1.5f, 0.1d), read("CAST(1.5 AS REAL), CAST(0.1 AS DOUBLE PRECISION)"));
    }

    /** Un hstore: il driver dà una mappa Java, e nel suo testo il server non si riconoscerebbe. */
    @Test
    void unaMappaDelDriverSiLeggeDalTestoDelServer() throws Exception {
        String text = "\"a\"=>\"uno\", \"b\"=>NULL";
        ResultSet rs = (ResultSet) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {ResultSet.class}, (p, m, a) -> switch (m.getName()) {
                    case "getObject" -> java.util.Map.of("a", "uno");
                    case "getString" -> text;
                    case "wasNull" -> false;
                    default -> throw new UnsupportedOperationException(m.getName());
                });
        assertEquals(text, ValueFormatter.read(rs, 1, java.sql.Types.OTHER));
    }

    @Test
    void iBooleaniRestanoBooleani() throws Exception {
        assertEquals(List.of(true, false), read("TRUE, FALSE"));
    }

    @Test
    void ilTestoRestaTestoEIlCharHaIlSuoRiempimento() throws Exception {
        assertEquals(List.of("città", "ab ", ""), read("CAST('città' AS VARCHAR(80)), CAST('ab' AS CHAR(3)), ''"));
    }

    @Test
    void dateEOreSenzaFusoDiventanoTestoSenzaCambiareOra() throws Exception {
        assertEquals(List.of("2026-01-31", "08:30:15", "2026-01-31 08:30:15.123456"),
                read("DATE '2026-01-31', TIME '08:30:15', TIMESTAMP '2026-01-31 08:30:15.123456'"));
        // Un'ora che il passaggio all'ora legale salterebbe in molti fusi resta com'è scritta.
        assertEquals("2026-03-29 02:30:00.0", one("TIMESTAMP '2026-03-29 02:30:00'"));
    }

    @Test
    void lOraSaltataDallOraLegaleNelFusoDelComputerRestaComEScritta() throws Exception {
        // Il fuso di chi usa l'app, non quello UTC della CI: le 02:30 del 29 marzo 2026 a Roma non esistono.
        TimeZone before = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Rome"));
        try {
            assertEquals(List.of("2026-03-29 02:30:00.0", "2026-03-29 02:30:15.12"),
                    read("TIMESTAMP '2026-03-29 02:30:00', TIMESTAMP '2026-03-29 02:30:15.12'"));
        } finally {
            TimeZone.setDefault(before);
        }
    }

    @Test
    void ilTestoDiUnTimestampEQuelloDiTimestamp() {
        // Le cifre si scrivono a mano per l'export: il testo deve restare quello di Timestamp.
        Random random = new Random(420);
        int[] nanos = {0, 1, 10, 120_000_000, 123_456_000, 999_999_999, 5_000, 100_000_000};
        for (int i = 0; i < 20_000; i++) {
            LocalDateTime t = LocalDateTime.of(1 + random.nextInt(9999), 1 + random.nextInt(12),
                    1 + random.nextInt(28), random.nextInt(24), random.nextInt(60), random.nextInt(60),
                    i % 2 == 0 ? nanos[random.nextInt(nanos.length)] : random.nextInt(1_000_000_000));
            String fraction = String.format(Locale.ROOT, "%09d", t.getNano()).replaceFirst("0+$", "");
            assertEquals(String.format(Locale.ROOT, "%04d-%02d-%02d %02d:%02d:%02d.%s", t.getYear(),
                    t.getMonthValue(), t.getDayOfMonth(), t.getHour(), t.getMinute(), t.getSecond(),
                    fraction.isEmpty() ? "0" : fraction), ValueFormatter.text(t));
        }
    }

    @Test
    void dateEOreConFusoTengonoIlLoroFuso() throws Exception {
        assertEquals(List.of("2026-01-31T08:30:15.123456+01:00", "08:30:15+01:00"),
                read("TIMESTAMP WITH TIME ZONE '2026-01-31 08:30:15.123456+01:00', "
                        + "TIME WITH TIME ZONE '08:30:15+01:00'"));
        assertEquals("2026-07-01T23:59:59-08:00", one("TIMESTAMP WITH TIME ZONE '2026-07-01 23:59:59-08:00'"));
    }

    @Test
    void unUuidDiventaIlSuoTesto() throws Exception {
        assertEquals("c4ca4238-a0b9-2382-0dcc-509a6f75849b",
                one("CAST('c4ca4238-a0b9-2382-0dcc-509a6f75849b' AS UUID)"));
    }

    @Test
    void ilBinarioDiventaUnBinaryConLaLunghezzaVera() throws Exception {
        for (String expression : List.of("CAST(X'00ff10' AS VARBINARY(16))", "CAST(X'00ff10' AS BLOB)")) {
            ValueFormatter.Binary b = assertInstanceOf(ValueFormatter.Binary.class, one(expression), expression);
            assertEquals(3, b.length(), expression);
            assertEquals("0x00ff10", b.toString(), expression);
        }
        // Oltre l'anteprima si tiene solo la testa, ma la lunghezza è quella vera.
        ValueFormatter.Binary big = assertInstanceOf(ValueFormatter.Binary.class,
                one("CAST(STRINGTOUTF8(REPEAT('b', 100000)) AS BLOB)"));
        assertEquals(100_000, big.length());
        assertEquals(ValueFormatter.LOB_PREVIEW, big.head().length);
    }

    @Test
    void unTestoLungoSiFermaAllAnteprima() throws Exception {
        for (String expression : List.of("REPEAT('a', 100000)", "CAST(REPEAT('a', 100000) AS CLOB)")) {
            String s = assertInstanceOf(String.class, one(expression), expression);
            assertEquals(ValueFormatter.LOB_PREVIEW + 1, s.length(), expression);
            assertEquals('…', s.charAt(s.length() - 1), expression);
        }
        assertEquals("breve", one("CAST('breve' AS CLOB)"));
    }

    @Test
    void unArrayDiventaTestoTraGraffe() throws Exception {
        assertEquals(List.of("{1,2,3}", "{a,b}", "{}"), read("ARRAY[1, 2, 3], ARRAY['a', 'b'], ARRAY[]"));
    }

    @Test
    void gliElementiDiUnArraySiDistinguonoSempre() throws Exception {
        assertEquals("{\"a,b\",\"null\",NULL,\"\",\"a b\",\"a\\\\b\",\"q\\\"t\",\"{x}\",sì}",
                one("ARRAY['a,b', 'null', NULL, '', 'a b', 'a\\b', 'q\"t', '{x}', 'sì']"));
        assertEquals("{{1,2},{3}}", one("ARRAY[ARRAY[1, 2], ARRAY[3]]"));
        assertEquals("{{\"a,b\"},{NULL}}", one("ARRAY[ARRAY['a,b'], ARRAY[CAST(NULL AS VARCHAR)]]"));
        assertEquals(List.of("{0xdead}", "{2024-01-02}", "{1.50}", "{true,false}"),
                read("ARRAY[X'dead'], ARRAY[DATE '2024-01-02'], ARRAY[1.50], ARRAY[TRUE, FALSE]"));
    }

    @Test
    void unNullRestaNullPerOgniTipo() throws Exception {
        List<Object> row = read("CAST(NULL AS INTEGER), CAST(NULL AS NUMERIC(12,2)), CAST(NULL AS DOUBLE PRECISION), "
                + "CAST(NULL AS BOOLEAN), CAST(NULL AS VARCHAR(10)), CAST(NULL AS DATE), CAST(NULL AS TIME), "
                + "CAST(NULL AS TIMESTAMP), CAST(NULL AS TIMESTAMP WITH TIME ZONE), CAST(NULL AS UUID), "
                + "CAST(NULL AS JSON), CAST(NULL AS VARBINARY(8)), CAST(NULL AS BLOB), CAST(NULL AS CLOB), "
                + "CAST(NULL AS INTEGER ARRAY)");
        assertEquals(15, row.size());
        for (int i = 0; i < row.size(); i++) {
            assertNull(row.get(i), "colonna " + (i + 1));
        }
    }

    /** Un driver che, come quello di Trino, non dà {@code LocalTime} e in {@code java.sql.Time} perde i decimali. */
    private static ResultSet onlyTime(String server, String shown) {
        return (ResultSet) Proxy.newProxyInstance(ValueFormatterTest.class.getClassLoader(),
                new Class<?>[] {ResultSet.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getObject" -> {
                        if (args.length > 1) {
                            throw new SQLException("Cannot convert");
                        }
                        yield Time.valueOf(shown);
                    }
                    case "getString" -> server;
                    case "wasNull" -> false;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test
    void unOraSenzaLocalTimePrendeIDecimaliDalTestoDelServer() throws Exception {
        assertEquals("05:06:07.5", ValueFormatter.read(onlyTime("05:06:07.500", "05:06:07"), 1, Types.TIME));
        assertEquals("05:06:07.123456789012",
                ValueFormatter.read(onlyTime("05:06:07.123456789012", "05:06:07"), 1, Types.TIME));
        assertEquals("05:06:07", ValueFormatter.read(onlyTime("05:06:07.000", "05:06:07"), 1, Types.TIME));
        // Con il fuso resta l'ora del computer, come per PostgreSQL, con i decimali del server.
        assertEquals("03:06:07.5",
                ValueFormatter.read(onlyTime("05:06:07.5+02:00", "03:06:07"), 1, Types.TIME_WITH_TIMEZONE));
        assertEquals("05:06:07", ValueFormatter.read(onlyTime(null, "05:06:07"), 1, Types.TIME));
        assertEquals("05:06:07", ValueFormatter.read(onlyTime("alle 5", "05:06:07"), 1, Types.TIME));
    }

    @Test
    void laCopiaDiUnOraTieneDecimaliEScostamento() {
        Time time = Time.valueOf("05:06:07");
        assertEquals(LocalTime.parse("05:06:07.5"), ServerTemporal.copied(onlyTime("05:06:07.500", "05:06:07"), 1, time,
                false));
        assertEquals(OffsetTime.parse("05:06:07.5+02:00"),
                ServerTemporal.copied(onlyTime("05:06:07.5+02:00", "03:06:07"), 1, time, true));
        assertEquals(LocalTime.parse("05:06:07"), ServerTemporal.copied(onlyTime(null, "05:06:07"), 1, time, false));
    }
}
