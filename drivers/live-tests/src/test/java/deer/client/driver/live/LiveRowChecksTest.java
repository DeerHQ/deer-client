package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DataEditor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.RowChange;
import deer.client.engine.RowConflictException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Le righe rilette prima di salvare: con i tipi di ogni motore una riga non toccata risulta uguale a come
 * l'ha letta la griglia, e una cambiata da un'altra sessione ferma il salvataggio.
 */
@Tag(LiveEngine.TAG)
class LiveRowChecksTest {
    /** Per ogni motore le colonne dopo {@code id} e {@code nota}, e i loro valori. */
    private static final Map<String, List<String>> TYPES = Map.of(
            "postgresql", List.of("a REAL, b DOUBLE PRECISION, c NUMERIC(12,3), d DATE, e TIME(6), f TIMETZ, "
                    + "g TIMESTAMP(6), h TIMESTAMPTZ, i UUID, j JSONB, k JSON, l BYTEA, m TEXT[], n INTERVAL, o BOOLEAN, "
                    + "p XML, q INET, r BIT(5), s CHAR(6), t INT4RANGE, u POINT, v TEXT, w MONEY",
                    "1.2345678, 0.1, 1.500, '0044-03-15 BC', '02:30:00.123456', '02:30:00+05:30', "
                    + "'2026-03-29 02:30:00.123456', 'infinity', '6f1c1f0e-1f3e-4a55-9d5e-1d2f3a4b5c6d', '{\"b\":1,\"a\":[null]}', "
                    + "'{\"b\": 1}', '\\x00ff', '{a,NULL,\"b,c\"}', '1 mon 2 days 03:04:05.6', true, '<a>1</a>', "
                    + "'10.0.0.1/8', B'10110', 'ab', '[1,5)', '(1.5,2)', repeat('à', 90000), 12.34"),
            "mysql", List.of("a FLOAT, b DOUBLE, c DECIMAL(12,3), d DATE, e TIME(6), f YEAR, g DATETIME(6), "
                    + "h TIMESTAMP(6) NULL, i BIGINT UNSIGNED, j JSON, k ENUM('x','y'), l VARBINARY(9), m LONGBLOB, "
                    + "n SET('x','y'), o TINYINT(1), p BIT(9), q CHAR(6), r LONGTEXT, s POINT",
                    "1.2345678, 0.1, 1.500, '2026-12-28', '-30:30:00.123456', 2026, '2026-03-29 02:30:00.123456', "
                    + "'2026-10-25 02:30:00', 18446744073709551615, '{\"b\": 1, \"a\": [null]}', 'y', X'00FF', "
                    + "REPEAT(X'00FF', 90000), 'x,y', 1, b'101010101', 'ab', REPEAT('à', 90000), POINT(1.5, 2)"),
            "sqlserver", List.of("a REAL, b FLOAT, c DECIMAL(12,3), d DATE, e TIME(7), f DATETIME, g DATETIME2(7), "
                    + "h DATETIMEOFFSET(7), i UNIQUEIDENTIFIER, j XML, k MONEY, l VARBINARY(9), m VARBINARY(MAX), "
                    + "n NVARCHAR(MAX), o BIT, p SMALLDATETIME, q CHAR(6), r ROWVERSION",
                    "1.2345678, 0.1, 1.500, '2026-12-28', '02:30:00.1234567', '2026-03-29T02:30:00.123', "
                    + "'2026-03-29T02:30:00.1234567', '2026-10-25T02:30:00.1234567+05:30', "
                    + "'6f1c1f0e-1f3e-4a55-9d5e-1d2f3a4b5c6d', '<a>1</a>', 12.3456, 0x00FF, "
                    + "CAST(REPLICATE(CAST('ab' AS VARCHAR(MAX)), 90000) AS VARBINARY(MAX)), "
                    + "REPLICATE(CAST(N'à' AS NVARCHAR(MAX)), 90000), 1, '2026-12-28T10:11:00', 'ab', DEFAULT"),
            "oracle", List.of("a BINARY_FLOAT, b BINARY_DOUBLE, c NUMBER(12,3), d DATE, e TIMESTAMP(9), "
                    + "f TIMESTAMP(6) WITH TIME ZONE, g TIMESTAMP(6) WITH LOCAL TIME ZONE, h RAW(9), i CLOB, j BLOB, "
                    + "k INTERVAL DAY TO SECOND, l CHAR(6), m NUMBER, n NVARCHAR2(9)",
                    "1.2345678, 0.1, 1.5, DATE '2026-12-28', TIMESTAMP '2026-03-29 02:30:00.123456789', "
                    + "TIMESTAMP '2026-10-25 02:30:00 +05:30', TIMESTAMP '2026-10-25 02:30:00 +05:30', HEXTORAW('00FF'), "
                    + "TO_CLOB(RPAD('a', 4000, 'b')) || RPAD('a', 4000, 'c'), TO_BLOB(HEXTORAW('00FF')), "
                    + "INTERVAL '1 02:03:04.5' DAY TO SECOND, 'ab', 1/3, N'à'"));

