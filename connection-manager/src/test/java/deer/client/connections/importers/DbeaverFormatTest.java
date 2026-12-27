package deer.client.connections.importers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.SshSettings;
import deer.client.db.ImportedConnection;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

class DbeaverFormatTest {
    private final DbeaverFormat format = new DbeaverFormat();

    @Test
    void leggeServerUtenteCartellaETunnelSenzaPassword() throws IOException {
        List<ImportedConnection> all = format.parse(Fixtures.read("dbeaver-data-sources.json"));
        assertEquals(4, all.size(), "la voce che non è un oggetto si salta");
        ImportedConnection c = all.getFirst();
        assertEquals("Ordini sviluppo", c.name());
        assertEquals("alfa", c.driverHint());
        assertEquals("db.esempio.test", c.host());
        assertEquals(6000, c.port());
        assertEquals("ordini", c.database());
        assertEquals("lettore", c.user());
        assertEquals("Lavoro/Clienti", c.folder());
        assertEquals("", c.url(), "in modalità manuale l'URL non serve");
        assertEquals("20", c.properties().get("connectTimeout"));
        assertFalse(c.properties().containsKey("sslpassword"), "una proprietà con un segreto non entra");
        assertNull(c.password());
        assertTrue(c.notes().contains(DbeaverFormat.PASSWORD_NOTE));
        assertTrue(c.notes().stream().anyMatch(n -> n.message().contains("socks_proxy")));
        assertFalse(c.notes().stream().anyMatch(n -> n.message().contains("non-reale")));
        SshSettings ssh = c.ssh();
        assertTrue(ssh.enabled());
        assertEquals("salto.esempio.test", ssh.host());
        assertEquals(2222, ssh.port());
        assertEquals("ponte", ssh.user());
        assertEquals(SshSettings.SshAuth.KEY, ssh.auth());
        assertEquals("/chiavi/id_esempio", ssh.privateKey());
    }

    @Test
    void ilProviderGenericoLasciaComeIndizioIlDriverELUrl() throws IOException {
        ImportedConnection c = format.parse(Fixtures.read("dbeaver-data-sources.json")).get(1);
        assertEquals("beta_jdbc", c.driverHint());
        assertEquals("jdbc:beta:/dati/locale.db", c.url());
    }

    @Test
    void iGestoriDiReteInCimaAllaConnessioneSiLeggono() throws IOException {
        ImportedConnection c = format.parse(Fixtures.read("dbeaver-data-sources.json")).get(3);
        assertTrue(c.ssh().enabled());
        assertEquals(SshSettings.SshAuth.AGENT, c.ssh().auth());
        assertEquals("u", c.ssh().user());
    }

    @Test
    void iCampiDelTipoSbagliatoValgonoVuoti() throws IOException {
        List<ImportedConnection> all = format.parse(Fixtures.read("dbeaver-tipi-sbagliati.json"));
        assertEquals(3, all.size());
        ImportedConnection a = all.getFirst();
        assertEquals("a", a.name(), "senza nome vale la chiave");
        assertEquals("", a.database());
        assertEquals(0, a.port());
        assertEquals(SshSettings.NONE, a.ssh());
    }

    @Test
    void unFileVuotoOSporcoOAltroDaIOException() {
        for (String bad : List.of("", "   ", "{", "[1,2]", "{\"connections\": []}", "\u0000\u0001garbage",
                "{\"altro\": {}}")) {
            assertThrows(IOException.class, () -> format.parse(bad), bad);
        }
    }

    @Test
    void unFileEnormeSiLeggeSenzaProblemi() throws IOException {
        StringBuilder json = new StringBuilder("{\"connections\":{");
        for (int i = 0; i < 20_000; i++) {
            json.append(i == 0 ? "" : ",").append("\"c").append(i)
                    .append("\":{\"provider\":\"alfa\",\"name\":\"n").append(i)
                    .append("\",\"configuration\":{\"host\":\"h\",\"port\":\"1\"}}");
        }
        json.append("}}");
        assertEquals(20_000, format.parse(json.toString()).size());
    }

    @Test
    void ilPercorsoPredefinitoStaSottoLaCasa() {
        Path home = Path.of("casa");
        assertTrue(format.defaultLocation(home).orElseThrow().startsWith(home));
        assertTrue(format.defaultLocation(home).orElseThrow().endsWith("data-sources.json"));
    }
}
