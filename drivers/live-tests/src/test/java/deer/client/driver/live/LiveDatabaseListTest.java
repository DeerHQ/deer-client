package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ExecutionResult;
import deer.client.db.ServerDatabase;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.MetadataService;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Più database sullo stesso server: stati, colonne di tabelle omonime e istruzioni sul database scelto. */
@Tag(LiveEngine.TAG)
class LiveDatabaseListTest {
    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    @Test
    void ogniDatabaseHaIlSuoStatoEIlSuoContenuto() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "L'elenco dei database con schemi è di SQL Server");
        try (DatabaseSession s = engine.open()) {
            List<String> names = List.of("dc_uno", "dc_due]x y", "dc_spento");
            List<String> quoted = names.stream().map(s.plugin()::quoteIdentifier).toList();
            try {
                quoted.forEach(n -> exec(s, "CREATE DATABASE " + n));
                exec(s, "CREATE TABLE " + quoted.get(0) + ".dbo.t (a int)");
                exec(s, "CREATE TABLE " + quoted.get(1) + ".dbo.t (b int)");
                exec(s, "ALTER DATABASE " + quoted.get(2) + " SET OFFLINE");

                Map<String, ServerDatabase.State> states = s.metadata().read(s.plugin()::databases).join().stream()
                        .collect(Collectors.toMap(ServerDatabase::name, ServerDatabase::state));
                assertEquals(ServerDatabase.State.ONLINE, states.get("dc_uno"));
                assertEquals(ServerDatabase.State.OFFLINE, states.get("dc_spento"));

                for (int i = 0; i < 2; i++) {
                    var tables = s.metadata().schemaModel(names.get(i), "dbo").join();
                    assertEquals(List.of(i == 0 ? "a" : "b"), tables.stream()
                            .filter(t -> t.table().name().equals("t")).findFirst().orElseThrow().columns().stream()
                            .map(c -> c.name()).toList());
                    var result = (ExecutionResult.Rows) s.execute("SELECT DB_NAME()",
                            ExecutionOptions.DEFAULT.withDatabase(names.get(i))).join();
                    assertEquals(names.get(i), result.rows().getFirst().getFirst());
                }
                assertEquals(1, s.metadata().children(MetadataService.tablesFolder("dc_uno", "dbo")).join().size());
            } finally {
                exec(s, "ALTER DATABASE " + quoted.get(2) + " SET ONLINE");
                quoted.forEach(n -> exec(s, "DROP DATABASE IF EXISTS " + n));
            }
        }
    }
}
