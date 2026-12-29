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
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import redis.clients.jedis.CommandArguments;
import redis.clients.jedis.Connection;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.Protocol;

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

    @Test
    void distingueINomiBinariDaiNomiTestuali() throws Exception {
        ConnectionProfile profile = RedisPluginTest.profile("", 0, "", System.getenv("DEER_TEST_REDIS_URL"));
        RedisPlugin.Target target = RedisPlugin.target(profile);
        String pw = System.getenv("DEER_TEST_REDIS_PASSWORD");
        String key = "deer-test:" + UUID.randomUUID();
        byte[] binaryField = {(byte) 0xff};
        String textField = "\ufffd";
        String keyPrefix = key + ":k:";
        String textKey = keyPrefix + textField;
        byte[] prefix = keyPrefix.getBytes(StandardCharsets.UTF_8);
        byte[] binaryKey = Arrays.copyOf(prefix, prefix.length + 1);
        binaryKey[prefix.length] = binaryField[0];
        try (Secret secret = Secret.of(pw == null ? "" : pw);
                Connection raw = new Connection(new HostAndPort(target.host(), target.port()),
                        RedisPlugin.config(target, secret, 5_000));
                KeyValueStore store = (KeyValueStore) new RedisPlugin().open(profile, secret)) {
            try {
                store.apply(new KeyEdit.HashPut(key, textField, "testuale"));
                raw.executeCommand(new CommandArguments(Protocol.Command.HSET).add(key).add(binaryField).add("binario"));
                KeyValue.Hash hash = (KeyValue.Hash) store.read(key, 10);
                assertEquals(2, hash.total());
                assertEquals("testuale", hash.fields().get(textField));
                assertEquals(Map.of("ff", "binario"), hash.binaryFields());
                assertTrue(hash.lossy().isEmpty());

                store.apply(new KeyEdit.SetText(textKey, "testuale"));
                raw.executeCommand(new CommandArguments(Protocol.Command.SET).add(binaryKey).add("binario"));
                Set<String> textKeys = new HashSet<>();
                Set<String> binaryKeys = new HashSet<>();
                String cursor = "";
                ScanPage page;
                do {
                    page = store.scan(keyPrefix + "*", cursor, 100);
                    textKeys.addAll(page.keys());
                    binaryKeys.addAll(page.binaryKeys());
                    cursor = page.cursor();
                } while (!page.done());
                assertEquals(Set.of(textKey), textKeys);
                assertEquals(Set.of(HexFormat.of().formatHex(binaryKey)), binaryKeys);

                store.apply(new KeyEdit.HashRemove(key, textField));
                KeyValue.Hash remaining = (KeyValue.Hash) store.read(key, 10);
                assertTrue(remaining.fields().isEmpty());
                assertEquals(Map.of("ff", "binario"), remaining.binaryFields());
            } finally {
                store.apply(new KeyEdit.Delete(key));
                store.apply(new KeyEdit.Delete(textKey));
                raw.executeCommand(new CommandArguments(Protocol.Command.DEL).add(binaryKey));
            }
        }
    }

    /** Un campo con byte non testuali si riconosce, letto intero o a scansione. */
    @Test
    void unCampoHashBinarioSiRiconosceSuUnServerVero() throws Exception {
        ConnectionProfile profile = RedisPluginTest.profile("", 0, "", System.getenv("DEER_TEST_REDIS_URL"));
        RedisPlugin.Target target = RedisPlugin.target(profile);
        String pw = System.getenv("DEER_TEST_REDIS_PASSWORD");
        String key = "deer-test:" + UUID.randomUUID();
        try (Secret secret = Secret.of(pw == null ? "" : pw);
                Connection raw = new Connection(new HostAndPort(target.host(), target.port()),
                        RedisPlugin.config(target, secret, 5_000));
                KeyValueStore s = (KeyValueStore) new RedisPlugin().open(profile, secret)) {
            try {
                raw.executeCommand(new CommandArguments(Protocol.Command.HSET).add(key).add("foto")
                        .add(new byte[] {65, (byte) 0xff, 66}));
                s.apply(new KeyEdit.HashPut(key, "nome", "Zoë"));
                KeyValue.Hash h = (KeyValue.Hash) s.read(key, 100);
                assertEquals(Set.of("foto"), h.lossy());
                assertEquals("Zoë", h.fields().get("nome"));
                s.apply(new KeyEdit.HashPut(key, "altro", "x"));
                KeyValue.Hash scanned = (KeyValue.Hash) s.read(key, 2);
                assertEquals(scanned.fields().containsKey("foto"), scanned.lossy().contains("foto"));
            } finally {
                s.apply(new KeyEdit.Delete(key));
            }
        }
    }
}
