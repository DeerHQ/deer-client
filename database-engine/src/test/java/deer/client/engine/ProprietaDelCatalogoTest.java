package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.ExecutionResult;
import deer.client.drivers.DriverLibrary;
import deer.client.sql.SqlFlavor;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Le proprietà del catalogo di un plugin valgono solo per la connessione del
 * servizio dei metadati, non per quella dell'editor né per la laterale.
 * La proprietà della prova è un'impostazione di H2: lo schema in cui la
 * connessione comincia.
 */
class ProprietaDelCatalogoTest {
    private static final class ConCatalogo implements DatabasePlugin {
        @Override
        public String id() {
            return "h2-catalogo";
        }

        @Override
        public String displayName() {
            return "H2 con proprietà del catalogo";
        }

        @Override
        public int defaultPort() {
            return 0;
        }

        @Override
        public boolean fileBased() {
            return true;
        }

        @Override
        public SqlFlavor flavor() {
            return SqlFlavor.STANDARD;
        }

        @Override
        public DriverSource driverSource() {
            return new DriverSource.Bundled("org.h2.Driver");
        }

        @Override
        public String jdbcUrl(ConnectionProfile profile) {
            return "jdbc:h2:file:" + Path.of(profile.database()).toAbsolutePath();
        }

        @Override
        public Map<String, String> catalogConnectionProperties() {
            return Map.of("SCHEMA", "CATALOGO");
        }
    }

    @Test
    void soloLaConnessioneDeiMetadatiHaLeProprietaDelCatalogo(@TempDir Path dir) throws Exception {
        var profile = new ConnectionProfile("c", "prova", "h2-catalogo", "", 0, dir.resolve("c").toString(), "sa",
                "", Map.of(), Environment.DEV, "", false, true, false);
        var factory = new ConnectionFactory(new PluginRegistry(List.of(new ConCatalogo())),
                new DriverLibrary(dir.resolve("drivers")));
        try (var s = factory.open(profile, null)) {
            // Lo schema deve esistere prima che una connessione chieda di cominciare lì.
            s.execute("CREATE SCHEMA CATALOGO", ExecutionOptions.DEFAULT).join();
            assertEquals("PUBLIC", schema(s));
            assertEquals("CATALOGO", s.metadata().read(c -> c.getSchema()).join());
            assertEquals("PUBLIC", s.withSideConnection(c -> c.getSchema()));
        }
    }

    private static String schema(DatabaseSession s) {
        var rows = (ExecutionResult.Rows) s.execute("SELECT CURRENT_SCHEMA", ExecutionOptions.DEFAULT).join();
        return String.valueOf(rows.rows().getFirst().getFirst());
    }
}
