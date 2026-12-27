package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.PluginRegistry;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** «Annulla» tra la conferma delle query d'avvio e la consegna della sessione. */
class AperturaAnnullataTest {
    @TempDir
    Path dir;

    private ConnectionProfile profile(String startup) {
        return new ConnectionProfile("p", "p", "h2", "localhost", 0, "", "sa",
                "jdbc:h2:mem:annullata;DB_CLOSE_DELAY=-1", Map.of(), Environment.DEV, "", false, true, false,
                ConnectionOptions.DEFAULTS.withStartup(List.of(startup), "", ""));
    }

    private DatabaseSession open(ConnectionProfile p, SessionManager.Opening o) throws Exception {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir)).open(p, null, null, o.attempt());
    }

    @Test
    void conUnaScritturaConfermataLAperturaRestaInCorsoFinoAllAvviso() throws Exception {
        ConnectionProfile p = profile("CREATE TABLE IF NOT EXISTS t (id INT)");
        var o = new SessionManager.Opening(p, p);
        var delivered = new AtomicInteger();
        try (DatabaseSession s = open(p, o)) {
            o.cancel();
            assertFalse(o.future.isDone(), "non si può riprovare prima dell'avviso");
            assertFalse(o.deliver(s, x -> delivered.incrementAndGet()), "la sessione non si consegna");
            assertTrue(o.attempt().startupWarning().isPresent());
            o.finishCancelled();
            assertTrue(o.future.isCompletedExceptionally());
            assertEquals(0, delivered.get());
        }
    }

    @Test
    void senzaScrittureAnnullareFinisceSubito() throws Exception {
        ConnectionProfile p = profile("SET @prova = 1");
        var o = new SessionManager.Opening(p, p);
        try (DatabaseSession s = open(p, o)) {
            o.cancel();
            assertTrue(o.future.isCompletedExceptionally());
            assertFalse(o.deliver(s, x -> { }));
            assertFalse(o.renew(), "un'apertura annullata non riparte");
        }
    }

    @Test
    void senzaAnnullareLaSessioneSiConsegna() throws Exception {
        ConnectionProfile p = profile("SET @prova = 1");
        var o = new SessionManager.Opening(p, p);
        try (DatabaseSession s = open(p, o)) {
            assertTrue(o.deliver(s, x -> { }));
            assertSame(s, o.future.join());
        }
    }
}
