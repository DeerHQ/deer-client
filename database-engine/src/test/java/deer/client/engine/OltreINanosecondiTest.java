package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.Explanation;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.drivers.DriverLibrary;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Date e ore con più di nove decimali, che il driver arrotonda e {@code java.time} non tiene. */
class OltreINanosecondiTest {
    private static final String LAST = "2000-02-29 23:59:59.999999999999";

    /** Un server con dodici decimali; il resto come il predefinito. */
    private static DatabasePlugin plugin(boolean fine, boolean text) {
        InvocationHandler h = (p, m, a) -> switch (m.getName()) {
            case "temporalsBeyondNanos" -> fine;
            case "storesTemporalAsText" -> text;
            default -> InvocationHandler.invokeDefault(p, m, a);
        };
        return (DatabasePlugin) Proxy.newProxyInstance(DatabasePlugin.class.getClassLoader(),
                new Class<?>[] {DatabasePlugin.class}, h);
    }

    /** Il testo del server è esatto; l'oggetto del driver è già arrotondato. */
    private static ResultSet row(String raw) {
        return (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(), new Class<?>[] {ResultSet.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getString" -> raw;
                    case "getObject" -> a.length == 1 ? Timestamp.valueOf("2000-03-01 00:00:00") : null;
                    case "wasNull" -> false;
                    default -> throw new UnsupportedOperationException(m.getName());
                });
    }

    private static Object read(String raw, int type) throws Exception {
        return ValueFormatter.read(row(raw), 1, type, false, null, plugin(true, false));
    }

    private static ColumnDef column(String typeName, int type) {
        return new ColumnDef("v", typeName, type, 0, 0, true, "", false, "", 1);
    }

    @Test
    void laGrigliaHaIlTestoDelServer() throws Exception {
        assertEquals(LAST, read(LAST, Types.TIMESTAMP));
        assertEquals("1970-01-01 00:00:00.000000000001", read("1970-01-01 00:00:00.000000000001", Types.TIMESTAMP));
        assertEquals("23:59:59.999999999999+00:00", read("23:59:59.999999999999+00:00", Types.TIME_WITH_TIMEZONE));
        // Il driver porta al millisecondo un'ora con lo scostamento, e lo scostamento lo toglie.
        assertEquals("10:00:00+01:30", read("10:00:00+01:30", Types.TIME_WITH_TIMEZONE));
        assertEquals("23:59:59.9999+01:00", read("23:59:59.9999+01:00", Types.TIME_WITH_TIMEZONE));
    }

