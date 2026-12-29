package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.TableCopy;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Le tuple di ClickHouse si leggono come le scrive il server, che le rilegge uguali. */
@Tag(LiveEngine.TAG)
class LiveTupleTest {
    private static final ExecutionOptions CONFIRMED = new ExecutionOptions(100, 10_000, true);

    private static List<List<Object>> rows(DatabaseSession s, String sql) {
        return ((ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join()).rows();
    }

    @Test
    void leTupleHannoIlTestoDelServer() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("clickhouse"), "le tuple sono di ClickHouse");
        try (DatabaseSession s = engine.open()) {
            for (String tuple : List.of("tuple(toUInt8(1), 'sì')", "tuple(1, tuple(2, 'l\\'a \\\\ b\\n'), [3, 4], NULL)",
                    "tuple(['a'], [tuple(1, 2)], map('k', [1]), (1.5, 2.5)::Point, [(0, 0)]::Ring)",
                    "tuple(toDateTime('2024-01-02 03:04:05'), toDate('2024-01-02'), toDecimal64(1.25, 2), nan, true)",
                    "tuple(toDateTime64('2024-01-02 03:04:05.12', 2, 'Europe/Rome'), toIPv4('1.2.3.4'), toUUID("
                            + "'61f0c404-5cb3-11e7-907b-a6006ad3dba0'), toUInt64(18446744073709551615))",
                    "map('k', tuple(1, 'z'))", "(1.5, 2.5)::Point")) {
                List<Object> row = rows(s, "SELECT " + tuple + " AS v, toString(v) AS t").getFirst();
                assertEquals(row.get(1), row.get(0), tuple);
            }
        }
    }

    @Test
    void unaTuplaSiCopiaInUnAltraTabella() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("clickhouse"), "le tuple sono di ClickHouse");
        try (DatabaseSession s = engine.open(); DatabaseSession to = engine.open()) {
            for (String t : List.of("deer_tuple", "deer_tuple_copia")) {
                s.execute("DROP TABLE IF EXISTS " + t, CONFIRMED).join();
            }
            s.execute("CREATE TABLE deer_tuple (id Int32, coppia Tuple(UInt8, String)) ENGINE = MergeTree"
                    + " ORDER BY id", ExecutionOptions.DEFAULT).join();
            try {
                s.execute("INSERT INTO deer_tuple VALUES (1, (1, 'sì')), (2, (2, 'l\\'altra, \"b\"'))",
                        ExecutionOptions.DEFAULT).join();
                TableInfo info = s.metadata().tableInfo(engine.node(MetaKind.TABLE, "deer_tuple")).join();
                List<String> names = List.of("id", "coppia");
                new TableCopy().run(s, to, new TableCopy.Mapping(info.table(), engine.node(MetaKind.TABLE,
                        "deer_tuple_copia"), names, names), info, 100, CONFIRMED).join();
                String text = "SELECT id, toString(coppia) FROM %s ORDER BY id";
                assertEquals(rows(s, text.formatted("deer_tuple")), rows(s, text.formatted("deer_tuple_copia")));
                String shown = rows(s, "SELECT coppia FROM deer_tuple WHERE id = 2").getFirst().getFirst().toString();
                s.execute("INSERT INTO deer_tuple VALUES (3, " + s.plugin().stringLiteral(shown) + ")",
                        ExecutionOptions.DEFAULT).join();
                assertEquals(1L, ((Number) rows(s, "SELECT uniqExact(coppia) FROM deer_tuple WHERE id > 1").getFirst()
                        .getFirst()).longValue(), "il testo mostrato si rilegge uguale");
            } finally {
                s.execute("DROP TABLE deer_tuple", CONFIRMED).join();
                s.execute("DROP TABLE IF EXISTS deer_tuple_copia", CONFIRMED).join();
            }
        }
    }
}
