package deer.client.driver.mongodb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mongodb.MongoClientSettings;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.core.SslMode;
import deer.client.core.SslSettings;
import deer.client.db.DatabaseException;
import deer.client.db.nosql.NoSqlModel;
import deer.client.db.nosql.NoSqlPlugin;
import java.util.Map;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;

class MongoPluginTest {

    static ConnectionProfile profile(String host, String db, String user, String url, Map<String, String> props) {
        return new ConnectionProfile("id", "Mongo", "mongodb", host, 0, db, user, url, props, Environment.DEV, "",
                false, true, false);
    }

    @Test
    void ilPluginSiTrovaConServiceLoader() {
        NoSqlPlugin p = ServiceLoader.load(NoSqlPlugin.class).stream().map(ServiceLoader.Provider::get)
                .filter(x -> x.id().equals("mongodb")).findFirst().orElseThrow();
        assertEquals(NoSqlModel.DOCUMENTS, p.model());
        assertEquals(27017, p.defaultPort());
    }

    @Test
    void credenzialiDalProfiloEMaiNellIndirizzo() throws DatabaseException {
        try (Secret pw = Secret.of("segreto")) {
            MongoClientSettings s = MongoPlugin.settings(profile("db.example", "app", "ada", "",
                    Map.of("authSource", "admin", "replicaSet", "rs0")), pw);
            assertEquals("ada", s.getCredential().getUserName());
            assertEquals("admin", s.getCredential().getSource());
            assertEquals("rs0", s.getClusterSettings().getRequiredReplicaSetName());
            assertEquals("db.example", s.getClusterSettings().getHosts().getFirst().getHost());
            assertFalse(s.toString().contains("segreto"));
            DatabaseException e = assertThrows(DatabaseException.class, () -> MongoPlugin.settings(
                    profile("", "", "", "mongodb://ada:segreto@db.example/app", Map.of()), pw));
            assertTrue(e.getMessage().contains("password"));
            assertFalse(e.getMessage().contains("segreto"));
        }
        assertEquals("mongodb://localhost:27017/app", new MongoPlugin().address(profile("", "app", "", "", Map.of())));
        assertEquals("app", MongoPlugin.database(profile("", "", "", "mongodb://h1,h2/app?replicaSet=rs", Map.of())));
    }

    @Test
    void unIndirizzoScrittoMaleNonRipeteLaPassword() {
        DatabaseException e = assertThrows(DatabaseException.class, () -> MongoPlugin.settings(
                profile("", "", "", "mongodb://ada:segre@to:x@db.example/app", Map.of()), null));
        assertEquals("Indirizzo MongoDB non valido", e.getMessage());
        assertNull(e.getCause(), "il messaggio del driver può riportare un pezzo dell'indirizzo");
        DatabaseException plain = assertThrows(DatabaseException.class, () -> MongoPlugin.settings(
                profile("", "", "", "http://db.example", Map.of()), null));
        assertTrue(plain.getMessage().startsWith("Indirizzo MongoDB non valido: "), plain.getMessage());
    }

    @Test
    void tlsDalleImpostazioniSslDelProfilo() throws DatabaseException {
        ConnectionProfile p = profile("db.example", "", "", "", Map.of()).withOptions(
                ConnectionOptions.DEFAULTS.withSsl(new SslSettings(SslMode.REQUIRE, "", "", "")));
        MongoClientSettings s = MongoPlugin.settings(p, null);
        assertTrue(s.getSslSettings().isEnabled());
        assertTrue(s.getSslSettings().isInvalidHostNameAllowed());
        ConnectionProfile full = p.withOptions(ConnectionOptions.DEFAULTS.withSsl(
                new SslSettings(SslMode.VERIFY_FULL, "", "", "")));
        assertFalse(MongoPlugin.settings(full, null).getSslSettings().isInvalidHostNameAllowed());
        assertFalse(MongoPlugin.settings(profile("", "", "", "", Map.of()), null).getSslSettings().isEnabled());
        ConnectionProfile missingCa = p.withOptions(ConnectionOptions.DEFAULTS.withSsl(
                new SslSettings(SslMode.VERIFY_CA, "/non/esiste.pem", "", "")));
        assertThrows(DatabaseException.class, () -> MongoPlugin.settings(missingCa, null));
    }
}
