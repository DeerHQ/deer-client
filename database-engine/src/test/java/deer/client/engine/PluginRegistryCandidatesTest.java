package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.sql.SqlFlavor;
import java.util.List;
import org.junit.jupiter.api.Test;

class PluginRegistryCandidatesTest {
    private record Fake(String id, List<String> urlPrefixes, List<String> knownNames) implements DatabasePlugin {
        @Override
        public String displayName() {
            return id;
        }

        @Override
        public int defaultPort() {
            return 1;
        }

        @Override
        public boolean fileBased() {
            return false;
        }

        @Override
        public SqlFlavor flavor() {
            return SqlFlavor.STANDARD;
        }

        @Override
        public DriverSource driverSource() {
            return new DriverSource.Bundled("esempio.Driver");
        }

        @Override
        public String jdbcUrl(ConnectionProfile profile) {
            return "";
        }
    }

    private final Fake alfa = new Fake("alfa", List.of("jdbc:alfa:"), List.of("alfa", "alfaql"));
    private final Fake alfa2 = new Fake("alfa2", List.of("jdbc:alfa:"), List.of("alfa"));
    private final Fake generic = new Fake(PluginRegistry.GENERIC_ID, List.of("jdbc:"), List.of("generic"));
    private final PluginRegistry registry = new PluginRegistry(List.<DatabasePlugin>of(generic, alfa, alfa2));

    @Test
    void piuPluginPerLoStessoUrlSonoTuttiCandidati() {
        assertEquals(List.of(alfa, alfa2), registry.candidatesForUrl("jdbc:ALFA://h/d"));
        assertEquals(List.of(alfa), registry.candidatesForUrl("alfaql://u@h/d"));
        assertEquals(List.of(alfa, alfa2), registry.candidatesForName("ALFA"));
    }

    @Test
    void ilGenericoValeSoloQuandoNessunAltroRiconosceUnUrlJdbc() {
        assertEquals(List.of(generic), registry.candidatesForUrl("jdbc:ignoto://h"));
        assertEquals(List.of(), registry.candidatesForUrl("ignoto://h"));
        assertEquals(List.of(), registry.candidatesForName("generic"));
        assertEquals(List.of(), registry.candidatesForUrl(""));
    }
}
