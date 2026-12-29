package deer.client.driver.h2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionEstimates;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import deer.client.engine.ValueFormatter;
import java.nio.file.Path;
import java.util.Map;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Le stime e il limite di H2, su un database vero. */
class H2EsecuzioneTest {

    private static DatabaseSession open(Path dir) throws Exception {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(new ConnectionProfile("id-e", "prova", "h2", "", 0, dir.resolve("e.mv.db").toString(), "sa",
                        "", Map.of(), Environment.DEV, "", false, true, false), null);
    }

    @Test
    void leRigheDellaTabellaVengonoDaRowCountEstimate(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir)) {
            s.execute("CREATE TABLE ordini (id INT PRIMARY KEY, v INT)", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO ordini SELECT X, X FROM SYSTEM_RANGE(1, 250)", ExecutionOptions.DEFAULT).join();
            MetaNode lower = new MetaNode(MetaKind.TABLE, "ordini", null, null, null, null, "", false);
            MetaNode upper = new MetaNode(MetaKind.TABLE, "ORDINI", null, "PUBLIC", null, null, "", false);
            assertEquals(OptionalLong.of(250), ExecutionEstimates.tableRows(s, lower).join(),
                    "un nome senza virgolette si cerca anche in maiuscolo");
            assertEquals(OptionalLong.of(250), ExecutionEstimates.tableRows(s, upper).join());
            assertEquals(OptionalLong.empty(), ExecutionEstimates.tableRows(s, new MetaNode(MetaKind.TABLE, "manca",
                    null, null, null, null, "", false)).join());
        }
    }

    @Test
    void ilLimiteDelDialettoFunzionaDavvero(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir)) {
            s.execute("CREATE TABLE t (id INT)", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO t SELECT X FROM SYSTEM_RANGE(1, 50)", ExecutionOptions.DEFAULT).join();
            String limited = s.plugin().limitQuery("SELECT * FROM t ORDER BY id;", 7);
            var r = (ExecutionResult.Rows) s.execute(limited, ExecutionOptions.DEFAULT).join();
            assertEquals(7, r.rows().size());
            assertFalse(s.plugin().transactionalDdl());
        }
    }

    @Test
    void ilDocumentoJsonELaColonnaBinariaConservanoIlProprioTipo(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir)) {
            var result = (ExecutionResult.Rows) s.execute("SELECT JSON '{\"k\":\"é\"}', X'7B7D'",
                    ExecutionOptions.DEFAULT).join();
            var row = result.rows().getFirst();
            assertEquals("{\"k\":\"é\"}", row.get(0));
            assertInstanceOf(ValueFormatter.Binary.class, row.get(1));
        }
    }
}
