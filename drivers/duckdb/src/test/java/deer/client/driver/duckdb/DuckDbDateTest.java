package deer.client.driver.duckdb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DataEditor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import deer.client.engine.RowChange;
import deer.client.engine.TableCopy;
import java.nio.file.Path;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Le date che {@code java.sql} cambia, avanti Cristo e infinite, restano quelle di DuckDB. */
class DuckDbDateTest {
    private static final ExecutionOptions YES = ExecutionOptions.DEFAULT.confirm();
    private static final String CREATE = " (id INTEGER PRIMARY KEY, d DATE, ts TIMESTAMP, ms TIMESTAMP_MS,"
            + " ns TIMESTAMP_NS, tz TIMESTAMPTZ)";
    private static final String COLUMNS = "CAST(d AS VARCHAR), CAST(ts AS VARCHAR), epoch_us(tz)";

    @TempDir
    Path dir;

    private DatabaseSession open() throws Exception {
        assumeTrue(DuckDbConformanceTest.nativeHere(), "DuckDB non ha la libreria nativa per questa piattaforma");
        var profile = new ConnectionProfile("id-date", "prova", "duckdb", "", 0,
                dir.resolve("date.duckdb").toString(), "", "", Map.of(), Environment.DEV, "", false, true, false);
        return new ConnectionFactory(PluginRegistry.load(), DuckDbConformanceTest.library(dir)).open(profile, null);
    }

    private static DatabaseSession filled(DatabaseSession s) {
        run(s, "CREATE TABLE antica" + CREATE);
        run(s, "INSERT INTO antica VALUES"
                + "(1, DATE '0044-03-15 (BC)', TIMESTAMP '0044-03-15 (BC) 12:34:56.123456', '0044-03-15 (BC) 12:34:56',"
                + " '1700-01-01', '0044-03-15 (BC) 12:34:56+00'),"
                + "(2, 'infinity', 'infinity', 'infinity', 'infinity', 'infinity'),"
                + "(3, '-infinity', '-infinity', '-infinity', '-infinity', '-infinity'),"
                + "(4, '0044-03-15', '0044-03-15 12:34:56.123456', '2026-03-29 02:30:00',"
                + " '2026-01-01 01:02:03.123456789', '2026-03-01 10:11:12.5+00'),"
                + "(5, '12026-01-02', '12026-01-02 03:04:05', '12026-01-02 03:04:05', NULL, '12026-01-02 03:04:05+00'),"
                + "(6, '0001-01-01 (BC)', '0001-12-31 (BC) 23:59:59', NULL, NULL, '0001-12-31 (BC) 23:59:59+00')");
        return s;
    }

    private static List<List<Object>> run(DatabaseSession s, String sql) {
        return s.execute(sql, YES).join() instanceof ExecutionResult.Rows r ? r.rows() : List.of();
    }

