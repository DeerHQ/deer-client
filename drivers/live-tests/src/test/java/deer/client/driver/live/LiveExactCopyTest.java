package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ColumnDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.TableCopy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

/**
 * Una tabella copiata sullo stesso motore ha gli stessi valori: decimali con
 * tutte le cifre, interi piccoli, orari oltre le 24 ore e con tutti i
 * decimali, LOB vuoti distinti da NULL. Il confronto lo fa il server,
 * sul testo dei suoi valori.
 */
@Tag(LiveEngine.TAG)
class LiveExactCopyTest {
    private static final String TABLE = "dc_identica_origine";
    private static final String COPY = "dc_identica_copia";
    private static final ExecutionOptions YES = ExecutionOptions.DEFAULT.confirm();

    /**
     * Una colonna da copiare.
     *
     * @param type il tipo d'origine
     * @param text l'espressione che dà il testo della colonna {@code v} sul server
     * @param values i valori, come letterali del motore
     */
    private record Sample(String type, String text, List<String> values) {}

    private static Sample sample(String type, String text, String... values) {
        return new Sample(type, text, List.of(values));
    }

    private static final String[] AMOUNTS = {"0.12345678901234567890", "0.12345678901234567891",
        "1.99999999999999999999", "-35.000000000001", "NULL"};

    private static List<Sample> samples(String engine) {
        return switch (engine) {
            case "postgresql" -> List.of(
                    sample("numeric", "v::text", AMOUNTS),
                    sample("numeric", "v::text", "1e-40", "123456789012345678901234567890123456789012345.5", "'NaN'"),
                    sample("numeric(45,20)", "v::text", AMOUNTS),
                    sample("numeric(38,20)", "v::text", AMOUNTS),
                    sample("time", "v::text", "'11:22:33.123456'", "'24:00:00'", "NULL"),
                    sample("timestamp", "v::text", "'2026-03-29 02:30:00.123456'", "NULL"),
                    sample("boolean", "v::text", "true", "false", "NULL"),
                    sample("float8", "v::text", "0.1", "1.7976931348623157e308", "NULL"),
                    sample("bytea", "v::text", "''", "'\\x00ff'", "NULL"));
            case "mysql", "mariadb" -> List.of(
                    sample("DECIMAL(45,20)", "CAST(v AS CHAR)", AMOUNTS),
                    sample("DECIMAL(65,30)", "CAST(v AS CHAR)", AMOUNTS),
                    sample("TINYINT(1)", "CAST(v AS CHAR)", "0", "1", "2", "-1", "12", "NULL"),
                    sample("TINYINT", "CAST(v AS CHAR)", "0", "1", "2", "-1", "12", "NULL"),
                    sample("TINYINT UNSIGNED", "CAST(v AS CHAR)", "0", "255", "NULL"),
                    sample("BIGINT UNSIGNED", "CAST(v AS CHAR)", "18446744073709551615", "0", "NULL"),
                    sample("INT UNSIGNED", "CAST(v AS CHAR)", "4294967295", "NULL"),
                    sample("SMALLINT UNSIGNED", "CAST(v AS CHAR)", "65535", "NULL"),
                    sample("TIME(6)", "CAST(v AS CHAR)", "'11:22:33.123456'", "'25:30:45.123456'",
                            "'-11:11:44.654321'", "'120:05:25.008762'", "'838:59:59'", "'-00:00:00.5'", "NULL"),
                    sample("DATETIME(6)", "CAST(v AS CHAR)", "'2026-03-29 02:30:00.123456'", "NULL"),
                    sample("YEAR", "CAST(v + 0 AS CHAR)", "2024", "1901", "2155", "0", "NULL"),
                    sample("DOUBLE", "CAST(v AS CHAR)", "0.1", "1.7976931348623157e308", "NULL"),
                    sample("LONGBLOB", "HEX(v)", "''", "x'00ff'", "NULL"));
            case "sqlserver" -> List.of(
                    sample("DECIMAL(38,20)", "CONVERT(varchar(60), v)", AMOUNTS),
                    sample("TIME(7)", "CONVERT(varchar(40), v, 114)", "'11:22:33.1234567'", "'23:59:59.9999999'",
                            "'00:00:00.0000001'", "'00:00:00'", "'23:59:59.990'", "NULL"),
                    sample("DATETIME2(7)", "CONVERT(varchar(40), v, 121)", "'2026-03-29 02:30:00.1234567'", "NULL"),
                    sample("DATETIME", "CONVERT(varchar(23), v, 121)", "'2026-03-29 02:30:00.997'", "NULL"),
                    sample("TINYINT", "CONVERT(varchar(9), v)", "0", "255", "NULL"),
                    sample("FLOAT", "CONVERT(varchar(40), v, 3)", "0.1", "1.7976931348623157e308", "NULL"),
                    sample("VARBINARY(MAX)", "CONVERT(varchar(40), v, 1)", "0x", "0x00ff", "NULL"));
            case "oracle" -> List.of(
                    sample("NUMBER", "TO_CHAR(v, 'TM9')", "12.000000000001", "12.000000000002",
                            "0.0000000000000001234", "NULL"),
                    sample("NUMBER(38,20)", "TO_CHAR(v, 'TM9')", AMOUNTS),
                    sample("NUMBER(3,5)", "TO_CHAR(v, 'TM9')", "0.00044", "0.00045", "-0.00001", "NULL"),
                    sample("NUMBER(5,-2)", "TO_CHAR(v, 'TM9')", "1234500", "NULL"),
                    sample("FLOAT", "TO_CHAR(v, 'TM9')", "0.1", "0.12345678901234567890123", "NULL"),
                    sample("TIMESTAMP(9)", "TO_CHAR(v, 'YYYY-MM-DD HH24:MI:SS.FF9')",
                            "TIMESTAMP '2026-03-29 01:59:59.999999999'", "TIMESTAMP '2024-02-29 16:22:05.120000123'",
                            "NULL"),
                    sample("BLOB", "CASE WHEN v IS NOT NULL THEN 'L=' || DBMS_LOB.GETLENGTH(v) END",
                            "hextoraw('00AFFEDCFF')", "empty_blob()", "NULL"),
                    sample("CLOB", "CASE WHEN v IS NOT NULL THEN 'L=' || DBMS_LOB.GETLENGTH(v) END", "'abc'",
                            "empty_clob()", "NULL"));
            default -> List.of();
        };
    }

