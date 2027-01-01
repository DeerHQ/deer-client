package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import deer.client.core.AdminPolicy;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** La precedenza fra policy, connessione e ambiente nella durata massima delle istruzioni. */
class DurataPerAmbienteTest {
    private static ConnectionProfile profile(int seconds) {
        ConnectionProfile p = ConnectionProfile.create("x", "d");
        return p.withOptions(p.options().withStatementTimeout(seconds));
    }

    @Test
    void laConnessioneVinceSullAmbienteELaPolicySuTutti() {
        Environment env = profile(0).environment();
        Settings.Connections c = new Settings.Connections(20, false, 90, 10, Map.of(env, 120), null);
        assertEquals(120, c.limited(profile(0)).options().statementTimeoutSeconds());
        assertEquals(15, c.limited(profile(15)).options().statementTimeoutSeconds());
        assertEquals(-1, c.limited(profile(-1)).options().statementTimeoutSeconds());
        AdminPolicy policy = AdminPolicy.parse("{\"maxStatementSeconds\": 60}".getBytes(StandardCharsets.UTF_8), "p");
        assertEquals(60, policy.apply(c.limited(profile(0))).options().statementTimeoutSeconds());
        assertEquals(60, policy.apply(c.limited(profile(-1))).options().statementTimeoutSeconds());
        assertEquals(15, policy.apply(c.limited(profile(15))).options().statementTimeoutSeconds());
    }

    @Test
    void senzaScelteNonCambiaNiente() {
        ConnectionProfile p = profile(0);
        assertSame(p, AdminPolicy.NONE.apply(Settings.Connections.defaults().limited(p)));
    }
}
