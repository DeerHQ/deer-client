package deer.client.driver.redis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.DatabaseException;
import deer.client.db.nosql.ConsoleReply;
import deer.client.db.nosql.KeyEdit;
import deer.client.db.nosql.KeyInfo;
import deer.client.db.nosql.KeyType;
import deer.client.db.nosql.KeyValue;
import deer.client.db.nosql.NoSqlReadOnlyException;
import deer.client.db.nosql.ScanPage;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RedisStoreTest {

    private static RedisStore store(FakeRedis fake, boolean readOnly) throws DatabaseException {
        RedisStore s = new RedisStore(fake, readOnly);
        for (int i = 0; i < 25; i++) {
            fake.call(List.of("SET", "user:" + i, "u" + i));
        }
        fake.call(List.of("SET", "config", "x"));
        fake.log.clear();
        return s;
    }

    @Test
    void leChiaviSiElencanoConScanAPagineEMaiConKeys() throws DatabaseException {
        FakeRedis fake = new FakeRedis();
        RedisStore s = store(fake, false);
        Set<String> found = new LinkedHashSet<>();
        String cursor = "";
        int pages = 0;
        ScanPage page;
        do {
            page = s.scan("user:*", cursor, 10);
            found.addAll(page.keys());
            cursor = page.cursor();
            pages++;
        } while (!page.done());
        assertEquals(25, found.size());
        assertTrue(pages >= 3, "più pagine con COUNT 10");
        assertTrue(fake.log.stream().allMatch(c -> c.getFirst().equals("SCAN")));
        assertTrue(fake.log.stream().noneMatch(c -> c.getFirst().equalsIgnoreCase("KEYS")));
        assertEquals(List.of("SCAN", "0", "MATCH", "user:*", "COUNT", "10"), fake.log.getFirst());
        assertEquals(26, s.size());
    }

    @Test
    void ogniTipoSiDescriveESiLegge() throws DatabaseException {
        FakeRedis fake = new FakeRedis();
        RedisStore s = store(fake, false);
        s.apply(new KeyEdit.HashPut("h", "nome", "Ada"));
        s.apply(new KeyEdit.HashPut("h", "anno", "1815"));
        s.apply(new KeyEdit.ListPush("l", "b", false));
        s.apply(new KeyEdit.ListPush("l", "a", true));
        s.apply(new KeyEdit.SetAdd("s", "y"));
        s.apply(new KeyEdit.SetAdd("s", "x"));
        s.apply(new KeyEdit.ZAdd("z", "secondo", 2));
        s.apply(new KeyEdit.ZAdd("z", "primo", 1.5));
        s.apply(new KeyEdit.StreamAdd("st", Map.of("evento", "login")));

        KeyInfo info = s.describe("h");
        assertEquals(KeyType.HASH, info.type());
        assertEquals(2, info.length());
        assertEquals(-1, info.ttlMillis());
        assertEquals(Map.of("nome", "Ada", "anno", "1815"), ((KeyValue.Hash) s.read("h", 100)).fields());
        assertEquals(List.of("a", "b"), ((KeyValue.Items) s.read("l", 100)).items());
        assertEquals(List.of("x", "y"), ((KeyValue.Members) s.read("s", 100)).members());
        KeyValue.Scored z = (KeyValue.Scored) s.read("z", 100);
        assertEquals("primo", z.members().getFirst().member());
        assertEquals(1.5, z.members().getFirst().score());
        KeyValue.Stream st = (KeyValue.Stream) s.read("st", 100);
        assertEquals(Map.of("evento", "login"), st.entries().getFirst().fields());
        assertEquals("u3", ((KeyValue.Text) s.read("user:3", 10)).value());
        assertEquals(KeyType.NONE, s.describe("manca").type());
        assertThrows(DatabaseException.class, () -> s.read("manca", 10));
    }

    @Test
    void unValoreGrandeSiLeggeFinoAlLimiteMaIlTotaleÈQuelloVero() throws DatabaseException {
        FakeRedis fake = new FakeRedis();
        RedisStore s = store(fake, false);
        for (int i = 0; i < 50; i++) {
            s.apply(new KeyEdit.ListPush("lunga", "v" + i, false));
        }
        KeyValue.Items items = (KeyValue.Items) s.read("lunga", 10);
        assertEquals(10, items.items().size());
        assertEquals(50, items.total());
        assertTrue(fake.log.contains(List.of("LRANGE", "lunga", "0", "9")));
    }

    @Test
    void scadenzaRinominaECancellazione() throws DatabaseException {
        FakeRedis fake = new FakeRedis();
        RedisStore s = store(fake, false);
        s.apply(new KeyEdit.Expire("config", 60));
        assertEquals(60_000, s.describe("config").ttlMillis());
        s.apply(new KeyEdit.SetText("config", "y"));
        assertTrue(s.describe("config").expires(), "SET con KEEPTTL non toglie la scadenza");
        s.apply(new KeyEdit.Expire("config", -1));
        assertFalse(s.describe("config").expires());
        DatabaseException e = assertThrows(DatabaseException.class,
                () -> s.apply(new KeyEdit.Rename("config", "user:1")));
        assertTrue(e.getMessage().contains("esiste già"));
        s.apply(new KeyEdit.Rename("config", "config2"));
        s.apply(new KeyEdit.Delete("config2"));
        assertEquals(KeyType.NONE, s.describe("config2").type());
    }

    @Test
    void bloccaLeScrittureGiaPreparateAncheDopoLaConnessione() throws DatabaseException {
        FakeRedis fake = new FakeRedis();
        RedisStore s = store(fake, false);
        KeyEdit edit = new KeyEdit.SetText("config", "z");
        boolean before = deer.client.core.ReadOnlyMode.isOn();
        try {
            deer.client.core.ReadOnlyMode.set(true);
            assertThrows(NoSqlReadOnlyException.class, () -> s.apply(edit));
            assertThrows(NoSqlReadOnlyException.class, () -> s.execute(List.of("FLUSHDB")));
            assertTrue(fake.log.isEmpty());
            assertEquals("\"x\"", s.execute(List.of("GET", "config")).text());
        } finally {
            deer.client.core.ReadOnlyMode.set(before);
        }
    }

    @Test
    void inSolaLetturaLeModificheELaConsoleCheScriveSiRifiutanoSenzaArrivareAlServer() throws DatabaseException {
        FakeRedis fake = new FakeRedis();
        RedisStore s = store(fake, true);
        assertThrows(NoSqlReadOnlyException.class, () -> s.apply(new KeyEdit.SetText("config", "z")));
        assertThrows(NoSqlReadOnlyException.class, () -> s.execute(List.of("FLUSHDB")));
        assertThrows(NoSqlReadOnlyException.class, () -> s.execute(List.of("SET", "a", "b")));
        assertTrue(fake.log.isEmpty(), "niente è arrivato al server: " + fake.log);
        assertEquals("\"x\"", s.execute(List.of("GET", "config")).text());
    }

    @Test
    void ilRifiutoInSolaLetturaNonRipeteLePassword() throws DatabaseException {
        RedisStore s = store(new FakeRedis(), true);
        assertEquals("Connessione in sola lettura: «CONFIG SET masterauth ••• maxmemory 1gb» non si esegue",
                assertThrows(NoSqlReadOnlyException.class, () -> s.execute(List.of("CONFIG", "SET", "masterauth",
                        "segreto", "maxmemory", "1gb"))).getMessage());
        assertEquals("Connessione in sola lettura: «MIGRATE h 6379 k 0 100 AUTH2 ada •••» non si esegue",
                assertThrows(NoSqlReadOnlyException.class, () -> s.execute(List.of("MIGRATE", "h", "6379", "k", "0",
                        "100", "AUTH2", "ada", "segreto"))).getMessage());
        assertEquals("Connessione in sola lettura: «SET auth valore» non si esegue",
                assertThrows(NoSqlReadOnlyException.class, () -> s.execute(List.of("SET", "auth", "valore")))
                        .getMessage());
    }

    @Test
    void laConsoleScriveLeRisposteComeRedisCliERifiutaIComandiConPassword() throws DatabaseException {
        FakeRedis fake = new FakeRedis();
        RedisStore s = store(fake, false);
        assertEquals("(integer) 26", s.execute(List.of("DBSIZE")).text());
        ConsoleReply err = s.execute(List.of("NONESISTE"));
        assertTrue(err.error());
        assertTrue(err.text().startsWith("(error) ERR unknown command"));
        ConsoleReply auth = s.execute(List.of("AUTH", "segreto"));
        assertTrue(auth.error());
        assertTrue(fake.log.stream().noneMatch(c -> c.getFirst().equals("AUTH")));
        assertTrue(s.execute(List.of("SELECT", "2")).error());
        List<Object> nested = new ArrayList<>(List.of("a", 3L));
        nested.add(null);
        nested.add(List.of("x", "y"));
        assertEquals("1) \"a\"\n2) (integer) 3\n3) (nil)\n4) 1) \"x\"\n   2) \"y\"", RedisStore.format(nested, ""));
        assertEquals("(empty array)", RedisStore.format(List.of(), ""));
    }

    @Test
    void unTipoDiUnModuloSiMostraSoloPerNome() throws DatabaseException {
        FakeRedis fake = new FakeRedis();
        RedisStore s = store(fake, false);
        fake.data.put("doc", new Object());
        KeyInfo info = s.describe("doc");
        assertEquals(KeyType.OTHER, info.type());
        assertEquals("ReJSON-RL", info.typeName());
        assertInstanceOf(KeyValue.Unsupported.class, s.read("doc", 10));
    }

    @Test
    void laVersioneVieneDaInfoEChiudereChiudeLaConnessione() throws DatabaseException {
        FakeRedis fake = new FakeRedis();
        RedisStore s = new RedisStore(fake, false);
        assertEquals("Redis 7.4.0", s.serverVersion());
        s.close();
        assertTrue(fake.closed);
    }

    @Test
    void distingueUtf8ValidoDaiByteSostituitiNellaDecodifica() throws Exception {
        assertFalse(RedisStore.stringValue(new byte[] { 0, (byte) 255 }).lossless());
        String valid = "è\n\ufffd";
        assertTrue(RedisStore.stringValue(valid.getBytes(java.nio.charset.StandardCharsets.UTF_8)).lossless());
    }

    @Test
    void unCampoHashConByteNonTestualiSiSegnala() throws DatabaseException {
        byte[] photo = {65, (byte) 0xff, 66};
        List<Object> reply = List.of("nome".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                "Ada\n\ufffd".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                "foto".getBytes(java.nio.charset.StandardCharsets.UTF_8), photo,
                new byte[] {(byte) 0xfe}, "x".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        for (long total : List.of(3L, 5_000L)) {
            RedisStore s = new RedisStore(new RedisTransport() {
                @Override
                public Object call(List<String> command) {
                    return command.getFirst().equals("TYPE") ? "hash" : total;
                }

                @Override
                public Object bytes(List<String> command) {
                    return command.getFirst().equals("HGETALL") ? reply
                            : List.of("0".getBytes(java.nio.charset.StandardCharsets.UTF_8), reply);
                }

                @Override
                public void close() {
                }
            }, false);
            KeyValue.Hash h = (KeyValue.Hash) s.read("immagine", 100);
            assertEquals(Set.of("foto"), h.lossy());
            assertEquals("Ada\n\ufffd", h.fields().get("nome"));
            assertEquals(Map.of("fe", "x"), h.binaryFields());
            assertEquals(2, h.fields().size());
        }
    }

    @Test
    void daUnaListaSiToglieLaPosizioneSceltaENienteSeIntantoCambia() throws DatabaseException {
        FakeRedis fake = new FakeRedis();
        RedisStore s = store(fake, false);
        List<String> list = new java.util.ArrayList<>(List.of("A", "B", "A", "C"));
        fake.data.put("prova_lista", list);

        s.apply(new KeyEdit.ListRemove("prova_lista", 2, "A"));
        assertEquals(List.of("A", "B", "C"), list);
        assertTrue(fake.log.stream().noneMatch(c -> c.getFirst().equals("EVAL") || c.getFirst().equals("LPOS")));

        // La voce vista non è più lì.
        assertThrows(DatabaseException.class, () -> s.apply(new KeyEdit.ListRemove("prova_lista", 2, "A")));
        assertEquals("UNWATCH", fake.log.getLast().getFirst());

        // Un altro client cambia la lista tra il controllo e EXEC.
        fake.beforeExec = () -> list.addFirst("Z");
        assertThrows(DatabaseException.class, () -> s.apply(new KeyEdit.ListRemove("prova_lista", 1, "B")));
        assertEquals(List.of("Z", "A", "B", "C"), list);
    }
}
