package deer.client.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProfiloOpzioniTest {

    record Box(List<ConnectionProfile> profiles) {}

    @Test
    void unFileScrittoPrimaDelleOpzioniSiLeggeConIValoriPredefiniti(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("connections.json");
        Files.writeString(file, """
                {"profiles": [{"id": "id-1", "name": "Negozio", "driverId": "postgresql", "host": "db", "port": 5432,
                  "database": "negozio", "user": "ada", "customUrl": "", "properties": {"sslmode": "require"},
                  "environment": "PROD", "folder": "", "readOnly": false, "autoCommit": true,
                  "savePassword": true, "campoTolto": null}]}
                """);
        ConnectionProfile p = new JsonFileStore<>(file, Box.class).read().orElseThrow().profiles().getFirst();
        assertEquals(ConnectionOptions.DEFAULTS, p.options());
        assertFalse(p.options().ssh().enabled());
        assertEquals(IsolationLevel.DEFAULT, p.options().isolation());
        assertEquals(Map.of("sslmode", "require"), p.properties());
    }

    @Test
    void leOpzioniSiSalvanoESiRileggonoUguali(@TempDir Path dir) throws Exception {
        var options = ConnectionOptions.DEFAULTS
                .withSsh(new SshSettings(true, "bastione", 2222, "ada", SshSettings.SshAuth.KEY, "/home/ada/.ssh/id",
                        true))
                .withProxy(new ProxySettings(true, "proxy.local", 1080))
                .withSsl(new SslSettings(SslMode.VERIFY_FULL, "/ca.pem", "/client.pem", "/client.key"))
                .withStartup(List.of("SET search_path = vendite", " "), "", "vendite")
                .withKeepAlive(60, true)
                .withIsolation(IsolationLevel.SERIALIZABLE)
                .withSmartCommit(true)
                .withDriver(List.of("/drivers/a.jar", "/drivers/b.jar"), "com.example.Driver");
        var p = ConnectionProfile.create("Con tutto", "generic").withOptions(options);
        var store = new JsonFileStore<>(dir.resolve("c.json"), Box.class);
        store.write(new Box(List.of(p)));
        var back = store.read().orElseThrow().profiles().getFirst();
        assertEquals(p, back);
        assertEquals(List.of("SET search_path = vendite"), back.options().bootstrapQueries(), "le righe vuote si tolgono");
        String json = Files.readString(store.file()).toLowerCase();
        assertFalse(json.contains("\"password\""), "nessuna password nel file");
        assertFalse(json.contains("passphrase"), "nessuna passphrase nel file");
    }

    @Test
    void ilVecchioCostruttoreDaLeOpzioniPredefinite() {
        var p = new ConnectionProfile("1", "x", "sqlite", "", 0, "a.db", "", "", Map.of(), Environment.DEV, "", false,
                true, false);
        assertEquals(ConnectionOptions.DEFAULTS, p.options());
        assertEquals("ssh:1", p.sshCredentialKey());
        assertTrue(p.withName("y").options() == p.options());
    }

    @Test
    void lIndirizzoDiUnUrlScrittoAManoSiRiscriveVersoIlTunnel() {
        var p = new ConnectionProfile("1", "x", "postgresql", "db.interno", 5432, "negozio", "ada",
                "jdbc:postgresql://db.interno:5432/negozio?ssl=true", Map.of(), Environment.DEV, "", false, true, false);
        var t = p.withEndpoint("127.0.0.1", 40123);
        assertEquals("127.0.0.1", t.host());
        assertEquals(40123, t.port());
        assertEquals("jdbc:postgresql://127.0.0.1:40123/negozio?ssl=true", t.customUrl());
        var oracle = new ConnectionProfile("2", "o", "oracle", "ora", 0, "FREE", "u",
                "jdbc:oracle:thin:@ora:1521/FREE", Map.of(), Environment.DEV, "", false, true, false);
        assertEquals("jdbc:oracle:thin:@127.0.0.1:9/FREE", oracle.withEndpoint("127.0.0.1", 9).customUrl());
    }

    @Test
    void lePorteFuoriIntervalloSiRifiutano() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new SshSettings(true, "h", 70_000, "u", null, "", false));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new ProxySettings(true, "h", -1));
        assertEquals(22, SshSettings.NONE.effectivePort());
        assertEquals(1080, ProxySettings.NONE.effectivePort());
    }
}
