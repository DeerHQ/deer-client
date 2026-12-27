package deer.client.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JsonFileStoreTest {

    record Box(List<ConnectionProfile> profiles) {}

    @Test
    void unProfiloSalvatoSiRileggeUguale(@TempDir Path dir) throws Exception {
        var store = new JsonFileStore<>(dir.resolve("sub/connections.json"), Box.class);
        var profile = new ConnectionProfile("id-1", "Negozio", "postgresql", "db.example.com", 5432, "negozio",
                "ada", "", Map.of("sslmode", "require"), Environment.PROD, "Clienti", true, false, true);
        store.write(new Box(List.of(profile)));

        assertEquals(List.of(profile), store.read().orElseThrow().profiles());
        try (var files = Files.list(dir.resolve("sub"))) {
            assertEquals(1, files.count(), "nessun file temporaneo resta indietro");
        }
    }

    @Test
    void ilFileNonContieneMaiUnaPassword(@TempDir Path dir) throws Exception {
        var store = new JsonFileStore<>(dir.resolve("c.json"), Box.class);
        store.write(new Box(List.of(ConnectionProfile.create("x", "sqlite"))));
        assertTrue(!Files.readString(store.file()).toLowerCase().contains("\"password\""));
    }

    @Test
    void ilSegretoNonCompareNelToString() {
        try (Secret s = Secret.of("super-segreta")) {
            assertEquals("Secret[***]", s.toString());
        }
    }
}