    @Test
    void unaRigaNonToccataSiSalvaEUnaCambiataNo() throws Exception {
        LiveEngine engine = LiveEngine.require();
        String driver = engine.id().equals("mariadb") ? "mysql" : engine.id();
        assumeTrue(TYPES.containsKey(driver), engine.id() + ": tipi non scritti");
        String table = driver.equals("oracle") ? "DC_RILETTE" : "dc_rilette";
        List<String> types = TYPES.get(driver);
        try (DatabaseSession s = engine.open(); DatabaseSession other = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE " + table);
            run(s, "CREATE TABLE " + table + " (id INTEGER NOT NULL PRIMARY KEY, nota VARCHAR(20), " + types.get(0) + ")");
            try {
                run(s, "INSERT INTO " + table + " VALUES (1, 'prima', " + types.get(1) + ")");
                run(s, "INSERT INTO " + table + " (id, nota) VALUES (2, 'vuota')");
                MetaNode node = engine.node(MetaKind.TABLE, table);
                DataEditor editor = new DataEditor(s.plugin(), s.metadata().tableInfo(node).join());
                for (boolean lazy : List.of(false, true)) {
                    List<Map<String, Object>> rows = rows(s, node, ExecutionOptions.DEFAULT.withLazyLobs(lazy));
                    String nota = rows.getFirst().keySet().stream().filter("nota"::equalsIgnoreCase).findFirst()
                            .orElseThrow();
                    assertEquals(2, save(s, editor, new RowChange.Update(rows.get(0), Map.of(nota, "mia")),
                            new RowChange.Update(rows.get(1), Map.of(nota, "mia"))));
                    List<Map<String, Object>> read = rows(s, node, ExecutionOptions.DEFAULT.withLazyLobs(lazy));
                    run(other, "UPDATE " + table + " SET nota = 'altrui' WHERE id = 2");
                    CompletionException conflict = assertThrows(CompletionException.class, () -> save(s, editor,
                            new RowChange.Update(read.get(0), Map.of(nota, "x")), new RowChange.Delete(read.get(1))));
                    assertInstanceOf(RowConflictException.class, conflict.getCause());
                    assertTrue(conflict.getCause().getMessage().contains("altrui"), conflict.getCause().getMessage());
                    assertEquals("mia", rows(s, node, ExecutionOptions.DEFAULT).getFirst().get(nota));
                }
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + table);
            }
        }
    }

    private static int save(DatabaseSession s, DataEditor editor, RowChange... changes) throws Exception {
        return s.apply(editor.statements(List.of(changes)), editor.checks(List.of(changes)), ExecutionOptions.DEFAULT)
                .join();
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static List<Map<String, Object>> rows(DatabaseSession s, MetaNode table, ExecutionOptions options) {
        DatabasePlugin p = s.plugin();
        ExecutionResult.Rows read = (ExecutionResult.Rows) s.execute(p.dataQuery(table, "", "id", 10), options).join();
        List<Map<String, Object>> out = new ArrayList<>();
        for (List<Object> row : read.rows()) {
            Map<String, Object> values = new LinkedHashMap<>();
            for (int i = 0; i < row.size(); i++) {
                values.put(read.columns().get(i).label(), row.get(i));
            }
            out.add(values);
        }
        return out;
    }
}
