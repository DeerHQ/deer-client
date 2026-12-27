package deer.client.driver.redis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.nosql.KeyEdit;
import deer.client.db.nosql.KeyType;
import deer.client.db.nosql.KeyValue;
import deer.client.db.nosql.KeyValueStore;
import deer.client.db.nosql.ScanPage;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Su un Redis vero, usa e getta: gira solo con {@code DEER_TEST_REDIS_URL}
 * (per esempio {@code redis://localhost:6379/15}, senza password; la password,
 * se serve, in {@code DEER_TEST_REDIS_PASSWORD}). Scrive solo chiavi con un
 * prefisso casuale e le cancella alla fine.
 */
@EnabledIfEnvironmentVariable(named = "DEER_TEST_REDIS_URL", matches = ".+")
class RedisIntegrationTest {

    @Test
    void scansioneEditorScadenzaEConsoleSuUnServerVero() throws Exception {
        ConnectionProfile profile = RedisPluginTest.profile("", 0, "", System.getenv("DEER_TEST_REDIS_URL"));
        String pw = System.getenv("DEER_TEST_REDIS_PASSWORD");
        String prefix = "deer-test:" + UUID.randomUUID() + ":";
        try (Secret secret = Secret.of(pw == null ? "" : pw);
                KeyValueStore s = (KeyValueStore) new RedisPlugin().open(profile, secret)) {
            assertTrue(s.serverVersion().startsWith("Redis"));
            try {
                for (int i = 0; i < 30; i++) {
                    s.apply(new KeyEdit.SetText(prefix + "s" + i, "v" + i));
                }
                s.apply(new KeyEdit.HashPut(prefix + "h", "f", "v"));
                s.apply(new KeyEdit.ListPush(prefix + "l", "a", false));
                s.apply(new KeyEdit.SetAdd(prefix + "set", "m"));
                s.apply(new KeyEdit.ZAdd(prefix + "z", "m", 2.5));
                s.apply(new KeyEdit.StreamAdd(prefix + "st", Map.of("k", "v")));
                s.apply(new KeyEdit.Expire(prefix + "h", 300));
                Set<String> keys = new HashSet<>();
                String cursor = "";
                ScanPage page;
                do {
                    page = s.scan(prefix + "*", cursor, 10);
                    keys.addAll(page.keys());
                    cursor = page.cursor();
                } while (!page.done());
                assertEquals(35, keys.size());
                assertEquals(KeyType.HASH, s.describe(prefix + "h").type());
                assertTrue(s.describe(prefix + "h").expires());
                assertEquals(Map.of("f", "v"), ((KeyValue.Hash) s.read(prefix + "h", 10)).fields());
                assertEquals(2.5, ((KeyValue.Scored) s.read(prefix + "z", 10)).members().getFirst().score());
                assertEquals(List.of("a"), ((KeyValue.Items) s.read(prefix + "l", 10)).items());
                for (String item : List.of("b", "a", "c")) {
                    s.apply(new KeyEdit.ListPush(prefix + "l", item, false));
                }
                s.apply(new KeyEdit.ListRemove(prefix + "l", 2, "a"));
                assertThrows(deer.client.db.DatabaseException.class,
                        () -> s.apply(new KeyEdit.ListRemove(prefix + "l", 2, "a")));
                assertEquals(List.of("a", "b", "c"), ((KeyValue.Items) s.read(prefix + "l", 10)).items());
                assertEquals(List.of("m"), ((KeyValue.Members) s.read(prefix + "set", 10)).members());
                assertEquals(Map.of("k", "v"), ((KeyValue.Stream) s.read(prefix + "st", 10)).entries().getFirst()
                        .fields());
                // Oltre il limite hash e insieme si leggono con una scansione.
                for (int i = 0; i < 20; i++) {
                    s.apply(new KeyEdit.HashPut(prefix + "h", "f" + i, "v" + i));
                    s.apply(new KeyEdit.SetAdd(prefix + "set", "m" + i));
                }
                assertEquals(5, ((KeyValue.Hash) s.read(prefix + "h", 5)).fields().size());
                assertEquals(21, ((KeyValue.Hash) s.read(prefix + "h", 5)).total());
                assertEquals(5, ((KeyValue.Members) s.read(prefix + "set", 5)).members().size());
                // La console scrive le risposte come redis-cli.
                assertEquals("1) \"m\"\n2) \"2.5\"", s.execute(List.of("ZRANGE", prefix + "z", "0", "-1",
                        "WITHSCORES")).text());
                s.apply(new KeyEdit.HashPut(prefix + "h2", "campo", "valore"));
                assertEquals("1) \"campo\"\n2) \"valore\"", s.execute(List.of("HGETALL", prefix + "h2")).text());
                assertEquals("\"v1\"", s.execute(List.of("GET", prefix + "s1")).text());
            } finally {
                String cursor = "";
                ScanPage page;
                do {
                    page = s.scan(prefix + "*", cursor, 100);
                    for (String k : page.keys()) {
                        s.apply(new KeyEdit.Delete(k));
                    }
                    cursor = page.cursor();
                } while (!page.done());
            }
        }
    }
}
