package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.TableCopy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Gli istanti con dodici decimali restano quelli: griglia, SQL generato e copia in un file. */
@Tag(LiveEngine.TAG)
class LiveDecimalsBeyondNanosTest {
    private static final String TABLE = "dc_nanosecondi_origine";

    @Test
    void iDodiciDecimaliNonPassanoAlGiornoDopo(@TempDir Path dir) throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("trino"), "i valori sono scritti per Trino");
        List<String> values = List.of("2000-02-29 23:59:59.999999999999", "1970-01-01 00:00:00.000000000001");
        ExecutionOptions yes = ExecutionOptions.DEFAULT.confirm();
        try (DatabaseSession s = engine.open(); DatabaseSession file = LiveEngine.sqlite(dir.resolve("d.db")).open()) {
            LiveEngine.attempt(s, "DROP TABLE " + TABLE);
            try {
                s.execute("CREATE TABLE " + TABLE + " AS SELECT TIMESTAMP '" + values.get(0) + "' AS a, TIMESTAMP '"
                        + values.get(1) + "' AS b", yes).join();
                var rows = (ExecutionResult.Rows) s.execute("SELECT a, b FROM " + TABLE, yes).join();
                assertEquals(List.of(values), rows.rows());

                List<String> literals = new ArrayList<>();
                for (int i = 0; i < values.size(); i++) {
                    ColumnInfo column = rows.columns().get(i);
                    literals.add(s.plugin().columnLiteral((String) rows.rows().getFirst().get(i), column));
                }
                assertEquals(List.of(List.of(1L)), LiveEngine.rows(s, "SELECT count(*) FROM " + TABLE + " WHERE a = "
                        + literals.get(0) + " AND b = " + literals.get(1)));

                TableInfo info = s.metadata().tableInfo(engine.node(MetaKind.TABLE, TABLE)).join();
                MetaNode copy = new MetaNode(MetaKind.TABLE, "istanti", null, null, null, null, "", false);
                new TableCopy().run(s, file, new TableCopy.Mapping(info.table(), copy, List.of("a", "b"),
                        List.of("a", "b")), info, 1, yes).join();
                assertEquals(List.of(values), LiveEngine.rows(file, "SELECT a, b FROM istanti"));
            } finally {
                LiveEngine.attempt(s, "DROP TABLE " + TABLE);
            }
        }
    }
}
