package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DataEditor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.RowChange;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Le barre rovesciate dell'SQL generato valgono lo stesso con e senza {@code NO_BACKSLASH_ESCAPES}. */
@Tag(LiveEngine.TAG)
class LiveBackslashTest {
    private static final String TABLE = "dc_barre_cartelle";
    private static final List<String> PATHS = List.of("C:\\ordini", "\\\\server\\l'ora\\", "è\\\r\n\\t");

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static List<Object> left(DatabaseSession s) {
        return LiveEngine.rows(s, "SELECT percorso FROM " + TABLE + " ORDER BY id").stream().map(List::getFirst)
                .toList();
    }

    @Test
    void lExportEIlDeleteCopiatoConservanoLeBarre(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(List.of("mysql", "mariadb").contains(engine.id()), "la modalità è di MySQL e MariaDB");
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin p = s.plugin();
            MetaNode node = engine.node(MetaKind.TABLE, TABLE);
            Path file = dir.resolve("cartelle.sql");
            try (var writer = Exporters.open(ExportFormat.SQL_INSERT, file, ExportOptions.defaults()
                    .withTableName(TABLE).withBom(false).withQuoteIdentifier(p::quoteIdentifier)
                    .withColumnLiteral(p::columnLiteral))) {
                writer.start(List.of(new ColumnInfo("percorso", "VARCHAR", Types.VARCHAR)));
                for (String path : PATHS) {
                    writer.row(List.of(path));
                }
                writer.end();
            }
            for (String mode : List.of("", "NO_BACKSLASH_ESCAPES")) {
                LiveEngine.attempt(s, "DROP TABLE " + TABLE);
                exec(s, "CREATE TABLE " + TABLE + " (id INT AUTO_INCREMENT PRIMARY KEY, percorso VARCHAR(60) "
                        + "CHARACTER SET utf8mb4 COLLATE utf8mb4_bin)");
                try {
                    exec(s, "SET SESSION sql_mode = '" + mode + "'");
                    for (String sql : Files.readString(file).split(";\\R")) {
                        exec(s, sql);
                    }
                    assertEquals(List.copyOf(PATHS), left(s), mode);
                    DataEditor editor = new DataEditor(p, s.metadata().tableInfo(node).join());
                    for (int i = 0; i < PATHS.size(); i++) {
                        String sql = "DELETE FROM " + TABLE + " WHERE percorso = "
                                + p.shownLiteral(PATHS.get(i), Types.VARCHAR);
                        exec(s, sql);
                        assertEquals(PATHS.subList(i + 1, PATHS.size()), left(s), sql);
                    }
                    String insert = DataEditor.preview(editor.statements(List.of(new RowChange.Insert(
                            Map.of("percorso", PATHS.get(1))))), p::shownLiteral);
                    exec(s, insert.strip().replaceAll(";$", ""));
                    assertEquals(List.of(PATHS.get(1)), left(s), insert);
                } finally {
                    LiveEngine.attempt(s, "DROP TABLE " + TABLE);
                }
            }
        }
    }
}
