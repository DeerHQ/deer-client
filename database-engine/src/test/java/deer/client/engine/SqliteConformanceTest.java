package deer.client.engine;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.engine.testing.PluginConformanceTest;
import java.nio.file.Path;
import java.util.Map;

/** La batteria comune dei plugin su SQLite. */
class SqliteConformanceTest extends PluginConformanceTest {
    @Override
    protected java.util.List<String> richIndexes() {
        String on = " ON \"indici\" ";
        return java.util.List.of("CREATE INDEX \"discendente\"" + on + "(\"zona\" DESC, \"nota\")",
                "CREATE UNIQUE INDEX \"senza_maiuscole\"" + on + "(\"zona\" COLLATE NOCASE)",
                "CREATE INDEX \"minuscole\"" + on + "(lower(\"zona\")) -- commento con WHERE\n",
                "CREATE INDEX \"in_parte\"" + on + "([zona], `nota`) WHERE \"nota\" <> ' WHERE ('");
    }

    @Override
    protected java.util.List<String> partialIndexes() {
        return java.util.List.of("CREATE UNIQUE INDEX attivi ON indici(zona) WHERE attivo = 1",
                "CREATE UNIQUE INDEX inattivi ON indici(zona) WHERE NOT attivo");
    }
    @Override
    protected ConnectionProfile profile(Path dir) {
        return new ConnectionProfile("t", "prova", "sqlite", "", 0, dir.resolve("c.db").toString(), "", "", Map.of(),
                Environment.DEV, "", false, true, false);
    }
}
