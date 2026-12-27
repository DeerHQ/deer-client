package deer.client.connections.importers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.connections.ConnectionImport;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.db.DatabasePlugin;
import deer.client.db.ImportedConnection;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ForeignConnectionsTest {
    private final FakePlugin alfa = FakePlugin.of("alfa", 6000, "jdbc:alfa:", "alfa");
    private final FakePlugin beta = FakePlugin.of("beta", 0, "jdbc:beta:", "beta");
    private final FakePlugin betaBis = FakePlugin.of("betabis", 0, "jdbc:beta:", "beta");
    private final FakePlugin generic = FakePlugin.of(PluginMatch.GENERIC_ID, 0, "jdbc:");
    private final List<DatabasePlugin> plugins = List.of(alfa, beta, betaBis, generic);

    @Test
    void unaConnessioneDiDbeaverDiventaUnProfiloSenzaSegretiCheSuperaLEsame() throws IOException {
        List<ImportedConnection> read = new DbeaverFormat().parse(Fixtures.read("dbeaver-data-sources.json"));
        List<List<DatabasePlugin>> asked = new ArrayList<>();
        ForeignConnections.Result r = ForeignConnections.convert(read, plugins, (c, cands) -> {
            asked.add(cands);
            return Optional.of(cands.getLast());
        });
        assertEquals(1, asked.size(), "si chiede solo quando più plugin vanno bene");
        assertEquals(List.of(beta, betaBis), asked.getFirst());
        ConnectionProfile p = r.converted().getFirst().profile();
        assertEquals("alfa", p.driverId());
        assertEquals(Environment.DEV, p.environment());
        assertEquals("Lavoro/Clienti", p.folder());
        assertTrue(p.options().ssh().enabled());
        assertFalse(p.savePassword());
        assertEquals("betabis", r.converted().get(1).profile().driverId());
        ConnectionProfile conPassword = r.converted().get(2).profile();
        assertEquals(PluginMatch.GENERIC_ID, conPassword.driverId(), "un URL JDBC che nessuno riconosce va al generico");
        assertEquals("", conPassword.customUrl(), "l'URL con una password non si tiene");
        assertTrue(r.converted().get(2).notes().stream().anyMatch(n -> n.message().contains("password")));
        List<ConnectionImport.Candidate> review = ConnectionImport.inspect(
                r.converted().stream().map(ForeignConnections.Converted::profile).toList(), id -> true);
        assertTrue(review.stream().allMatch(ConnectionImport.Candidate::importable));
    }

    @Test
    void gliIdSonoNuoviOgniVolta() {
        ImportedConnection c = ImportedConnection.of("x", "alfa", "", "h", 1, "d", "u");
        ConnectionProfile a = ForeignConnections.toProfile(c, alfa, new ArrayList<>());
        ConnectionProfile b = ForeignConnections.toProfile(c, alfa, new ArrayList<>());
        assertNotEquals(a.id(), b.id());
    }

    @Test
    void senzaPluginNeUrlLaConnessioneSiSaltaConIlMotivo() {
        ImportedConnection c = ImportedConnection.of("x", "", "ignoto", "h", 1, "d", "u");
        ForeignConnections.Result r = ForeignConnections.convert(List.of(c), plugins, (x, y) -> Optional.empty());
        assertEquals(ForeignConnections.SkipReason.NO_PLUGIN, r.skipped().getFirst().reason());
    }

    @Test
    void seLUtenteNonSceglieLaConnessioneNonSiImporta() {
        ImportedConnection c = ImportedConnection.of("x", "", "beta", "", 0, "/f.db", "");
        ForeignConnections.Result r = ForeignConnections.convert(List.of(c), plugins, (x, y) -> Optional.empty());
        assertEquals(ForeignConnections.SkipReason.NOT_CHOSEN, r.skipped().getFirst().reason());
    }

    @Test
    void ilNomeDelDriverConUnaVarianteSiRiconosceDallaPrimaParte() throws IOException {
        List<ImportedConnection> read = new DataGripFormat().parse(Fixtures.read("dataSources.xml"));
        assertEquals(List.of(alfa), ForeignConnections.candidates(read.getFirst(), plugins));
        assertEquals(List.of(beta, betaBis), ForeignConnections.candidates(read.get(1), plugins));
        assertEquals(List.of(), ForeignConnections.candidates(read.get(2), plugins));
    }

    @Test
    void lIdDelPluginNelFileVinceSuTutto() {
        ImportedConnection c = new ImportedConnection("x", "beta", "alfa", "", 0, "", "", "jdbc:alfa://h", Map.of(),
                "", null, List.of(), null);
        assertEquals(List.of(beta), ForeignConnections.candidates(c, plugins));
    }

    @Test
    void laPasswordInChiaroRestaSoloInMemoria() {
        Secret s = Secret.of("non-reale");
        ImportedConnection c = new ImportedConnection("x", "alfa", "", "h", 6000, "d", "u", "", Map.of("password",
                "non-reale"), "", null, List.of(), s);
        ForeignConnections.Converted conv = ForeignConnections.convert(List.of(c), plugins, null).converted()
                .getFirst();
        assertTrue(conv.profile().properties().isEmpty());
        assertEquals(s, conv.password());
        assertFalse(conv.profile().toString().contains("non-reale"));
    }
}
