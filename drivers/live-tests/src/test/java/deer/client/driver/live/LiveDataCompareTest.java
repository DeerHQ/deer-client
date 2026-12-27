package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DataCompare;
import deer.client.engine.DataCompareScript;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Il confronto dei dati vede le differenze che vede il server, e il suo script le toglie davvero: il server, con la
 * sua uguaglianza, non deve trovare più righe diverse.
 */
@Tag(LiveEngine.TAG)
class LiveDataCompareTest {
    private static final ExecutionOptions YES = ExecutionOptions.DEFAULT.confirm();
    private static final String LEFT = "dc_cmp_a";
    private static final String RIGHT = "dc_cmp_b";

    /**
     * Una colonna con i valori delle due parti, riga per riga.
     *
     * @param text l'espressione che scrive il valore {@code v} con tutto ciò che tiene
     * @param right i valori di destra; {@code null} dove la riga manca
     */
    private record Sample(String type, String text, List<String> left, List<String> right, int different) {}

    private static Sample sample(String type, String text, List<String> left, List<String> right, int different) {
        return new Sample(type, text, left, right, different);
    }

    private static List<Sample> samples(LiveEngine engine) {
        return switch (engine.id()) {
            case "mysql", "mariadb" -> List.of(sample("TIME(6)", "CAST(v AS CHAR)",
                    List.of("'123:00:00.123456'", "'01:00:00.000123'", "'-01:30:25.123456'", "'123:15:00.0012'",
                            "'-15:12:34.120023'", "'02:03:04.3'"),
                    java.util.Arrays.asList("'03:00:00.123456'", "'01:00:00.000987'", "'02:00:00'", "'02:00:00'", null,
                            "'02:03:04.3'"), 4),
                    sample("DATETIME(6)", "CAST(v AS CHAR)", List.of("'2026-03-29 02:30:00.123456'", "'1000-01-01'"),
                            List.of("'2026-03-29 03:30:00.123456'", "'1000-01-01'"), 1));
            case "postgresql", "cockroachdb" -> List.of(sample("TIMESTAMPTZ(6)", "CAST(v AS TEXT)",
                    List.of("'2024-10-27 00:30:00.123456+00'", "'2024-10-27 01:30:00.123456+00'", last(engine)),
                    List.of("'2024-10-27 01:30:00.123456+00'", "'2024-10-27 01:30:00.123456+00'", last(engine)), 1),
                    sample("TIMETZ(6)", "CAST(v AS TEXT)", List.of("'12:34:56.123456+03:30'", "'01:02:03.987654-04'"),
                            List.of("'12:34:56.123456+01'", "'01:02:03.987654-04'"), 1),
                    sample("TIME(6)", "CAST(v AS TEXT)", List.of("'01:00:00.000123'", "'24:00:00'"),
                            List.of("'01:00:00.000987'", "'24:00:00'"), 1));
            case "sqlserver" -> List.of(sample("DATETIMEOFFSET(7)", "CONVERT(varchar(40), v, 127)",
                    List.of("'2024-10-27 02:30:00.1234567 +02:00'", "'2024-10-27 10:00:00 -05:00'"),
                    List.of("'2024-10-27 02:30:00.1234567 +01:00'", "'2024-10-27 10:00:00 -05:00'"), 1),
                    sample("TIME(7)", "CONVERT(varchar(40), v)", List.of("'01:00:00.0000001'", "'23:59:59.9999999'"),
                            List.of("'01:00:00.0000009'", "'23:59:59.9999999'"), 1));
            case "oracle" -> List.of(sample("TIMESTAMP(9) WITH TIME ZONE",
                    "TO_CHAR(v, 'YYYY-MM-DD HH24:MI:SS.FF9 TZH:TZM')",
                    List.of("TIMESTAMP '2024-10-27 02:30:00.000000001 +02:00'", "TIMESTAMP '2024-10-27 10:00:00 -05:00'"),
                    List.of("TIMESTAMP '2024-10-27 02:30:00.000000001 +01:00'", "TIMESTAMP '2024-10-27 10:00:00 -05:00'"),
                    1), sample("TIMESTAMP(9)", "TO_CHAR(v, 'YYYY-MM-DD HH24:MI:SS.FF9')",
                    List.of("TIMESTAMP '2026-03-29 02:30:00.000000001'"),
                    List.of("TIMESTAMP '2026-03-29 03:30:00.000000001'"), 1));
            default -> List.of();
        };
    }

    /** CockroachDB non rimanda {@code infinity}: al suo posto dà l'ultimo istante che conosce. */
    private static String last(LiveEngine engine) {
        return engine.id().equals("postgresql") ? "'infinity'" : "'9999-12-31 00:00:00+00'";
    }

    private static void fill(DatabaseSession s, String table, Sample sample, List<String> values) {
        LiveEngine.attempt(s, "DROP TABLE " + table);
        s.execute("CREATE TABLE " + table + " (id INT NOT NULL PRIMARY KEY, v " + sample.type() + ")", YES).join();
        for (int i = 0; i < values.size(); i++) {
            if (values.get(i) != null) {
                s.execute("INSERT INTO " + table + " VALUES (" + (i + 1) + ", " + values.get(i) + ")", YES).join();
            }
        }
    }

    private static List<List<Object>> texts(DatabaseSession s, String table, Sample sample) {
        return LiveEngine.rows(s, "SELECT id, " + sample.text() + " FROM " + table + " ORDER BY id");
    }

