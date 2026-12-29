package deer.client.driver.duckdb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ColumnDef;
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
import java.nio.file.Path;
import java.sql.Types;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** I tipi di DuckDB che JDBC non conosce si leggono e si riscrivono uguali dalla griglia e da un file. */
class DuckDbTipiTest {
    private static final ExecutionOptions YES = ExecutionOptions.DEFAULT.confirm();

    @TempDir
    Path dir;

    private DatabaseSession open() throws Exception {
        assumeTrue(DuckDbConformanceTest.nativeHere(), "DuckDB non ha la libreria nativa per questa piattaforma");
        var profile = new ConnectionProfile("id-tipi", "prova", "duckdb", "", 0,
                dir.resolve("tipi.duckdb").toString(), "", "", Map.of(), Environment.DEV, "", false, true, false);
        return new ConnectionFactory(PluginRegistry.load(), DuckDbConformanceTest.library(dir)).open(profile, null);
    }

    private static List<List<Object>> run(DatabaseSession s, String sql) {
        return s.execute(sql, YES).join() instanceof ExecutionResult.Rows r ? r.rows() : List.of();
    }

    private static TableInfo table(DatabaseSession s) throws Exception {
        return s.metadata().tableInfo(node()).join();
    }

    private static MetaNode node() {
        return new MetaNode(MetaKind.TABLE, "t", null, "main", null, null, "", false);
    }

    @Test
    void le_etichette_enum_con_emoji_si_leggono_intere_e_si_possono_duplicare() throws Exception {
        try (DatabaseSession s = open()) {
            run(s, "CREATE TABLE t (id INTEGER PRIMARY KEY, v ENUM('blu', 'è', '😀', 'è😀', 'ð', '😁'))");
            run(s, "INSERT INTO t VALUES (1, 'blu'), (2, 'è'), (3, '😀'), (4, 'è😀'), (5, 'ð'), (6, '😁'), (7, NULL)");
            var rows = run(s, "SELECT v, CAST(v AS VARCHAR) FROM t ORDER BY id");
            assertEquals(List.of("blu", "è", "😀", "è😀", "ð", "😁"),
                    rows.subList(0, 6).stream().map(List::getFirst).toList());
            assertEquals(rows.stream().map(row -> row.get(1)).toList(), rows.stream().map(List::getFirst).toList());

            var editor = new DataEditor(new DuckDbPlugin(), table(s));
            s.apply(editor.statements(List.of(new RowChange.Insert(Map.of("id", 8, "v", rows.get(3).getFirst())))),
                    YES).join();
            assertEquals("è😀", run(s, "SELECT CAST(v AS VARCHAR) FROM t WHERE id = 8").getFirst().getFirst());
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "JSON | '{\"a\":  1, \"b\": [\"x\", null]}'",
        "JSON | 'null'",
        "UUID | '6f1c2d3e-0000-4000-8000-000000000001'",
        "HUGEINT | -170141183460469231731687303715884105727",
        "UHUGEINT | 340282366920938463463374607431768211455",
        "UBIGINT | 18446744073709551615",
        "BIGNUM | 12345678901234567890123456789012345678901234567890",
        "ENUM('a', 'UNION(') | 'UNION('",
        "BIT | '0101'",
        "BIT | '1'",
        "INTERVAL | INTERVAL '1 year 3 days 4.5 seconds'",
        "TIMESTAMP_S | '2026-03-29 02:30:00'",
        "TIMESTAMP_MS | '0044-03-15 (BC) 12:34:56.5'",
        "TIMESTAMP_NS | '2026-01-01 01:02:03.123456789'",
        "INTEGER[] | [1, NULL, 3]",
        "INTEGER[][] | [[1, NULL], [], NULL]",
        "INTEGER[2] | [1, 2]",
        "VARCHAR[] | ['x', 'y, z', NULL, 'NULL', '', 'it''s', 'a\\b', ' sp ', '[q]', '\"d\"', 'è']",
        "VARCHAR[] | []",
        "BLOB[] | ['\\xAA\\x41'::BLOB]",
        "JSON[] | ['{\"a\":1}', '\"x, y\"']",
        "TIMESTAMP[] | ['2026-03-29 02:30:00', '0044-03-15 (BC) 10:00:00', 'infinity']",
        "TIMESTAMPTZ[] | ['2026-01-01 00:00:00+00']",
        "MAP(VARCHAR, INTEGER) | MAP {'a, b=3': 1, 'k': NULL}",
        "MAP(INTEGER, VARCHAR[]) | MAP {1: ['x, y'], 2: []}",
        "STRUCT(a INTEGER, \"b b\" VARCHAR, c INTEGER[], variant JSON) "
                + "| {'a': 1, 'b b': 'ci, ao}', 'c': [1, 2], 'variant': '{\"z\":1}'}",
        "STRUCT(a INTEGER, b VARCHAR)[] | [{'a': 1, 'b': 'x, y'}, NULL]",
        "TUPLE(INTEGER, VARCHAR) | (1, 'x, y')",
    })
    void unaRigaDuplicataUnaCellaEUnFileHannoLoStessoValore(String type, String value) throws Exception {
        try (DatabaseSession s = open()) {
            run(s, "CREATE TABLE t (id INTEGER PRIMARY KEY, v " + type + ")");
            run(s, "INSERT INTO t VALUES (1, " + value + "), (2, NULL)");
            Object shown = run(s, "SELECT v FROM t WHERE id = 1").getFirst().getFirst();

            var editor = new DataEditor(new DuckDbPlugin(), table(s));
            Map<String, Object> copy = new LinkedHashMap<>();
            copy.put("id", 3);
            copy.put("v", shown);
            List<RowChange> changes = List.of(new RowChange.Insert(copy),
                    new RowChange.Update(Map.of("id", 2), Map.of("v", shown.toString())));
            s.apply(editor.statements(changes), YES).join();
            s.insertBatch(node(), List.of("id", "v"), List.of(List.<Object>of(4, shown.toString())).iterator(), 10, YES)
                    .join();

            assertEquals(4L, count(s, ""));
            assertEquals(4L, count(s, " WHERE v IS NOT DISTINCT FROM (SELECT v FROM t WHERE id = 1)"
                    + " AND CAST(v AS VARCHAR) = (SELECT CAST(v AS VARCHAR) FROM t WHERE id = 1)"), "mostrato: " + shown);
        }
    }