    private static MetaNode table(String name) {
        return new MetaNode(MetaKind.TABLE, name, null, "main", null, null, "", false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"UTC", "Europe/Rome", "America/New_York"})
    void laGrigliaMostraIlTestoDiDuckDbEUnaRigaDuplicataEUguale(String zone) throws Exception {
        TimeZone before = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone(zone));
        try (DatabaseSession s = filled(open())) {
            List<List<Object>> rows = run(s, "SELECT * FROM antica ORDER BY id");
            assertEquals(List.of("0044-03-15 (BC)", "0044-03-15 (BC) 12:34:56.123456", "0044-03-15 (BC) 12:34:56",
                    "1700-01-01 00:00:00.0", "0044-03-15 (BC) 12:34:56+00"), rows.get(0).subList(1, 6));
            assertEquals(List.of("infinity", "infinity", "infinity", "infinity", "infinity"), rows.get(1).subList(1, 6));
            assertEquals(List.of("-infinity", "-infinity", "-infinity", "-infinity", "-infinity"),
                    rows.get(2).subList(1, 6));
            assertEquals(List.of("0044-03-15", "0044-03-15 12:34:56.123456", "2026-03-29 02:30:00.0"),
                    rows.get(3).subList(1, 4), "le date comuni hanno il testo di sempre");

            TableInfo info = s.metadata().tableInfo(table("antica")).join();
            var editor = new DataEditor(new DuckDbPlugin(), info);
            List<RowChange> copies = new ArrayList<>();
            for (List<Object> row : rows) {
                Map<String, Object> values = new LinkedHashMap<>();
                for (int c = 0; c < row.size(); c++) {
                    values.put(info.columns().get(c).name(), row.get(c));
                }
                values.put("id", 100 + (int) row.getFirst());
                copies.add(new RowChange.Insert(values));
            }
            s.apply(editor.statements(copies), YES).join();
            assertSame(s, "antica", "antica", 100);

            // Lo stesso con il testo di «Mostra SQL» e «Genera SQL».
            run(s, "DELETE FROM antica WHERE id > 100");
            for (String sql : DataEditor.preview(editor.statements(copies), new DuckDbPlugin()::valueLiteral)
                    .split(";\\s*")) {
                run(s, sql);
            }
            assertSame(s, "antica", "antica", 100);
        } finally {
            TimeZone.setDefault(before);
        }
    }

    private static void assertSame(DatabaseSession s, String from, String to, int shift) {
        String same = "SELECT " + COLUMNS + " FROM ";
        List<List<Object>> expected = run(s, same + from + " WHERE id < 100 ORDER BY id");
        assertEquals(6, expected.size());
        assertEquals(expected, run(s, same + to + " WHERE id > " + shift + " AND id < " + (shift + 100) + " ORDER BY id"));
    }

    @Test
    void unaDataAvantiCristoSiUsaComeChiave() throws Exception {
        try (DatabaseSession s = open()) {
            run(s, "CREATE TABLE eventi (d TIMESTAMP PRIMARY KEY, nota VARCHAR)");
            run(s, "INSERT INTO eventi VALUES ('0044-03-15 (BC) 12:00:00', 'a.C.'), ('0044-03-15 12:00:00', 'd.C.')");
            var editor = new DataEditor(new DuckDbPlugin(), s.metadata().tableInfo(table("eventi")).join());
            Object key = run(s, "SELECT d FROM eventi WHERE nota = 'a.C.'").getFirst().getFirst();
            s.apply(editor.statements(List.of(new RowChange.Delete(Map.of("d", key)))), YES).join();
            assertEquals(List.of(List.of("d.C.")), run(s, "SELECT nota FROM eventi"));
        }
    }

    @Test
    void laCopiaDiUnaTabellaTieneEraEInfiniti() throws Exception {
        try (DatabaseSession s = filled(open()); DatabaseSession to = open()) {
            TableInfo info = s.metadata().tableInfo(table("antica")).join();
            List<String> names = info.columns().stream().map(c -> c.name()).toList();
            assertEquals(6, new TableCopy().run(s, to, new TableCopy.Mapping(info.table(), table("copiata"), names,
                    names), info, 100, YES).join());
            assertSame(s, "antica", "copiata", 0);
        }
    }

    /** Vicino a un cambio d'ora il driver sbaglia lo scostamento, e nell'ora ripetuta dà lo stesso ai due istanti. */
    @ParameterizedTest
    @ValueSource(strings = {"Europe/Rome", "America/New_York", "Australia/Lord_Howe", "UTC"})
    void vicinoAlCambioDOraGliIstantiRestanoGiustiAncheCopiati(String zone) throws Exception {
        TimeZone before = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone(zone));
        try (DatabaseSession s = open(); DatabaseSession to = open()) {
            run(s, "CREATE TABLE ore (id INTEGER PRIMARY KEY, tz TIMESTAMPTZ)");
            // Un istante ogni quarto d'ora intorno ai cambi d'ora dei fusi provati.
            run(s, "INSERT INTO ore SELECT row_number() OVER (), t FROM (SELECT unnest(generate_series("
                    + "TIMESTAMPTZ '2024-10-26 22:00:00.123456+00', TIMESTAMPTZ '2024-10-27 04:00:00+00',"
                    + " INTERVAL 15 MINUTE)) t UNION ALL SELECT unnest(generate_series("
                    + "TIMESTAMPTZ '2024-11-03 04:00:00+00', TIMESTAMPTZ '2024-11-03 08:00:00+00',"
                    + " INTERVAL 15 MINUTE)) UNION ALL SELECT unnest(generate_series("
                    + "TIMESTAMPTZ '2024-04-06 02:00:00+00', TIMESTAMPTZ '2024-04-06 17:00:00+00',"
                    + " INTERVAL 15 MINUTE)) UNION ALL SELECT unnest(generate_series("
                    + "TIMESTAMPTZ '2024-03-10 01:00:00+00', TIMESTAMPTZ '2024-03-10 09:00:00+00',"
                    + " INTERVAL 15 MINUTE)) UNION ALL SELECT unnest(generate_series("
                    + "TIMESTAMPTZ '2024-03-30 22:00:00+00', TIMESTAMPTZ '2024-03-31 04:00:00+00',"
                    + " INTERVAL 15 MINUTE)))");
            for (List<Object> row : run(s, "SELECT tz, epoch_us(tz) FROM ore")) {
                var instant = OffsetDateTime.parse(row.get(0).toString()).toInstant();
                assertEquals(((Number) row.get(1)).longValue(), ChronoUnit.MICROS.between(Instant.EPOCH, instant),
                        row.toString());
            }
            TableInfo info = s.metadata().tableInfo(table("ore")).join();
            List<String> names = List.of("id", "tz");
            new TableCopy().run(s, to, new TableCopy.Mapping(info.table(), table("ore_copiate"), names, names), info,
                    100, YES).join();
            assertEquals(run(s, "SELECT id, epoch_us(tz) FROM ore ORDER BY id"),
                    run(s, "SELECT id, epoch_us(tz) FROM ore_copiate ORDER BY id"));
        } finally {
            TimeZone.setDefault(before);
        }
    }

    @Test
    void ilTestoScrittoSiAccettaSoloSeDuckDbLoRileggeUguale() {
        var plugin = new DuckDbPlugin();
        assertEquals("0044-03-15 (BC)", plugin.serverTemporal("0044-03-15 BC", Types.DATE));
        assertEquals("0044-03-15 (BC) 10:11:12.5", plugin.serverTemporal("0044-03-15 10:11:12.5 BC", Types.TIMESTAMP),
                "DuckDB ignorerebbe l'era scritta in fondo");
        assertEquals("0044-03-15 (BC) 10:11:12+01", plugin.serverTemporal("0044-03-15 (BC) 10:11:12+01",
                Types.TIMESTAMP_WITH_TIMEZONE));
        assertEquals("infinity", plugin.serverTemporal("+Infinity", Types.DATE));
        assertNull(plugin.serverTemporal("2026-01-01", Types.DATE));
        assertNull(plugin.serverTemporal("0044-03-15 (BC) 10:11:12", Types.TIMESTAMP_WITH_TIMEZONE), "manca il fuso");
        assertNull(plugin.serverTemporal("0044-03-15 (BC) 10:11:12", Types.DATE));
        assertNull(plugin.serverTemporal("infinity", Types.VARCHAR));
    }

    @Test
    void anchePerLAppenderEraEInfinitiRestano() {
        assertEquals(LocalDate.of(-43, 3, 15), DuckDbFileEngine.converter("DATE", 0).apply("0044-03-15 (BC)"));
        assertEquals(LocalDate.of(12026, 1, 2), DuckDbFileEngine.converter("DATE", 0).apply("12026-01-02"));
        assertEquals(LocalDate.parse("+5881580-07-11"), DuckDbFileEngine.converter("DATE", 0).apply("infinity"));
        assertEquals(LocalDateTime.of(-43, 3, 15, 9, 11, 12), DuckDbFileEngine.toTimestamp("0044-03-15 (BC) 10:11:12+01"));
        assertEquals(LocalDateTime.parse("-290308-12-21T19:59:05.224193"), DuckDbFileEngine.toTimestamp("-infinity"));
        assertThrows(RuntimeException.class, () -> DuckDbFileEngine.toTimestamp("0044-13-15 (BC)"));
    }
}
