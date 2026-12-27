package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.nosql.NoSqlConnection;
import deer.client.db.nosql.NoSqlModel;
import deer.client.db.nosql.NoSqlPlugin;
import java.util.List;
import org.junit.jupiter.api.Test;

class NoSqlRegistryTest {

    private record Finto(String id, String displayName) implements NoSqlPlugin {
        @Override
        public int defaultPort() {
            return 1;
        }

        @Override
        public NoSqlModel model() {
            return NoSqlModel.KEY_VALUE;
        }

        @Override
        public String address(ConnectionProfile profile) {
            return "";
        }

        @Override
        public NoSqlConnection open(ConnectionProfile profile, Secret password) {
            throw new UnsupportedOperationException();
        }
    }

    @Test
    void unIdGiàUsatoDaUnPluginSqlODaUnAltroNonSqlSiIgnora() {
        PluginRegistry sql = PluginRegistry.load();
        NoSqlRegistry r = new NoSqlRegistry(List.of(new Finto("zeta", "Zeta"), new Finto("alfa", "Alfa")), sql);
        r.register(new Finto("sqlite", "Finto SQLite"));
        r.register(new Finto("alfa", "Doppione"));
        assertEquals(List.of("Alfa", "Zeta"), r.all().stream().map(NoSqlPlugin::displayName).toList());
        assertTrue(r.handles("zeta"));
        assertFalse(r.handles("sqlite"));
        assertEquals("Alfa", r.byId("alfa").orElseThrow().displayName());
    }
}