    private static long count(DatabaseSession s, String where) {
        return ((Number) run(s, "SELECT count(*) FROM t" + where).getFirst().getFirst()).longValue();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "UUID | 6f1c2d3e-0000-4000-8000-000000000001",
        "HUGEINT | -170141183460469231731687303715884105727",
        "UBIGINT | 9",
        "ENUM('a', 'b') | b",
        "BIT | 0101",
        "TIMESTAMP_NS | 2026-01-01 01:02:03.123456789",
    })
    void questiTipiSiUsanoComeChiave(String type, String key) throws Exception {
        try (DatabaseSession s = open()) {
            run(s, "CREATE TABLE t (id " + type + " PRIMARY KEY, nota VARCHAR)");
            run(s, "INSERT INTO t VALUES ('" + key + "', 'prima')");
            Object shown = run(s, "SELECT id FROM t").getFirst().getFirst();
            var editor = new DataEditor(new DuckDbPlugin(), table(s));
            s.apply(editor.statements(List.of(new RowChange.Update(Map.of("id", shown), Map.of("nota", "dopo")))), YES)
                    .join();
            assertEquals("dopo", run(s, "SELECT nota FROM t").getFirst().getFirst());
        }
    }

    @Test
    void unTestoNonValidoELasciaLaTabellaComEra() throws Exception {
        try (DatabaseSession s = open()) {
            run(s, "CREATE TABLE t (id INTEGER PRIMARY KEY, v JSON)");
            run(s, "INSERT INTO t VALUES (1, '{\"a\":1}')");
            var editor = new DataEditor(new DuckDbPlugin(), table(s));
            var statements = editor.statements(List.of(new RowChange.Update(Map.of("id", 1), Map.of("v", "{a"))));
            var error = assertThrows(CompletionException.class, () -> s.apply(statements, YES).join());
            assertTrue(error.getMessage().contains("JSON"), error.getMessage());
            assertEquals("{\"a\":1}", run(s, "SELECT v FROM t").getFirst().getFirst());
        }
    }

    /** DuckDB leggerebbe «3» come il testo e non come il numero, senza un errore. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "UNION(n INTEGER, t VARCHAR) | 3::INTEGER",
        "VARIANT | 3",
        "STRUCT(a INTEGER, u UNION(n INTEGER, t VARCHAR)) | {'a': 1, 'u': 3::INTEGER}",
        "VARIANT[] | [3]",
    })
    void doveIlTestoPerdeIlTipoDelValoreUnErroreLoDice(String type, String value) throws Exception {
        try (DatabaseSession s = open()) {
            run(s, "CREATE TABLE t (id INTEGER PRIMARY KEY, v " + type + ")");
            run(s, "INSERT INTO t VALUES (1, " + value + ")");
            Object shown = run(s, "SELECT v FROM t").getFirst().getFirst();
            var editor = new DataEditor(new DuckDbPlugin(), table(s));
            var error = assertThrows(Exception.class,
                    () -> editor.statements(List.of(new RowChange.Insert(Map.of("id", 2, "v", shown)))));
            assertTrue(error.getMessage().contains("non dice di che tipo"), error.getMessage());
            Map<String, Object> empty = new LinkedHashMap<>();
            empty.put("id", 2);
            empty.put("v", null);
            s.apply(editor.statements(List.of(new RowChange.Insert(empty))), YES).join();
            assertEquals(1L, count(s, " WHERE v IS NULL"));
        }
    }

    @Test
    void lEraInFondoValeAncheNeiTimestampConAltriDecimali() {
        var plugin = new DuckDbPlugin();
        assertEquals("0044-03-15 (BC) 10:00:00",
                plugin.serverText("0044-03-15 10:00:00 BC", column(Types.OTHER, "TIMESTAMP_MS")));
        assertEquals("testo", plugin.serverText("testo", column(Types.OTHER, "ENUM('testo')")));
        assertNull(plugin.serverText("testo", column(Types.VARCHAR, "VARCHAR")));
        assertNull(plugin.serverText("1", column(Types.INTEGER, "INTEGER")));
    }

    private static ColumnDef column(int jdbcType, String name) {
        return new ColumnDef("c", name, jdbcType, 0, 0, true, null, false, "", 1);
    }
}
