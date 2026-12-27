package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.MetadataCache;
import deer.client.engine.PluginRegistry;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** I contenitori e le tabelle degli strumenti (export, copia, ricerca nei dati) dalla cache del profilo. */
class ContenitoriDallaCacheTest {

    @Test
    void dueStrumentiSulloStessoProfiloLeggonoUnaVolta(@TempDir Path dir) throws Exception {
        ConnectionProfile profile = new ConnectionProfile("s", "sqlite", "sqlite", "", 0,
                dir.resolve("c.db").toString(), "", "", Map.of(), Environment.DEV, "", false, true, false);
        try (DatabaseSession s = new ConnectionFactory(PluginRegistry.load(),
                new DriverLibrary(dir.resolve("drivers"))).open(profile, null)) {
            s.execute("CREATE TABLE ordini (id INTEGER PRIMARY KEY)", ExecutionOptions.DEFAULT).join();
            s.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY)", ExecutionOptions.DEFAULT).join();
            MetadataCache cache = new MetadataCache();
            for (int tool = 0; tool < 2; tool++) {
                List<MetaNode> containers = Containers.of(cache, s).join();
                assertEquals(1, containers.size());
                List<MetaNode> tables = Containers.tables(cache, s, containers.getFirst()).join();
                assertEquals(List.of("clienti", "ordini"), tables.stream().map(MetaNode::name).toList());
            }
            assertEquals(1, cache.nodeReads(), "il secondo strumento ha riletto i contenitori");
            assertEquals(1, cache.reads(), "il secondo strumento ha riletto le tabelle");
        }
    }
}