    @Test
    void unIstanteConIlFusoStaNelFusoDelComputerConTuttiIDecimali() throws Exception {
        TimeZone before = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneId.of("Europe/Rome")));
        try {
            assertEquals("2000-01-01 00:59:59.999999999999+01:00",
                    read("1999-12-31 23:59:59.999999999999 UTC", Types.TIMESTAMP_WITH_TIMEZONE));
        } finally {
            TimeZone.setDefault(before);
        }
    }

    /** La copia legge il testo del server, anche con il fuso; gli altri istanti restano oggetti. */
    @Test
    void laCopiaLeggeTuttiIDecimali() throws Exception {
        assertEquals(LAST, copied(LAST, Types.TIMESTAMP));
        assertEquals(OffsetDateTime.parse("1999-12-31T23:59:59Z").toEpochSecond(), ServerTemporal.seconds(
                copied("1999-12-31 23:59:59.999999999999 UTC", Types.TIMESTAMP_WITH_TIMEZONE)).longValue());
        assertEquals(LocalDateTime.of(2000, 3, 1, 0, 0), copied("2000-03-01 00:00:00.000000000000", Types.TIMESTAMP));
    }

    /** Gli elementi di un array il driver li arrotonda come i valori: il testo del server no. */
    @Test
    void ancheGliArrayHannoTuttiIDecimali() throws Exception {
        String shown = "{\"" + LAST + "\",NULL,\"1970-01-01 00:00:00.000000000001\"}";
        String raw = "[" + LAST + ", null, 1970-01-01 00:00:00.000000000001]";
        assertEquals(shown, ValueFormatter.read(arrayRow(raw, Types.TIMESTAMP), 1, Types.ARRAY, false, null,
                plugin(true, false)));
        // Senza decimali oltre il nono, o con elementi di testo, si legge come ogni altro array.
        assertEquals("{x}", ValueFormatter.read(arrayRow("[2000-02-29 23:59:59.5]", Types.TIMESTAMP), 1, Types.ARRAY,
                false, null, plugin(true, false)));
        assertEquals("{x}", ValueFormatter.read(arrayRow(raw, Types.VARCHAR), 1, Types.ARRAY, false, null,
                plugin(true, false)));
    }

    private static ResultSet arrayRow(String raw, int elements) {
        var array = (java.sql.Array) Proxy.newProxyInstance(ResultSet.class.getClassLoader(),
                new Class<?>[] {java.sql.Array.class}, (p, m, a) -> switch (m.getName()) {
                    case "getBaseType" -> elements;
                    case "getArray" -> new Object[] {"x"};
                    case "toString" -> "array";
                    default -> throw new UnsupportedOperationException(m.getName());
                });
        return (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(), new Class<?>[] {ResultSet.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getString" -> raw;
                    case "getObject" -> array;
                    case "wasNull" -> false;
                    default -> throw new UnsupportedOperationException(m.getName());
                });
    }

    private static Object copied(String raw, int type) throws Exception {
        ResultSet row = row(raw);
        var md = (ResultSetMetaData) Proxy.newProxyInstance(ResultSet.class.getClassLoader(),
                new Class<?>[] {ResultSetMetaData.class}, (p, m, a) -> switch (m.getName()) {
                    case "getColumnCount" -> 1;
                    case "getColumnType" -> type;
                    case "getColumnTypeName" -> "timestamp(12)";
                    default -> throw new UnsupportedOperationException(m.getName());
                });
        ResultSet rs = (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(),
                new Class<?>[] {ResultSet.class}, (p, m, a) -> m.getName().equals("getMetaData") ? md
                        : m.invoke(row, a));
        return new CopyReader(rs, plugin(true, false)).row().getFirst();
    }

    /** Troncato, un istante con il fuso passa come quelli di ogni altra copia: anche in una colonna senza fuso. */
    @Test
    void ilValoreTroncatoHaLaFormaDellaColonna() {
        TimeZone before = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneId.of("Europe/Rome")));
        try {
            String zoned = "2000-01-01 00:59:59.999999999999+01:00";
            assertEquals(LocalDateTime.parse("2000-01-01T00:59:59.999999"),
                    ServerTemporal.fitted(zoned, column("DATETIME(6)", Types.TIMESTAMP), 6));
            // Un driver con un numero suo per il tipo con il fuso.
            assertEquals(OffsetDateTime.parse("2000-01-01T00:59:59.9999999+01:00"),
                    ServerTemporal.fitted(zoned, column("datetimeoffset", -155), 7));
            assertEquals("2000-01-01 00:59:59.999999999999",
                    ServerTemporal.fitted(zoned, column("timestamp(12)", Types.TIMESTAMP), 12));
            assertEquals(LocalTime.parse("23:59:59.999999"),
                    ServerTemporal.fitted("23:59:59.999999999999", column("TIME(6)", Types.TIME), 6));
        } finally {
            TimeZone.setDefault(before);
        }
    }

    @Test
    void ilConfrontoMetteInOrdineIstantiEScrittiInFormeDiverse() {
        OffsetDateTime ten = OffsetDateTime.parse("2026-01-01T10:00:00Z");
        String after = "2026-01-01 10:00:00.000000000001+00:00";
        assertTrue(DataCompare.compareValues(ten, after, true) < 0);
        assertTrue(DataCompare.compareValues(after, ten.plusNanos(1), true) < 0);
        assertTrue(DataCompare.sameValue("2026-01-01 10:00:00.12345678912+00:00",
                "2026-01-01 11:00:00.123456789120+01:00", true));
        assertFalse(DataCompare.sameValue(ten, after, true));
        // In una colonna di testo sono due testi diversi, e in ordine come li mette il database.
        String first = "2026-10-25 02:10:00.1234567891+01:00";
        String second = "2026-10-25 02:30:00.1234567891+02:00";
        assertTrue(DataCompare.compareValues(first, second, false) < 0);
        assertTrue(DataCompare.compareValues(first, second, true) > 0);
        assertFalse(DataCompare.sameValue("2026-01-01 10:00:00.1234567891+00:00",
                "2026-01-01 11:00:00.1234567891+01:00", false));
    }

    /** Il letterale intero in una colonna con meno decimali il server lo porterebbe al giorno dopo. */
    @Test
    void loScriptDelConfrontoTroncaELoDice() {
        DatabasePlugin h2 = PluginRegistry.load().byId("h2").orElseThrow();
        MetaNode table = new MetaNode(MetaKind.TABLE, "T", null, "PUBLIC", null, null, "", false);
        TableInfo info = new TableInfo(table, List.of(column("TIMESTAMP(6)", Types.TIMESTAMP)), List.of(), List.of(),
                List.of(), "");
        String script = script(h2, info);
        assertTrue(script.contains("'2000-02-29 23:59:59.999999'"), script);
        assertTrue(script.contains("senza arrotondare"), script);
        // Il catalogo dice zero decimali: con sei il server passerebbe al giorno dopo.
        script = script(h2, new TableInfo(table, List.of(column("TIMESTAMP", Types.TIMESTAMP)), List.of(), List.of(),
                List.of(), ""));
        assertTrue(script.contains("2000-02-29 23:59:59") && !script.contains("23:59:59.9"), script);
    }

    private static String script(DatabasePlugin target, TableInfo info) {
        List<Object> row = List.of(LAST);
        var result = new DataCompare.Result(List.of("v"), List.of("v"), List.of(Types.TIMESTAMP), List.of(0),
                List.of(), List.of(), 1, 0, 1, 0, 0, 0,
                List.of(new DataCompare.Difference(DataCompare.Kind.ONLY_LEFT, row, row, null, List.of())), false,
                List.of());
        return DataCompareScript.script(result, target, info);
    }

    /** In una tabella che c'era già valgono le regole del database, tranne che per questi decimali. */
    @Test
    void inUnaTabellaCheCEraSiChiedeSoloDeiDecimali() {
        var no = TableCopy.onlyDecimals(problem -> false);
        assertTrue(no.test(new ExplainedDatabaseException(Explanation.of(EngineProblem.VALUE_NOT_KEPT, "1", "v",
                "INT"))));
        assertFalse(no.test(new ExplainedDatabaseException(Explanation.of(EngineProblem.DECIMALS_NOT_KEPT, LAST, "v",
                "TIMESTAMP(6)"))));
    }

    @Test
    void siTroncaSenzaPassareAlGiornoDopo() {
        assertEquals("2000-02-29 23:59:59.999999", ServerTemporal.truncated(LAST, 6));
        assertEquals("2000-02-29 23:59:59", ServerTemporal.truncated(LAST, 0));
        assertEquals("2000-02-29 23:59:00", ServerTemporal.truncated(LAST, -1));
        assertEquals("2000-02-29 23:59:59.1234567890", ServerTemporal.truncated("2000-02-29 23:59:59.1234567890", 9));
        assertTrue(ServerTemporal.beyondNanos(LAST));
        assertTrue(!ServerTemporal.beyondNanos("05:06:07.1234567890"));
    }

    @Test
    void ilTestoRestaDoveLaColonnaLoTiene() throws Exception {
        ColumnDef v = column("timestamp(12)", Types.TIMESTAMP);
        assertEquals(new BoundStatement.Typed(LAST, Types.TIMESTAMP, "timestamp(12)"),
                DataEditor.bindable(LAST, v, plugin(true, false)));
        assertEquals(LAST, DataEditor.bindable(LAST, column("TEXT", Types.TIMESTAMP), plugin(false, true)));
    }

    /** Una copia chiede, poi tronca; un'importazione, che non ha a chi chiedere, si ferma. */
    @Test
    void conMenoDecimaliSiChiedeESiTronca(@TempDir Path dir) throws Exception {
        MetaNode table = new MetaNode(MetaKind.TABLE, "T", null, "PUBLIC", null, null, "", false);
        try (var s = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(TransazioniSmartTest.h2(dir, true, ConnectionOptions.DEFAULTS), null)) {
            s.execute("CREATE TABLE t (v TIMESTAMP(6))", ExecutionOptions.DEFAULT).join();
            List<List<Object>> rows = List.of(List.<Object>of(LAST), List.<Object>of(LAST));
            assertThrows(CompletionException.class, () -> s.insertBatch(table, List.of("V"), rows.iterator(), 10,
                    ExecutionOptions.DEFAULT).join());
            List<String> asked = new ArrayList<>();
            assertEquals(2, s.insertBatch(table, List.of("V"), rows.iterator(), 10, ExecutionOptions.DEFAULT, e -> {
                asked.add(e.getMessage());
                return true;
            }).join());
            assertEquals(1, asked.size());
            var result = (ExecutionResult.Rows) s.execute("SELECT CAST(v AS VARCHAR) FROM t",
                    ExecutionOptions.DEFAULT).join();
            assertEquals(List.of(List.of("2000-02-29 23:59:59.999999"), List.of("2000-02-29 23:59:59.999999")),
                    result.rows());

            // Senza decimali il catalogo dice scala zero: sei decimali il server li porterebbe al giorno dopo.
            s.execute("CREATE TABLE z (v TIMESTAMP(0))", ExecutionOptions.DEFAULT).join();
            s.insertBatch(new MetaNode(MetaKind.TABLE, "Z", null, "PUBLIC", null, null, "", false), List.of("V"),
                    rows.iterator(), 10, ExecutionOptions.DEFAULT, e -> true).join();
            assertEquals(List.of(List.of("2000-02-29 23:59:59"), List.of("2000-02-29 23:59:59")),
                    ((ExecutionResult.Rows) s.execute("SELECT CAST(v AS VARCHAR) FROM z", ExecutionOptions.DEFAULT)
                            .join()).rows());

            // Un istante con il fuso in una colonna che non lo tiene: l'ora del computer, come senza decimali.
            s.execute("DELETE FROM t", new ExecutionOptions(100, 1000, true)).join();
            List<List<Object>> zoned = List.of(List.<Object>of("2000-01-01 00:59:59.999999999999+01:00"));
            s.insertBatch(table, List.of("V"), zoned.iterator(), 10, ExecutionOptions.DEFAULT, e -> true).join();
            String local = OffsetDateTime.parse("2000-01-01T00:59:59.999999+01:00")
                    .atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime().toString().replace('T', ' ');
            assertEquals(List.of(List.of(local)), ((ExecutionResult.Rows) s.execute("SELECT CAST(v AS VARCHAR) FROM t",
                    ExecutionOptions.DEFAULT).join()).rows());
        }
    }
}
