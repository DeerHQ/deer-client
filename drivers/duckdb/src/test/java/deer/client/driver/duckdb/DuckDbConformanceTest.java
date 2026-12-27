package deer.client.driver.duckdb;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.testing.PluginConformanceTest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;

/**
 * La batteria comune dei plugin su un database DuckDB vero, in un file
 * temporaneo. Il driver arriva come in produzione: il jar di Maven Central
 * (dipendenza dei test) si copia nella libreria dei driver, che ne verifica lo
 * SHA-256 scritto nel plugin e lo carica in un class loader isolato.
 */
class DuckDbConformanceTest extends PluginConformanceTest {
    @Override
    protected java.util.List<String> richIndexes() {
        return java.util.List.of("CREATE INDEX \"minuscole\" ON \"indici\" (lower(\"zona\"), \"nota\")");
    }


    /**
     * Una libreria sola per tutti i test, in una cartella che dura quanto la
     * JVM: il class loader del driver tiene aperto il jar, e su Windows un
     * jar aperto non si cancella con la cartella temporanea di un test.
     */
    private static DriverLibrary shared;

    /** Il jar di DuckDB nella libreria dei driver, come dopo un download accettato. */
    static synchronized DriverLibrary library(Path ignored) throws Exception {
        if (shared != null) {
            return shared;
        }
        Path dir = Files.createTempDirectory("deer-client-duckdb");
        dir.toFile().deleteOnExit();
        DriverLibrary library = new DriverLibrary(dir.resolve("drivers"));
        Path jar = Path.of(Class.forName("org.duckdb.DuckDBDriver", false, DuckDbConformanceTest.class
                .getClassLoader()).getProtectionDomain().getCodeSource().getLocation().toURI());
        Path target = library.jarOf(DuckDbPlugin.DUCKDB);
        Files.createDirectories(target.getParent());
        if (!Files.exists(target)) {
            Files.copy(jar, target);
        }
        shared = library;
        return library;
    }

    /** Vero se il jar di DuckDB ha la libreria nativa per la macchina dei test. */
    static boolean nativeHere() {
        return DuckDbPlugin.nativeAvailable(System.getProperty("os.name"), System.getProperty("os.arch"));
    }

    @BeforeEach
    void soloDoveDuckDbHaLaLibreriaNativa() {
        assumeTrue(nativeHere(), "DuckDB non ha la libreria nativa per questa piattaforma");
    }

    @Override
    protected DriverLibrary drivers(Path dir) throws Exception {
        return library(dir);
    }

    @Override
    protected ConnectionProfile profile(Path dir) {
        return new ConnectionProfile("duck", "prova", "duckdb", "", 0, dir.resolve("prova.duckdb").toString(), "", "",
                Map.of(), Environment.DEV, "", false, true, false);
    }

    @Override
    protected String schema() {
        return "main";
    }
}
