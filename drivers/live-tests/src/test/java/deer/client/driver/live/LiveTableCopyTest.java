package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.analysis.anonymize.AnonymizedCopy;
import deer.client.analysis.anonymize.Anonymizer;
import deer.client.analysis.anonymize.KeySource;
import deer.client.analysis.anonymize.MaskPlan;
import deer.client.analysis.anonymize.SubsetExtractor;
import deer.client.analysis.anonymize.SubsetPlan;
import deer.client.analysis.anonymize.SubsetSpec;
import deer.client.analysis.anonymize.TableId;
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
import java.util.Map;
import java.util.TimeZone;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * «Copia tabella in…» e la copia anonimizzata da PostgreSQL: date e ore
 * arrivano come testo ISO in SQLite e uguali in PostgreSQL, il resto arriva
 * leggibile.
 */
@Tag(LiveEngine.TAG)
class LiveTableCopyTest {
    private static final String TABLE = "dc_esatta_origine";
    private static final String COPY = "dc_esatta_copia";
    private static final String SAME = "dc_esatta_uguale";
    private static final String TYPE = "dc_esatta_stato";
    private static final ExecutionOptions YES = ExecutionOptions.DEFAULT.confirm();
    private static final String COLUMNS = " (id int PRIMARY KEY, d date, t time, ts timestamp, tz timestamptz, "
            + "ttz timetz, tag text[], stato " + TYPE + ", u uuid, j jsonb, b bytea, x xml, i interval, ip inet)";

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, YES).join();
    }

    private static void drop(DatabaseSession s) {
        for (String t : List.of(TABLE, COPY, SAME)) {
            LiveEngine.attempt(s, "DROP TABLE " + t);
        }
        LiveEngine.attempt(s, "DROP TYPE " + TYPE);
    }

    private static void create(DatabaseSession s) {
        exec(s, "CREATE TYPE " + TYPE + " AS ENUM ('attivo', 'sospeso')");
        exec(s, "CREATE TABLE " + TABLE + COLUMNS);
        exec(s, "INSERT INTO " + TABLE + " VALUES (1, '2026-12-24', '10:00', '2026-12-24 10:00', "
                + "'2026-12-24 10:05:30.78+01', '10:00+01', ARRAY['a,b', NULL, 'c'], 'attivo', "
                + "'6f1c2a3e-0000-4000-8000-000000000001', '{\"a\": 1}', '\\x0102ff', '<a>1</a>', '1 day 2 hours', "
                + "'10.0.0.1'), "
                + "(2, '0044-03-15 BC', '10:11:12.345678', '0044-03-15 10:11:12.000001 BC', 'infinity', NULL, '{}', "
                + "'sospeso', NULL, 'null', repeat('ab', 100000)::bytea, NULL, NULL, NULL), "
                + "(3, 'infinity', '24:00:00', '-infinity', '12026-01-31 10:11:12+01', NULL, NULL, NULL, NULL, NULL, "
                + "NULL, NULL, NULL, NULL), "
                + "(4, NULL, NULL, '2026-03-29 02:30:00', NULL, '24:00:00+01', NULL, NULL, NULL, NULL, NULL, NULL, "
                + "NULL, NULL)");
    }

    private static List<String> names(TableInfo info) {
        return info.columns().stream().map(ColumnDef::name).toList();
    }

    private static MetaNode sqliteTable(String name) {
        return new MetaNode(MetaKind.TABLE, name, null, null, null, null, "", false);
    }

    private static List<Object> texts(Object... values) {
        return new ArrayList<>(java.util.Arrays.asList(values));
    }

    /** Il contenuto del file SQLite, com'è, senza passare dai tipi dichiarati. */
    private static void checkSqlite(DatabaseSession s, String table) {
        List<List<Object>> rows = LiveEngine.rows(s, "SELECT d || '', t || '', ts || '', tz || '', ttz || '', "
                + "tag || '', stato || '', u || '', j || '', hex(substr(b, 1, 3)), x || '', i || '', ip || '' FROM \""
                + table + "\" ORDER BY id");
        assertEquals(texts("2026-12-24", "10:00:00", "2026-12-24 10:00:00", "2026-12-24 10:05:30.78+01:00",
                "10:00:00+01:00", "{\"a,b\",NULL,c}", "attivo", "6f1c2a3e-0000-4000-8000-000000000001", "{\"a\": 1}",
                "0102FF", "<a>1</a>"), rows.get(0).subList(0, 11));
        assertTrue(String.valueOf(rows.get(0).get(11)).contains("1 day"), rows.get(0).toString());
        assertEquals("10.0.0.1", rows.get(0).get(12));
        assertEquals(texts("0044-03-15 BC", "10:11:12.345678", "0044-03-15 10:11:12.000001 BC", "infinity", null, "{}",
                "sospeso", null, "null", "616261"), rows.get(1).subList(0, 10));
        assertEquals(texts("infinity", "24:00:00", "-infinity", "12026-01-31 10:11:12+01"), rows.get(2).subList(0, 4));
        assertEquals("2026-03-29 02:30:00", rows.get(3).get(2));
        assertEquals("24:00:00+01", rows.get(3).get(4));
        assertEquals(List.of(List.of("text", "text", "text", "text", 200_000)), LiveEngine.rows(s, "SELECT typeof(d), "
                + "typeof(t), typeof(ts), typeof(tz), length(b) FROM \"" + table + "\" WHERE id = 2"));
    }

    private interface Body {
        void run(LiveEngine engine, DatabaseSession s) throws Exception;
    }

    private static void inRome(Body body) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("postgresql"), "i tipi sono di PostgreSQL");
        TimeZone before = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Rome"));
        try (DatabaseSession s = engine.open()) {
            drop(s);
            create(s);
            try {
                body.run(engine, s);
            } finally {
                drop(s);
            }
        } finally {
            TimeZone.setDefault(before);
        }
    }

    @Test
    void daPostgresqlASqliteDateEOreSonoTestoIso(@TempDir Path dir) throws Exception {
        inRome((engine, s) -> {
            try (DatabaseSession file = LiveEngine.sqlite(dir.resolve("copia.db")).open()) {
                TableInfo info = s.metadata().tableInfo(engine.node(MetaKind.TABLE, TABLE)).join();
                assertEquals(4, new TableCopy().run(s, file, new TableCopy.Mapping(info.table(), sqliteTable(COPY),
                        names(info), names(info)), info, 100, YES).join());
                checkSqlite(file, COPY);
            }
        });
    }

    /** Oracle dà a {@code TIMESTAMP} una classe sua: nel file deve restare testo ISO. */
    @Test
    void daOracleIlTimestampRestaTestoIso(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("oracle"), "il tipo è di Oracle");
        try (DatabaseSession s = engine.open();
                DatabaseSession file = LiveEngine.sqlite(dir.resolve("oracle.db")).open()) {
            LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
            exec(s, "CREATE TABLE \"" + TABLE + "\" (\"id\" NUMBER PRIMARY KEY, \"ts\" TIMESTAMP)");
            try {
                exec(s, "INSERT INTO \"" + TABLE + "\" VALUES (1, TIMESTAMP '2026-12-24 10:05:30.78')");
                TableInfo info = s.metadata().tableInfo(engine.node(MetaKind.TABLE, TABLE)).join();
                assertEquals(1, new TableCopy().run(s, file, new TableCopy.Mapping(info.table(), sqliteTable(COPY),
                        names(info), names(info)), info, 100, YES).join());
                assertEquals(texts("2026-12-24 10:05:30.78"),
                        LiveEngine.rows(file, "SELECT \"ts\" || '' FROM \"" + COPY + "\"").getFirst());
            } finally {
                exec(s, "DROP TABLE \"" + TABLE + "\"");
            }
        }
    }

    @Test
    void laCopiaAnonimizzataScriveGliStessiValori(@TempDir Path dir) throws Exception {
        inRome((engine, s) -> {
            try (DatabaseSession file = LiveEngine.sqlite(dir.resolve("anonima.db")).open()) {
                MetaNode node = engine.node(MetaKind.TABLE, TABLE);
                SubsetSpec spec = new SubsetSpec(TableId.of(node), "", 0, false, 0, 0, 100);
                var subset = new SubsetExtractor(s.plugin(), SubsetPlan.build(KeySource.of(s, List.of()), spec))
                        .extract(s).join();
                MaskPlan masks = MaskPlan.build(subset.plan(), (t, c) -> false, Map.of());
                AnonymizedCopy copy = new AnonymizedCopy(subset, masks);
                try (Anonymizer anonymizer = Anonymizer.withRandomSecret()) {
                    assertEquals(4, copy.write(file, copy.prepare(file, null, null), anonymizer, YES).total());
                }
                checkSqlite(file, TABLE);
            }
        });
    }

    @Test
    void daPostgresqlAPostgresqlNonSiPerdeNiente() throws Exception {
        inRome((engine, s) -> {
            TableInfo info = s.metadata().tableInfo(engine.node(MetaKind.TABLE, TABLE)).join();
            // Una tabella creata dalla copia: gli stessi istanti, con il fuso.
            MetaNode created = engine.node(MetaKind.TABLE, COPY);
            assertEquals(4, new TableCopy().run(s, s, new TableCopy.Mapping(info.table(), created, names(info),
                    names(info)), info, 2, YES).join());
            assertEquals(List.of(), LiveEngine.rows(s, "SELECT id, d, t, ts, tz, ttz, b FROM " + TABLE
                    + " EXCEPT SELECT id, d, t, ts, tz, ttz, b FROM " + COPY));
            assertEquals(List.of(), LiveEngine.rows(s, "SELECT id, tag::text, stato::text, u::text, j::text, x::text, "
                    + "i::interval, ip::text FROM " + TABLE + " EXCEPT SELECT id, tag, stato, u, j, x, i::interval, "
                    + "CASE WHEN ip IS NULL THEN NULL ELSE ip || '/32' END FROM " + COPY));
            // Una tabella che c'è già, con gli stessi tipi.
            exec(s, "CREATE TABLE " + SAME + COLUMNS);
            assertEquals(4, new TableCopy().run(s, s, new TableCopy.Mapping(info.table(),
                    engine.node(MetaKind.TABLE, SAME), names(info), names(info)), null, 2, YES).join());
            String all = "SELECT id, d, t, ts, tz, ttz, tag, stato, u, j, b, x::text, i, ip FROM ";
            assertEquals(List.of(), LiveEngine.rows(s, all + TABLE + " EXCEPT " + all + SAME));
        });
    }
}