    @Test
    void loScriptPortaADestraIValoriDiSinistra() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(!samples(engine).isEmpty(), "nessun tipo di data o ora da provare per " + engine.id());
        try (DatabaseSession s = engine.open()) {
            String id = engine.id().equals("oracle") ? "ID" : "id";
            MetaNode node = engine.node(MetaKind.TABLE, engine.id().equals("oracle") ? RIGHT.toUpperCase(Locale.ROOT)
                    : RIGHT);
            var left = new DataCompare.Source(s, "SELECT * FROM " + LEFT + " ORDER BY id");
            var right = new DataCompare.Source(s, "SELECT * FROM " + RIGHT + " ORDER BY id");
            for (Sample sample : samples(engine)) {
                try {
                    fill(s, LEFT, sample, sample.left());
                    fill(s, RIGHT, sample, sample.right());
                    var r = new DataCompare().run(left, right, List.of(id)).join();
                    assertEquals(sample.different(), r.different(), sample.type() + " " + r.differences());
                    assertEquals(sample.right().stream().filter(v -> v == null).count(), r.onlyLeft(), sample.type());
                    TableInfo info = s.metadata().tableInfo(node).join();
                    List<String> script = DataCompareScript.statements(r, s.plugin(), info);
                    for (String statement : script) {
                        s.execute(statement, YES).join();
                    }
                    assertEquals(texts(s, LEFT, sample), texts(s, RIGHT, sample), sample.type() + "\n" + script);
                    assertTrue(new DataCompare().run(left, right, List.of(id)).join().same(), script.toString());
                } finally {
                    LiveEngine.attempt(s, "DROP TABLE " + LEFT);
                    LiveEngine.attempt(s, "DROP TABLE " + RIGHT);
                }
            }
        }
    }

    /** Le chiavi con un {@code NULL}, con lo stesso motore e con SQLite, che lo mette per primo. */
    @Test
    void leChiaviConUnNullSiConfrontano(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        LiveEngine file = LiveEngine.sqlite(dir.resolve("altra.db"));
        String from = engine.id().equals("oracle") ? " FROM DUAL" : "";
        String query = "SELECT 2 AS k, 'lab' AS r, 1 AS v" + from + " UNION ALL SELECT 2, 'direzione', 2" + from
                + " UNION ALL SELECT NULL, 'magazzino', 3" + from + " UNION ALL SELECT 1, 'lab', 4" + from;
        // Oracle e H2 scrivono in maiuscolo i nomi senza virgolette.
        boolean upper = engine.id().equals("oracle") || engine.id().equals("h2");
        List<String> keys = upper ? List.of("K", "R") : List.of("k", "r");
        try (DatabaseSession s = engine.open(); DatabaseSession other = file.open()) {
            var twice = new DataCompare.Source(s, DataCompare.wrapQuery(s.plugin(), query, keys));
            var same = new DataCompare().run(twice, twice, keys).join();
            assertTrue(same.same(), same.differences().toString());
            assertEquals(4, same.equal());

            var left = new DataCompare.Source(s, DataCompare.wrapQuery(s.plugin(), query, keys, other.plugin()));
            String plain = query.replace(" FROM DUAL", "");
            var right = new DataCompare.Source(other, DataCompare.wrapQuery(other.plugin(), plain, List.of("k", "r"),
                    s.plugin()));
            var mixed = new DataCompare().run(left, right, keys).join();
            assertTrue(mixed.same(), mixed.differences().toString());
            assertEquals(4, mixed.equal());
        }
    }

    /** Una chiave che è una durata: il server la ordina per quanto dura, non come testo. */
    @Test
    void leDurateFannoDaChiave() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("mysql") || engine.id().equals("mariadb"), "solo lì TIME è una durata");
        try (DatabaseSession s = engine.open()) {
            try {
                for (String table : List.of(LEFT, RIGHT)) {
                    LiveEngine.attempt(s, "DROP TABLE " + table);
                    s.execute("CREATE TABLE " + table + " (t TIME(6) PRIMARY KEY, nota INT)", YES).join();
                    s.execute("INSERT INTO " + table + " VALUES ('-02:00:00', 1), ('-01:30:25.5', 2), ('00:00:00', 3), "
                            + "('23:00:00', 4), ('123:00:00', 5), ('123:00:00.000001', 6)", YES).join();
                }
                s.execute("UPDATE " + RIGHT + " SET nota = 0 WHERE t IN ('-01:30:25.5', '123:00:00')", YES).join();
                var left = new DataCompare.Source(s, "SELECT * FROM " + LEFT + " ORDER BY t");
                var right = new DataCompare.Source(s, "SELECT * FROM " + RIGHT + " ORDER BY t");
                var r = new DataCompare().run(left, right, List.of("t")).join();
                assertEquals(2, r.different());
                assertEquals(4, r.equal());
                List<String> script = DataCompareScript.statements(r, s.plugin(), engine.node(MetaKind.TABLE, RIGHT));
                for (String statement : script) {
                    s.execute(statement, YES).join();
                }
                assertTrue(new DataCompare().run(left, right, List.of("t")).join().same(), script.toString());
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + LEFT);
                LiveEngine.attempt(s, "DROP TABLE " + RIGHT);
            }
        }
    }
}
