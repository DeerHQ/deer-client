package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.features.SchemaCompareView.SchemaRef;
import deer.client.app.features.SchemaComparison.Change;
import deer.client.app.features.SchemaComparison.Options;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Due colonne calcolate con formule diverse non sono la stessa colonna. */
class ConfrontoFormuleTest {
    @TempDir
    private Path dir;

    @ParameterizedTest
    @ValueSource(strings = {"h2", "sqlite"})
    void ilConfrontoVedeLaFormulaDiversa(String engine) throws Exception {
        try (DatabaseSession twice = open(engine, "doppio", 2); DatabaseSession same = open(engine, "uguale", 2);
                DatabaseSession triple = open(engine, "triplo", 3)) {
            var ref = new SchemaRef(null, engine.equals("h2") ? "PUBLIC" : null);
            var source = SchemaCompareView.tables(twice.metadata(), ref, true).join();
            assertEquals(List.of(), SchemaComparison.compare(source,
                    SchemaCompareView.tables(same.metadata(), ref, true).join(), Options.DEFAULT).differences());

            var result = SchemaComparison.compare(source,
                    SchemaCompareView.tables(triple.metadata(), ref, true).join(), Options.DEFAULT);
            var table = result.tables().getFirst();
            assertEquals(Change.CHANGED, table.change());
            assertEquals(List.of("totale"), table.items().stream().map(i -> i.name().toLowerCase()).toList());
            assertTrue(table.items().getFirst().source().contains("* 2"), table.toString());
            assertTrue(table.items().getFirst().target().contains("* 3"), table.toString());

            // La formula si cambia a mano: lo script lo dice e non tocca la tabella.
            List<String> script = SchemaComparison.migration(result, new PluginDdlDialect(triple.plugin()),
                    ref.schema(), null, ref.schema(), false);
            assertTrue(!script.isEmpty() && script.stream().allMatch(s -> s.startsWith("--")), script.toString());
        }
    }

    /** «Modifica struttura» non scrive formule su questi motori: la colonna resta come la dà il driver. */
    @ParameterizedTest
    @ValueSource(strings = {"h2", "sqlite"})
    void ilProgettistaVedeLaColonnaComePrima(String engine) throws Exception {
        try (DatabaseSession s = open(engine, "struttura", 2)) {
            var table = new MetaNode(MetaKind.TABLE, engine.equals("h2") ? "PREZZI" : "prezzi", null,
                    engine.equals("h2") ? "PUBLIC" : null, null, null, "", false);
            var read = s.metadata().tableInfo(table).join();
            assertEquals(List.of(read), s.metadata().tablesToEdit(List.of(read)).join());
        }
    }

    private DatabaseSession open(String engine, String name, int factor) throws Exception {
        var profile = new ConnectionProfile(name, name, engine, "", 0, dir.resolve(name).toString(),
                engine.equals("h2") ? "sa" : "", "", Map.of(), Environment.DEV, "", false, true, false, null);
        DatabaseSession s = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(profile, null);
        s.execute("CREATE TABLE prezzi(base INT, totale INT GENERATED ALWAYS AS (base * " + factor + "))",
                ExecutionOptions.DEFAULT.confirm()).join();
        return s;
    }
}