    private static void drop(DatabaseSession s) {
        LiveEngine.attempt(s, "DROP TABLE " + COPY);
        LiveEngine.attempt(s, "DROP TABLE " + TABLE);
    }

    private static MetaNode node(LiveEngine engine, String name) {
        return engine.node(MetaKind.TABLE, engine.id().equals("oracle") ? name.toUpperCase(Locale.ROOT) : name);
    }

    private static List<List<Object>> texts(DatabaseSession s, String table, Sample sample) {
        return LiveEngine.rows(s, "SELECT id, " + sample.text() + " FROM " + table + " ORDER BY id");
    }

    private static void check(LiveEngine engine, DatabaseSession s, Sample sample) throws Exception {
        drop(s);
        s.execute("CREATE TABLE " + TABLE + " (id INT NOT NULL PRIMARY KEY, v " + sample.type() + ")", YES).join();
        int id = 0;
        for (String value : sample.values()) {
            s.execute("INSERT INTO " + TABLE + " VALUES (" + ++id + ", " + value + ")", YES).join();
        }
        TableInfo info = s.metadata().tableInfo(node(engine, TABLE)).join();
        List<String> names = info.columns().stream().map(ColumnDef::name).toList();
        String created = TableCopy.createTableSql(info, node(engine, COPY), s.plugin());
        assertEquals(id, new TableCopy().run(s, s, new TableCopy.Mapping(info.table(), node(engine, COPY), names,
                names), info, 2, YES).join(), sample.type());
        assertEquals(texts(s, TABLE, sample), texts(s, COPY, sample), sample.type() + "\n" + created);
    }

