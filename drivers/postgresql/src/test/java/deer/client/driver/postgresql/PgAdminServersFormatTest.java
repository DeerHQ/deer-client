package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.Explanation;
import deer.client.core.SshSettings;
import java.io.IOException;
import org.junit.jupiter.api.Test;

/** L'esportazione dei server di pgAdmin 4: vecchio e nuovo formato, tunnel, voci sbagliate e file ostili. */
class PgAdminServersFormatTest {
    private final PgAdminServersFormat format = new PgAdminServersFormat("postgresql");

    @Test
    void unServerDiPgAdmin6DiventaUnaConnessioneSenzaPassword() throws IOException {
        String json = """
                {"Servers": {"1": {"Name": "Produzione", "Group": "Clienti", "Host": "db.example.com",
                  "Port": 5433, "MaintenanceDB": "postgres", "Username": "ada", "SSLMode": "verify-full",
                  "SSLRootCert": "/certs/ca.pem", "PassFile": "/home/x/.pgpass", "Timeout": 10,
                  "UseSSHTunnel": 1, "TunnelHost": "bastion.example.com", "TunnelPort": "2222",
                  "TunnelUsername": "ops", "TunnelAuthentication": 1, "TunnelIdentityFile": "/keys/id_ed25519"}}}
                """;
        var list = format.parse(json);
        assertEquals(1, list.size());
        var c = list.getFirst();
        assertEquals("Produzione", c.name());
        assertEquals("Clienti", c.folder());
        assertEquals("db.example.com", c.host());
        assertEquals(5433, c.port());
        assertEquals("postgres", c.database());
        assertEquals("ada", c.user());
        assertEquals("verify-full", c.properties().get("sslmode"));
        assertEquals("/certs/ca.pem", c.properties().get("sslrootcert"));
        assertEquals("10", c.properties().get("connectTimeout"));
        assertNull(c.password(), "pgAdmin non esporta le password");
        assertTrue(c.notes().contains(PgAdminServersFormat.NO_PASSWORD));
        assertTrue(c.notes().stream().anyMatch(n -> n.message().contains(".pgpass")));
        SshSettings ssh = c.ssh();
        assertTrue(ssh.enabled());
        assertEquals("bastion.example.com", ssh.host());
        assertEquals(2222, ssh.port());
        assertEquals("ops", ssh.user());
        assertEquals(SshSettings.SshAuth.KEY, ssh.auth());
        assertEquals("/keys/id_ed25519", ssh.privateKey());
    }

    @Test
    void ilFormatoDiPgAdmin7LeggeConnectionParameters() throws IOException {
        String json = """
                {"Servers": {"7": {"Name": "Analisi", "Group": "Servers", "Host": "10.0.0.5", "Port": "5432",
                  "MaintenanceDB": "dati", "Username": "bob",
                  "ConnectionParameters": {"sslmode": "require", "connect_timeout": 5, "passfile": "pg.pass",
                    "sslcert": "c.crt", "sslkey": "c.key", "target_session_attrs": "read-write"}}}}
                """;
        var c = format.parse(json).getFirst();
        assertEquals(5432, c.port());
        assertEquals("require", c.properties().get("sslmode"));
        assertEquals("5", c.properties().get("connectTimeout"));
        assertEquals("c.crt", c.properties().get("sslcert"));
        assertEquals("c.key", c.properties().get("sslkey"));
        assertFalse(c.properties().containsKey("passfile"));
        assertFalse(c.ssh().enabled());
        assertTrue(c.notes().stream().anyMatch(n -> n.message().contains("target_session_attrs")));
        assertTrue(c.notes().stream().anyMatch(n -> n.message().contains("pg.pass")));
    }

    @Test
    void unServerSbagliatoSiSaltaEIlPrimoBuonoLoDice() throws IOException {
        String json = """
                {"Servers": {"1": "non un oggetto", "2": {"Name": "Senza server"},
                  "3": {"Name": "Porta folle", "Host": "h", "Port": 99999},
                  "4": {"Name": "Buono", "Host": "h", "Port": 5432, "Username": "u", "MaintenanceDB": "d"}}}
                """;
        var list = format.parse(json);
        assertEquals(1, list.size());
        var notes = list.getFirst().notes().stream().map(Explanation::message).toList();
        assertEquals("Buono", list.getFirst().name());
        assertEquals(4, notes.size(), notes.toString());
        assertTrue(notes.get(1).startsWith("Server «1» saltato"));
        assertTrue(notes.get(3).contains("fuori intervallo"));
    }

    @Test
    void unFileCheNonEDiPgAdminEUnErrore() {
        for (String garbage : new String[] {"", "   ", "{", "[1, 2]", "{\"Altro\": {}}", "\u0000\u0001ÿþ",
                "{\"Servers\": []}", "{\"Servers\": {\"1\": {\"Name\": \"x\"}}}", "[".repeat(5000)}) {
            var e = assertThrows(IOException.class, () -> format.parse(garbage), garbage);
            assertFalse(e.getMessage().isBlank());
        }
    }

    @Test
    void unaRigaEnormeNonFaDanni() throws IOException {
        String name = "n".repeat(200_000);
        var c = format.parse("{\"Servers\": {\"1\": {\"Name\": \"" + name + "\", \"Host\": \"h\"}}}").getFirst();
        assertEquals(name, c.name());
        assertEquals(0, c.port());
    }
}
