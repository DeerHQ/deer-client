package deer.client.driver.generic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabaseException;
import deer.client.db.DriverSource;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import deer.client.db.ExecutionResult;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GenericJdbcPluginTest {

    /** Il JAR di H2 del class path dei test, usato come driver «personalizzato». */
    private static String h2Jar() throws Exception {
        return Path.of(org.h2.Driver.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }

    private static ConnectionProfile profile(Path dir, List<String> jars, String driverClass) {
        return new ConnectionProfile("g", "generico", GenericJdbcPlugin.ID, "", 0, "", "sa",
                "jdbc:h2:" + dir.resolve("db").toAbsolutePath(), Map.of(), Environment.DEV, "", false, true, false, ConnectionOptions.DEFAULTS.withDriver(jars, driverClass));
    }

    @Test
    void ilDriverArrivaDaiJarDelProfilo(@TempDir Path dir) throws Exception {
        var p = profile(dir, List.of(h2Jar()), "org.h2.Driver");
        var source = (DriverSource.LocalJars) new GenericJdbcPlugin().driverSource(p);
        assertEquals(List.of(h2Jar()), source.jars());
        assertEquals("org.h2.Driver", source.driverClass());
        assertTrue(new DriverLibrary(dir).isReady(source));
        assertFalse(new DriverLibrary(dir).isReady(new GenericJdbcPlugin().driverSource()));
    }

    @Test
    void ilDriverPersonalizzatoSiCaricaInUnClassLoaderIsolatoESiConnette(@TempDir Path dir) throws Exception {
        var library = new DriverLibrary(dir.resolve("drivers"));
        var p = profile(dir, List.of(h2Jar()), "org.h2.Driver");
        var driver = library.driver(new GenericJdbcPlugin().driverSource(p));
        assertNotSame(org.h2.Driver.class, driver.getClass(), "la classe viene dal class loader del driver");
        assertEquals("driver-custom", driver.getClass().getClassLoader().getName());

        var factory = new ConnectionFactory(PluginRegistry.load(), library);
        try (DatabaseSession s = factory.open(p, null)) {
            var r = (ExecutionResult.Rows) s.execute("SELECT 40 + 2", new ExecutionOptions(100, 100, false)).join();
            assertEquals(42, ((Number) r.rows().getFirst().getFirst()).intValue());
        }
    }

    @Test
    void senzaUrlOSenzaClasseSiSpiegaCheCosaManca(@TempDir Path dir) throws Exception {
        var library = new DriverLibrary(dir);
        assertThrows(DatabaseException.class, () -> library.driver(new DriverSource.LocalJars(List.of(h2Jar()), "")));
        assertThrows(DatabaseException.class,
                () -> library.driver(new DriverSource.LocalJars(List.of(dir.resolve("manca.jar").toString()), "x.Y")));
        // Un JAR su un percorso di rete non si carica nemmeno se c'è: il codice lo deciderebbe il server.
        for (String remote : List.of("\\\\server\\condivisione\\x.jar", "//server/condivisione/x.jar",
                "http://esempio.invalid/x.jar", "file://server/x.jar")) {
            DatabaseException e = assertThrows(DatabaseException.class,
                    () -> library.driver(new DriverSource.LocalJars(List.of(remote), "org.h2.Driver")), remote);
            org.junit.jupiter.api.Assertions.assertTrue(e.getMessage().contains("percorso di rete"), e.getMessage());
        }
        var noUrl = new ConnectionProfile("g", "g", GenericJdbcPlugin.ID, "", 0, "", "", "", Map.of(),
                Environment.DEV, "", false, true, false);
        assertThrows(IllegalArgumentException.class, () -> new GenericJdbcPlugin().jdbcUrl(noUrl));
    }

    @Test
    void unPercorsoCheIlSistemaNonAccettaSiSpiegaSenzaEccezioniGrezze(@TempDir Path dir) {
        // Il carattere NUL non è ammesso in un percorso su nessun sistema; su Windows
        // non lo sono nemmeno «:» e «?», e Path.of lancia InvalidPathException.
        String invalid = "driver\0.jar";
        try (var library = new DriverLibrary(dir)) {
            var source = new DriverSource.LocalJars(List.of(invalid), "org.h2.Driver");
            assertFalse(library.isReady(source));
            DatabaseException e = assertThrows(DatabaseException.class, () -> library.driver(source));
            assertTrue(e.getMessage().contains("Percorso del driver non valido"), e.getMessage());
        }
    }

    @Test
    void ilLetteraleStringaRaddoppiaSoloLApice() {
        var plugin = new GenericJdbcPlugin();
        org.junit.jupiter.api.Assertions.assertEquals("'O''Hara'", plugin.stringLiteral("O'Hara"));
        // In questo motore la barra rovesciata è un carattere qualunque: raddoppiarla cambierebbe il valore.
        org.junit.jupiter.api.Assertions.assertEquals("'x\\'' OR 1=1 -- '", plugin.stringLiteral("x\\' OR 1=1 -- "));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> plugin.stringLiteral("a\0b"));
    }

    @Test
    void ilGenericoSiRiconosceSoloDalNomeDiDbeaver() {
        var plugin = new GenericJdbcPlugin();
        assertEquals(List.of("generic"), plugin.knownNames());
        assertFalse(plugin.acceptsUrl("jdbc:qualunque://h/db"));
        assertTrue(plugin.discoveryPorts().isEmpty());
    }
}
