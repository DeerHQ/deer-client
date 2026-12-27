package deer.client.driver.redis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.nosql.CommandRisk;
import deer.client.db.nosql.KeyEdit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RedisDialectTest {
    private final RedisDialect d = new RedisDialect();

    private CommandRisk risk(String line) {
        return d.classify(d.tokenize(line));
    }

    @Test
    void iComandiCheLeggonoSiEseguonoSubito() {
        for (String c : List.of("GET a", "hgetall h", "SCAN 0 MATCH * COUNT 10", "TTL k", "INFO", "CLIENT LIST",
                "ACL WHOAMI", "XRANGE s - + COUNT 10", "MEMORY USAGE k", "SORT l LIMIT 0 5")) {
            assertEquals(CommandRisk.READ, risk(c), c);
        }
    }

    @Test
    void iComandiCheScrivonoEQuelliSconosciutiChiedonoConferma() {
        for (String c : List.of("SET a b", "DEL a", "HSET h f v", "EXPIRE k 10", "INCR n", "COMANDOINVENTATO x",
                "SORT l STORE dest", "CLIENT SETNAME x", "SCRIPT LOAD x")) {
            assertEquals(CommandRisk.WRITE, risk(c), c);
        }
    }

    @Test
    void iComandiPericolosiChiedonoDueConferme() {
        for (String c : List.of("FLUSHALL", "flushdb ASYNC", "CONFIG GET *", "CONFIG SET maxmemory 1", "SHUTDOWN",
                "KEYS *", "DEBUG SLEEP 1", "CLIENT KILL ID 3", "ACL DELUSER x", "SCRIPT FLUSH", "EVAL x 0",
                "REPLICAOF host 1", "FUNCTION FLUSH", "CLUSTER RESET", "SWAPDB 0 1")) {
            assertEquals(CommandRisk.DANGEROUS, risk(c), c);
        }
    }

    @Test
    void laConsoleNonEsegueComandiConPasswordOCheCambianoLaConnessione() {
        for (String c : List.of("AUTH x", "auth user pass", "CONFIG SET requirepass x", "ACL SETUSER u on >p",
                "SELECT 1", "MULTI", "SUBSCRIBE c", "MONITOR", "BLPOP l 0", "XREAD BLOCK 0 STREAMS s $")) {
            assertTrue(d.unsupported(d.tokenize(c)).isPresent(), c);
        }
        assertTrue(d.unsupported(d.tokenize("XREAD COUNT 1 STREAMS s 0")).isEmpty());
    }

    @Test
    void ogniModificaDiventaIlSuoComando() {
        assertEquals(List.of("SET", "k", "v", "KEEPTTL"), d.render(new KeyEdit.SetText("k", "v")));
        assertEquals(List.of("ZADD", "z", "1.5", "m"), d.render(new KeyEdit.ZAdd("z", "m", 1.5)));
        assertEquals(List.of("ZADD", "z", "100", "m"), d.render(new KeyEdit.ZAdd("z", "m", 100)));
        assertEquals(List.of("ZADD", "z", "+inf", "m"), d.render(new KeyEdit.ZAdd("z", "m",
                Double.POSITIVE_INFINITY)));
        assertEquals(List.of("XADD", "s", "*", "a", "1"), d.render(new KeyEdit.StreamAdd("s", Map.of("a", "1"))));
        assertEquals(List.of("PERSIST", "k"), d.render(new KeyEdit.Expire("k", -1)));
        assertEquals(List.of("EXPIRE", "k", "30"), d.render(new KeyEdit.Expire("k", 30)));
        assertEquals(List.of("RENAMENX", "a", "b"), d.render(new KeyEdit.Rename("a", "b")));
        assertEquals("WATCH l\nMULTI\nLSET l 2 deer:removed:…\nLREM l 1 deer:removed:…\nEXEC",
                d.preview(new KeyEdit.ListRemove("l", 2, "x")));
        assertThrows(IllegalArgumentException.class, () -> d.render(new KeyEdit.StreamAdd("s", Map.of())));
        assertThrows(IllegalArgumentException.class, () -> d.render(new KeyEdit.ZAdd("z", "m", Double.NaN)));
    }

    @Test
    void unaRigaSiDivideERiscriveConLeVirgolette() {
        List<String> args = d.tokenize("SET \"chiave con spazi\" 'a b' \"riga\\nnuova\" x\\y");
        assertEquals(List.of("SET", "chiave con spazi", "a b", "riga\nnuova", "x\\y"), args);
        assertEquals("SET \"chiave con spazi\" \"a b\" \"riga\\nnuova\" \"x\\\\y\"", d.display(args));
        assertEquals(args, d.tokenize(d.display(args)));
        assertEquals(List.of("GET", ""), d.tokenize("GET \"\""));
        assertThrows(IllegalArgumentException.class, () -> d.tokenize("GET \"aperta"));
    }
}
