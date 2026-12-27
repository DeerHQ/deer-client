package deer.client.app.anonymize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.anonymize.AnonymizedCopy;
import deer.client.analysis.anonymize.AnonymizedFile;
import deer.client.analysis.anonymize.Anonymizer;
import deer.client.analysis.anonymize.KeySource;
import deer.client.analysis.anonymize.MaskPlan;
import deer.client.analysis.anonymize.SubsetExtractor;
import deer.client.analysis.anonymize.SubsetPlan;
import deer.client.analysis.anonymize.SubsetSpec;
import deer.client.analysis.anonymize.TableId;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Il file di una copia anonimizzata nasce solo con la conferma, ed è quello che la finestra mostra. */
class CopiaInUnFileTest {
    @TempDir
    Path dir;

    private static ConnectionProfile profile(String driver, Path file) {
        return new ConnectionProfile("prova-" + file.getFileName(), "prova", driver, "", 0, file.toString(),
                "", "", Map.of(), Environment.DEV, "", false, true, false);
    }

    private List<String> temporary() throws IOException {
        try (var files = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return files.map(f -> f.getFileName().toString()).filter(n -> n.startsWith("deer-anonima")).sorted()
                    .toList();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"sqlite", "h2"})
    void finoAllaConfermaIlFileNonCeEPoiSiVedeCheContieneDati(String driver) throws Exception {
        PluginRegistry plugins = PluginRegistry.load();
        ConnectionFactory factory = new ConnectionFactory(plugins, new DriverLibrary(dir.resolve("drivers")));
        Path file = plugins.byId(driver).orElseThrow().databaseFile(dir.resolve("nuova cartella/copia.db"));
        assertEquals(driver.equals("h2") ? "copia.db.mv.db" : "copia.db", file.getFileName().toString());
        AnonymizedFile target = new AnonymizedFile(profile(driver, file), file);
        List<String> before = temporary();
        try (DatabaseSession src = factory.open(profile("sqlite", dir.resolve("origine.db")), null)) {
            src.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY, email TEXT)", ExecutionOptions.DEFAULT).join();
            src.execute("INSERT INTO clienti VALUES (1, 'ada@posta.it')", ExecutionOptions.DEFAULT).join();
            SubsetPlan plan = SubsetPlan.build(KeySource.of(src, List.of()),
                    new SubsetSpec(new TableId(null, null, "clienti"), "", 0, false, 0, 0, 0));
            var subset = new SubsetExtractor(src.plugin(), plan).extract(src).join();
            AnonymizedCopy copy = new AnonymizedCopy(subset,
                    MaskPlan.build(subset.plan(), (t, c) -> c.equals("email"), Map.of()));

            AnonymizedFile.Plan first = target.plan(factory, copy);
            assertFalse(first.hadData());
            assertTrue(first.steps().getFirst().create().contains("CREATE TABLE"));
            assertFalse(Files.exists(file.getParent()), "niente sul disco prima della conferma");
            assertEquals(before, temporary(), "la cartella temporanea si toglie");

            try (DatabaseSession dst = target.open(factory); Anonymizer anonymizer = Anonymizer.withRandomSecret()) {
                assertEquals(1, copy.write(dst, copy.prepare(dst, null, null), anonymizer, ExecutionOptions.DEFAULT)
                        .total());
            }
            assertTrue(Files.isRegularFile(file), "il file scritto è quello mostrato");

            AnonymizedFile.Plan second = target.plan(factory, copy);
            assertTrue(second.hadData(), "la conferma avvisa");
            assertEquals("", second.steps().getFirst().create());
        }
    }
}
