package deer.client.connections.importers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.SshSettings;
import deer.client.db.ImportedConnection;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

class DataGripFormatTest {
    private final DataGripFormat format = new DataGripFormat();

    @Test
    void leggeNomeDriverEUrlEDallUrlServerPortaEDatabase() throws IOException {
        List<ImportedConnection> all = format.parse(Fixtures.read("dataSources.xml"));
        assertEquals(3, all.size());
        ImportedConnection c = all.getFirst();
        assertEquals("Magazzino", c.name());
        assertEquals("alfa", c.driverHint());
        assertEquals("jdbc:alfa://[::1]:6001/magazzino?ssl=false", c.url());
        assertEquals("::1", c.host());
        assertEquals(6001, c.port());
        assertEquals("magazzino", c.database());
        assertEquals("prova", c.properties().get("applicationName"));
        assertFalse(c.properties().containsKey("password"));
        assertTrue(c.notes().contains(DataGripFormat.PASSWORD_NOTE));
        assertEquals("", c.user(), "l'utente sta nel file locale");
    }

    @Test
    void ilFileLocaleAggiungeUtenteETunnel() throws IOException {
        ImportedConnection c = format.parse(Fixtures.read("dataSources.xml"), Fixtures.read("dataSources.local.xml"))
                .getFirst();
        assertEquals("magazziniere", c.user());
        SshSettings ssh = c.ssh();
        assertTrue(ssh.enabled());
        assertEquals("salto.esempio.test", ssh.host());
        assertEquals("ponte", ssh.user());
        assertEquals(SshSettings.SshAuth.KEY, ssh.auth());
    }

    @Test
    void ilFileLocaleDaSoloNonBasta() {
        IOException e = assertThrows(IOException.class, () -> format.parse(Fixtures.read("dataSources.local.xml")));
        assertTrue(e.getMessage().contains("dataSources.xml"));
    }

    @Test
    void unDoctypeConEntitaEsterneSiRifiuta() {
        IOException e = assertThrows(IOException.class, () -> format.parse(Fixtures.read("xxe.xml")));
        assertFalse(e.getMessage().contains("localhost"), "il contenuto del file esterno non si legge");
    }

    @Test
    void unFileVuotoOSporcoDaIOException() {
        for (String bad : List.of("", "<", "non xml", "<project/>", "<a><b></a>")) {
            assertThrows(IOException.class, () -> format.parse(bad), bad);
        }
    }

    @Test
    void unFileEnormeSiLegge() throws IOException {
        StringBuilder xml = new StringBuilder("<project><component name=\"DataSourceManagerImpl\">");
        for (int i = 0; i < 10_000; i++) {
            xml.append("<data-source name=\"n").append(i).append("\" uuid=\"u").append(i)
                    .append("\"><driver-ref>alfa</driver-ref><jdbc-url>jdbc:alfa://h:1/d</jdbc-url></data-source>");
        }
        xml.append("</component></project>");
        assertEquals(10_000, format.parse(xml.toString()).size());
    }
}
