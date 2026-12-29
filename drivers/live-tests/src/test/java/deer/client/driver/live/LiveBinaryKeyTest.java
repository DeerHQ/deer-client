package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DataEditor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.RowChange;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Una riga con la chiave binaria, come un UUID in {@code BINARY(16)}, si modifica e si elimina. */
@Tag(LiveEngine.TAG)
class LiveBinaryKeyTest {
    private static final String TABLE = "dc_chiave_binaria";

    @Test
    void laChiaveBinariaLettaDallaGrigliaTrovaLaSuaRiga() throws Exception {
        LiveEngine engine = LiveEngine.require();
        String type = switch (engine.id()) {
            case "postgresql", "cockroachdb" -> "BYTEA";
            case "oracle" -> "RAW(16)";
            case "trino" -> "VARBINARY";
            default -> "BINARY(16)";
        };
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
            run(s, engine.ddl("CREATE TABLE \"" + TABLE + "\" (\"id\" " + type
                    + " NOT NULL PRIMARY KEY, \"nome\" VARCHAR(20))"));
            try {
                MetaNode node = engine.node(MetaKind.TABLE, TABLE);
                DataEditor editor = new DataEditor(s.plugin(), s.metadata().tableInfo(node).join());
                if (!s.plugin().enforcesRowKeys() || engine.id().equals("trino")) {
                    // In ClickHouse la chiave primaria ammette duplicati: non trova una riga sola, e non si usa.
                    // Trino non ha chiavi primarie: la griglia resta in sola lettura.
                    assertEquals(List.of(), editor.keyColumns());
                    return;
                }
                assertEquals(List.of("id"), editor.keyColumns());
                s.apply(editor.statements(List.of(insert("00ff10203040506070809010a0b0c0d0", "uno"),
                        insert("00ff10203040506070809010a0b0c0d1", "due"),
                        insert("00000000000000000000000000000000", "tre"))), ExecutionOptions.DEFAULT).join();
                List<List<Object>> read = read(s, node);
                s.apply(editor.statements(List.of(
                        new RowChange.Update(Map.of("id", read.get(1).get(0)), Map.of("nome", "cambiato")),
                        new RowChange.Delete(Map.of("id", read.get(0).get(0))))), ExecutionOptions.DEFAULT).join();
                assertEquals(List.of("cambiato", "due"), read(s, node).stream().map(r -> r.get(1)).toList());
            } finally {
                if (!s.isAutoCommit()) {
                    s.commit().join();
                }
                LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
            }
        }
    }

    private static RowChange insert(String hex, String name) {
        return new RowChange.Insert(Map.of("id", "0x" + hex, "nome", name));
    }

    private static List<List<Object>> read(DatabaseSession s, MetaNode node) {
        return ((ExecutionResult.Rows) s.execute(s.plugin().dataQuery(node, "", s.plugin().quoteIdentifier("id"), 100),
                ExecutionOptions.DEFAULT).join()).rows();
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }
}
