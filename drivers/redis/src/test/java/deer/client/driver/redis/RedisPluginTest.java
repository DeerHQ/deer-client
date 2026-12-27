package deer.client.driver.redis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.SslMode;
import deer.client.core.SslSettings;
import deer.client.db.DatabaseException;
import deer.client.db.nosql.NoSqlModel;
import deer.client.db.nosql.NoSqlPlugin;
import java.util.Map;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;
import redis.clients.jedis.RedisProtocol;

class RedisPluginTest {

    static ConnectionProfile profile(String host, int port, String db, String url) {
        return new ConnectionProfile("id", "Redis", "redis", host, port, db, "", url, Map.of(), Environment.DEV, "",
                false, true, false);
    }

    @Test
    void ilPluginSiTrovaConServiceLoader() {
        NoSqlPlugin p = ServiceLoader.load(NoSqlPlugin.class).stream().map(ServiceLoader.Provider::get)
                .filter(x -> x.id().equals("redis")).findFirst().orElseThrow();
        assertEquals(NoSqlModel.KEY_VALUE, p.model());
        assertEquals(6379, p.defaultPort());
    }

    @Test
    void lIndirizzoVieneDaiCampiODallUrlSenzaPassword() throws DatabaseException {
        RedisPlugin p = new RedisPlugin();
        assertEquals("redis://localhost:6379/0", p.address(profile("", 0, "", "")));
        assertEquals("redis://cache:6380/3", p.address(profile("cache", 6380, "3", "")));
        RedisPlugin.Target t = RedisPlugin.target(profile("", 0, "", "rediss://app@cache.example:6390/5"));
        assertEquals(new RedisPlugin.Target("cache.example", 6390, 5, true, "app"), t);
        DatabaseException e = assertThrows(DatabaseException.class,
                () -> RedisPlugin.target(profile("", 0, "", "redis://app:segreto@cache:6379/0")));
        assertTrue(e.getMessage().contains("password"));
        assertTrue(!e.getMessage().contains("segreto"));
        assertThrows(DatabaseException.class, () -> RedisPlugin.target(profile("", 0, "uno", "")));
        assertThrows(DatabaseException.class, () -> RedisPlugin.target(profile("", 0, "", "http://x")));
    }

    @Test
    void ilProtocolloÈRESP2ComeLeRisposteCheIlDriverLegge() throws DatabaseException {
        assertEquals(RedisProtocol.RESP2, RedisPlugin.config(RedisPlugin.target(profile("", 0, "", "")), null, 1000)
                .getRedisProtocol());
    }

    @Test
    void unIndirizzoScrittoMaleNonRipeteLaPasswordNemmenoNellaCausa() {
        DatabaseException e = assertThrows(DatabaseException.class,
                () -> RedisPlugin.target(profile("", 0, "", "redis://app:segre to@cache:6379/0")));
        assertEquals("Indirizzo Redis non valido: errore al carattere 18", e.getMessage());
        assertNull(e.getCause(), "il messaggio di Java riporta l'indirizzo intero");
    }

    @Test
    void conLaModalitàSslLaConnessioneÈCifrata() throws DatabaseException {
        ConnectionProfile p = profile("cache", 0, "0", "").withOptions(ConnectionOptions.DEFAULTS.withSsl(
                new SslSettings(SslMode.REQUIRE, "", "", "")));
        assertTrue(RedisPlugin.target(p).tls());
        assertEquals("rediss://cache:6379/0", new RedisPlugin().address(p));
    }
}