    @Test
    void laCopiaHaGliStessiValori() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            List<Executable> checks = new ArrayList<>();
            for (Sample sample : samples(engine.id())) {
                checks.add(() -> check(engine, s, sample));
            }
            try {
                assertAll(checks);
            } finally {
                drop(s);
            }
        }
    }

    /** Il driver di Trino non dà {@code LocalTime}, e {@code java.sql.Time} non scrive i decimali. */
    @Test
    void unOraDiTrinoTieneIDecimaliNellaGrigliaENellaCopia(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("trino"), "le ore sono scritte per Trino");
        try (DatabaseSession s = engine.open(); DatabaseSession file = LiveEngine.sqlite(dir.resolve("c.db")).open()) {
            assertEquals(List.of(List.of("05:06:07.5", "05:06:07", "05:06:07.123456789012")), LiveEngine.rows(s,
                    "SELECT TIME '05:06:07.500', TIME '05:06:07', TIME '05:06:07.123456789012'"));
            // Con lo scostamento del server: senza, la stessa ora riscritta sarebbe un'altra.
            assertEquals(List.of(List.of("05:06:07.5+02:00", "23:59:59.999999999999+00:00")), LiveEngine.rows(s,
                    "SELECT TIME '05:06:07.5 +02:00', TIME '23:59:59.999999999999 +00:00'"));
            drop(s);
            try {
                s.execute("CREATE TABLE " + TABLE + " AS SELECT TIME '05:06:07.500' AS v", YES).join();
                TableInfo info = s.metadata().tableInfo(node(engine, TABLE)).join();
                MetaNode copy = new MetaNode(MetaKind.TABLE, "ore", null, null, null, null, "", false);
                new TableCopy().run(s, file, new TableCopy.Mapping(info.table(), copy, List.of("v"), List.of("v")), info, 1,
                        YES).join();
                assertEquals(List.of(List.of("05:06:07.5")), LiveEngine.rows(file, "SELECT CAST(v AS TEXT) FROM ore"));
                drop(s);
                s.execute("CREATE TABLE " + TABLE + " AS SELECT TIME '05:06:07.123456789012' AS v", YES).join();
                new TableCopy().run(s, file, new TableCopy.Mapping(info.table(), copy, List.of("v"), List.of("v")), null, 1,
                        YES).join();
                assertEquals(List.of(List.of("05:06:07.123456789012")), LiveEngine.rows(file,
                        "SELECT CAST(v AS TEXT) FROM ore WHERE v LIKE '%012'"));
            } finally {
                drop(s);
            }
        }
    }

    /**
     * Verso Trino, il cui driver non accetta {@code LocalTime} e {@code OffsetDateTime} e che nel catalogo
     * {@code memory} non scrive in una transazione. Non ha chiavi primarie: per questo non è tra i campioni.
     */
    @Test
    void laCopiaVersoTrinoHaGliStessiValori() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("trino"), "i valori sono scritti per Trino");
        try (DatabaseSession s = engine.open()) {
            List<Executable> checks = new ArrayList<>();
            for (String value : List.of("TIME '00:00:00'", "TIME '05:06:07'", "TIME '05:06:07.5'",
                    "TIME '23:59:59.123456'", "TIME '05:06:07.123456789'", "TIME '05:06:07.500000000000'",
                    "TIME '23:59:59.999999999999'", "TIME '23:59:59.999999999999 +02:00'",
                    "TIMESTAMP '2000-02-29 23:59:59.999999999999'",
                    "TIMESTAMP '2000-02-29 23:59:59.999999999999 +02:00'",
                    "TIME '05:06:07.5 +02:00'", "TIME '05:06:07.123456 -05:30'",
                    "TIMESTAMP '2026-03-29 02:30:00.123456789'", "TIMESTAMP '2026-03-04 05:06:07.123456 +02:00'",
                    "TIMESTAMP '1920-07-01 05:06:07 Europe/Rome'", "TIMESTAMP '2026-03-04 05:06:07 UTC'",
                    "DATE '2026-03-04'", "DECIMAL '1.99999999999999999999'", "BIGINT '9223372036854775807'", "true",
                    "DOUBLE '0.1'", "X'00ff'", "'città'")) {
                checks.add(() -> {
                    drop(s);
                    s.execute("CREATE TABLE " + TABLE + " AS SELECT * FROM (VALUES (1, " + value
                            + "), (2, NULL)) t(id, v)", YES).join();
                    TableInfo info = s.metadata().tableInfo(node(engine, TABLE)).join();
                    List<String> names = List.of("id", "v");
                    assertEquals(2, new TableCopy().run(s, s, new TableCopy.Mapping(info.table(), node(engine, COPY),
                            names, names), info, 1, YES).join(), value);
                    assertEquals("[[2]]", LiveEngine.rows(s, "SELECT count(*) FROM " + TABLE + " a JOIN " + COPY
                            + " b ON a.id = b.id AND a.v IS NOT DISTINCT FROM b.v").toString(), value);
                });
            }
            checks.add(() -> {
                drop(s);
                s.execute("CREATE TABLE " + TABLE + " (v varchar(1))", YES).join();
                CompletionException failed = assertThrows(CompletionException.class, s.insertBatch(node(engine, TABLE),
                        List.of("v"), List.of(List.<Object>of("a"), List.<Object>of("bb")).iterator(), 1, YES)::join);
                assertTrue(failed.getMessage().contains("restano"), failed.getMessage());
                assertEquals("[[a]]", LiveEngine.rows(s, "SELECT v FROM " + TABLE).toString());
            });
            try {
                assertAll(checks);
            } finally {
                drop(s);
            }
        }
    }

    /** I valori della griglia, dove il driver darebbe un booleano o un'ora del giorno arrotondata. */
    @Test
    void laGrigliaMostraIValoriDelServer() throws Exception {
        LiveEngine engine = LiveEngine.require();
        String sql = switch (engine.id()) {
            case "mysql", "mariadb" -> "SELECT b, t FROM " + TABLE;
            case "sqlserver" -> "SELECT 2, t FROM " + TABLE;
            default -> null;
        };
        assumeTrue(sql != null, "il motore non ha questi tipi");
        boolean duration = !engine.id().equals("sqlserver");
        try (DatabaseSession s = engine.open()) {
            drop(s);
            s.execute("CREATE TABLE " + TABLE + (duration ? " (b TINYINT(1), t TIME(6))" : " (b INT, t TIME(7))"), YES)
                    .join();
            try {
                String time = duration ? "-25:30:45.123456" : "23:59:59.9999999";
                s.execute("INSERT INTO " + TABLE + " VALUES (2, '" + time + "')", YES).join();
                assertEquals(List.of(List.of(2, time)), LiveEngine.rows(s, sql));
            } finally {
                drop(s);
            }
        }
    }

    /**
     * SQLite tiene un decimale come un numero a 64 bit: la copia lo dice prima di scriverlo. Con un no non resta
     * nessuna riga, con un sì la domanda non si ripete.
     */
    @Test
    void unValoreCheCambierebbeSiChiedePrimaDiScriverlo(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(!samples(engine.id()).isEmpty(), "il motore non è tra quelli della prova");
        try (DatabaseSession s = engine.open(); DatabaseSession file = LiveEngine.sqlite(dir.resolve("c.db")).open()) {
            drop(s);
            s.execute("CREATE TABLE " + TABLE + " (id INT NOT NULL PRIMARY KEY, v DECIMAL(38,20))", YES).join();
            try {
                for (String row : List.of("1, 12.5", "2, 0.12345678901234567891", "3, 0.12345678901234567892")) {
                    s.execute("INSERT INTO " + TABLE + " VALUES (" + row + ")", YES).join();
                }
                TableInfo info = s.metadata().tableInfo(node(engine, TABLE)).join();
                List<String> names = info.columns().stream().map(ColumnDef::name).toList();
                MetaNode refused = new MetaNode(MetaKind.TABLE, "rifiutata", null, null, null, null, "", false);
                TableCopy copy = new TableCopy();
                var e = assertThrows(CompletionException.class, () -> copy.run(s, file, new TableCopy.Mapping(
                        info.table(), refused, names, names), info, 1, YES).join());
                assertTrue(e.getMessage().contains("0.12345678901234567891"), e.getMessage());
                assertEquals(List.of(List.of(0)), LiveEngine.rows(file, "SELECT count(*) FROM rifiutata"));
                MetaNode accepted = new MetaNode(MetaKind.TABLE, "accettata", null, null, null, null, "", false);
                AtomicInteger asked = new AtomicInteger();
                assertEquals(3, new TableCopy(problem -> asked.incrementAndGet() > 0).run(s, file,
                        new TableCopy.Mapping(info.table(), accepted, names, names), info, 1, YES).join());
                assertEquals(1, asked.get());
            } finally {
                drop(s);
            }
        }
    }

    /** Oracle scrive {@code NULL} per un testo vuoto fuori da un LOB: la copia lo chiede, in un CLOB resta vuoto. */
    @Test
    void unTestoVuotoSiChiedeDoveDiventerebbeNull(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("oracle"), "gli altri motori tengono un testo vuoto");
        try (DatabaseSession s = engine.open(); DatabaseSession file = LiveEngine.sqlite(dir.resolve("c.db")).open()) {
            drop(s);
            try {
                file.execute("CREATE TABLE vuoti (id INT NOT NULL PRIMARY KEY, v VARCHAR(50), c CLOB)", YES).join();
                file.execute("INSERT INTO vuoti VALUES (1, 'a', ''), (2, '', 'b')", YES).join();
                TableInfo info = file.metadata().tableInfo(new MetaNode(MetaKind.TABLE, "vuoti", null, null, null,
                        null, "", false)).join();
                List<String> names = info.columns().stream().map(ColumnDef::name).toList();
                var mapping = new TableCopy.Mapping(info.table(), node(engine, COPY), names, names);
                var e = assertThrows(CompletionException.class, () -> new TableCopy().run(file, s, mapping, info, 1,
                        YES).join());
                assertTrue(e.getMessage().contains("VARCHAR2"), e.getMessage());
                drop(s);
                AtomicInteger asked = new AtomicInteger();
                assertEquals(2, new TableCopy(problem -> asked.incrementAndGet() > 0).run(file, s, mapping, info, 1,
                        YES).join());
                assertEquals(1, asked.get());
                assertEquals(1, LiveEngine.rows(s, "SELECT 1 FROM " + COPY + " WHERE DBMS_LOB.GETLENGTH(\"c\") = 0")
                        .size());
            } finally {
                drop(s);
            }
        }
    }
}
