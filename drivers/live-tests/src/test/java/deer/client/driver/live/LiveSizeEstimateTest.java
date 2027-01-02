package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Le lunghezze delle colonne per la stima dello spazio, sui motori che le danno. */
@Tag(LiveEngine.TAG)
class LiveSizeEstimateTest {
    @Test
    void leLunghezzeSiLeggono() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(List.of("oracle", "sqlserver", "postgresql").contains(engine.id()), engine.id());
        try (DatabaseSession session = engine.open()) {
            var source = session.plugin().sizeEstimates().orElseThrow();
            session.execute("CREATE TABLE dc_size (id INT, nome VARCHAR(20))", ExecutionOptions.DEFAULT.confirm())
                    .join();
            try {
                String schema = engine.id().equals("sqlserver") ? "dbo" : engine.id().equals("postgresql") ? "public"
                        : String.valueOf(LiveEngine.rows(session, "SELECT USER FROM dual").getFirst().getFirst());
                String name = engine.id().equals("oracle") ? "DC_SIZE" : "dc_size";
                var table = new TableInfo(new MetaNode(MetaKind.TABLE, name, null, schema, null, null, "", true, null), List.of(),
                        List.of(), List.of(), List.of(), "", false);
                var columns = session.metadata().tableInfo(table.table()).join();
                var lengths = session.readAside(c -> source.lengths(c, columns)).join();
                assertTrue(lengths.rows() <= 0, lengths.toString());
            } finally {
                session.execute("DROP TABLE dc_size", ExecutionOptions.DEFAULT.confirm()).join();
            }
        }
    }
}
