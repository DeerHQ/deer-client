package deer.client.driver.h2;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.engine.testing.PluginConformanceTest;
import java.nio.file.Path;
import java.util.Map;

/** La batteria comune dei plugin su un database H2 vero, in un file temporaneo. */
class H2ConformanceTest extends PluginConformanceTest {
    @Override
    protected java.util.List<String> richIndexes() {
        String on = " ON \"indici\" ";
        return java.util.List.of("CREATE INDEX \"discendente\"" + on + "(\"zona\" DESC, \"nota\")",
                "CREATE UNIQUE NULLS NOT DISTINCT INDEX \"un_null\"" + on + "(\"attivo\", \"nota\")",
                "CREATE UNIQUE INDEX \"con_nota\"" + on + "(\"attivo\", \"id\") INCLUDE (\"nota\")",
                "CREATE INDEX \"null_dopo\"" + on + "(\"zona\" NULLS LAST)");
    }
    @Override
    protected ConnectionProfile profile(Path dir) {
        return new ConnectionProfile("h2", "prova", "h2", "", 0, dir.resolve("prova").toString(), "sa", "", Map.of(),
                Environment.DEV, "", false, true, false);
    }

    @Override
    protected String schema() {
        return "PUBLIC";
    }
}
