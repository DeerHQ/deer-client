package deer.client.connections.importers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.db.ImportedConnection;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PasswordMatchesTest {
    private static ImportedConnection entry(String host, int port, String db, String user) {
        return new ImportedConnection("", "alfa", "", host, port, db, user, "", Map.of(), "", null, List.of(),
                Secret.of("finta"));
    }

    private static ConnectionProfile profile(String name, String host, int port, String db, String user) {
        return new ConnectionProfile(name, name, "alfa", host, port, db, user, "", Map.of(), Environment.DEV, "", false,
                true, false);
    }

    @Test
    void vinceLaPrimaVoceCheDescriveIlProfiloComeNeiClient() {
        ImportedConnection specifica = entry("db.esempio.test", 6000, "ordini", "lettore");
        ImportedConnection jolly = entry("*", -1, "*", "*");
        ImportedConnection nuova = entry("altro.esempio.test", 6000, "x", "y");
        ConnectionProfile p1 = profile("p1", "db.esempio.test", 0, "ordini", "lettore");
        ConnectionProfile p2 = profile("p2", "zz.esempio.test", 7000, "a", "b");
        PasswordMatches.Plan plan = PasswordMatches.plan(List.of(p1, p2), List.of(specifica, jolly, nuova),
                id -> 6000);
        assertEquals(2, plan.matches().size());
        assertSame(specifica, plan.matches().get(0).entry(), "la porta 0 del profilo vale quella predefinita");
        assertSame(jolly, plan.matches().get(1).entry());
        assertEquals(List.of(nuova), plan.creatable());
        assertEquals(List.of(), plan.unused());
    }

    @Test
    void unaVoceDiUnAltroDriverOConPortaDiversaNonVale() {
        ConnectionProfile p = profile("p", "h", 6001, "d", "u");
        assertFalse(PasswordMatches.matches(entry("h", 6000, "d", "u"), p, id -> 6000));
        ImportedConnection altro = new ImportedConnection("", "beta", "", "h", 6001, "d", "u", "", Map.of(), "", null,
                List.of(), Secret.of("finta"));
        assertFalse(PasswordMatches.matches(altro, p, id -> 6000));
    }

    @Test
    void leVociConJollySenzaProfiloNonSiPropongonoComeProfili() {
        PasswordMatches.Plan plan = PasswordMatches.plan(List.of(), List.of(entry("*", 1, "d", "u"),
                entry("h", -1, "d", "u")), id -> 1);
        assertEquals(List.of(), plan.creatable());
        assertEquals(2, plan.unused().size());
    }

    @Test
    void laDescrizioneNonContieneLaPassword() {
        assertEquals("h:6000/d u", PasswordMatches.describe(entry("h", 6000, "d", "u")));
        assertEquals("*:*/* *", PasswordMatches.describe(entry("*", -1, "*", "*")));
        assertFalse(PasswordMatches.describe(entry("h", 1, "d", "u")).contains("finta"));
    }
}
