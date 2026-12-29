package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.features.SchemaCompareView.SchemaRef;
import deer.client.app.features.SchemaComparison.Options;
import deer.client.app.features.SchemaComparison.Result;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** I tipi decimali di SQLite nella documentazione dello schema e nella migrazione tra due file. */
class DecimaliSqliteTest {
    private static final SchemaRef MAIN = new SchemaRef(null, null);

    @TempDir
    private Path dir;

    /** Il driver dà come dimensione la somma di precisione e scala. */
    @Test
    void iDecimaliTengonoLaPrecisioneDichiarata() throws Exception {
        try (DatabaseSession source = open("sorgente"); DatabaseSession target = open("destinazione")) {
            run(source, "CREATE TABLE ordini(numero INTEGER NOT NULL PRIMARY KEY, totale NUMERIC(10,2) NOT NULL)");
            run(source, "CREATE TABLE \"Acquisti 2026\"(codice INTEGER, cifra DECIMAL(12,2))");

            var model = new SchemaDocumentation.Model("prova", "", SchemaCompareView.tables(source.metadata(), MAIN,
                    true).join(), List.of(), List.of(), "");
            for (String text : List.of(SchemaDocumentation.markdown(model, null), SchemaDocumentation.html(model),
                    migrate(source, target).toString())) {
                assertTrue(text.contains("NUMERIC(10,2)"), text);
                assertTrue(text.contains("DECIMAL(12,2)"), text);
            }
            assertEquals(List.of(), compare(source, target).differences());
        }
    }

    private static List<String> migrate(DatabaseSession source, DatabaseSession target) throws Exception {
        List<String> script = SchemaComparison.migration(compare(source, target),
                new PluginDdlDialect(target.plugin()), null, null, null, false);
        script.forEach(sql -> run(target, sql));
        return script;
    }

    private static Result compare(DatabaseSession source, DatabaseSession target) throws Exception {
        return SchemaComparison.compare(SchemaCompareView.tables(source.metadata(), MAIN, true).join(),
                SchemaCompareView.tables(target.metadata(), MAIN, true).join(), Options.DEFAULT);
    }

    private DatabaseSession open(String name) throws Exception {
        ConnectionProfile profile = new ConnectionProfile(name, name, "sqlite", "", 0,
                dir.resolve(name + ".db").toString(), "", "", Map.of(), Environment.DEV, "", false, true, false, null);
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(profile, null);
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }
}
