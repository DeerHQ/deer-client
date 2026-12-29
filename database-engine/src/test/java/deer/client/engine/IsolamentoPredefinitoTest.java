package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.core.ConnectionOptions;
import deer.client.core.IsolationLevel;
import deer.client.db.ExecutionResult;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** «Predefinito del driver» rimette il livello di prima, non lascia l'ultimo scelto. */
class IsolamentoPredefinitoTest {
    @TempDir
    Path dir;

    private DatabaseSession open(boolean autoCommit, IsolationLevel initial) throws Exception {
        var profile = TransazioniSmartTest.h2(dir, autoCommit, ConnectionOptions.DEFAULTS.withIsolation(initial)
                .withKeepAlive(0, true));
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(profile, null);
    }

    /** Il livello come lo vede il server, non come lo ricorda il driver. */
    private static String server(DatabaseSession s) {
        var rows = (ExecutionResult.Rows) s.execute("SELECT ISOLATION_LEVEL FROM INFORMATION_SCHEMA.SESSIONS "
                + "WHERE SESSION_ID = SESSION_ID()", ExecutionOptions.DEFAULT).join();
        return rows.rows().getFirst().getFirst().toString();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void dopoUnaSceltaEsplicitaIlPredefinitoRimetteIlLivelloDiApertura(boolean autoCommit) throws Exception {
        try (var s = open(autoCommit, IsolationLevel.DEFAULT)) {
            for (var chosen : new IsolationLevel[] {IsolationLevel.READ_UNCOMMITTED, IsolationLevel.SERIALIZABLE}) {
                s.setIsolation(chosen).join();
                s.setIsolation(IsolationLevel.REPEATABLE_READ).join();
                s.setIsolation(IsolationLevel.DEFAULT).join();
                assertEquals(IsolationLevel.DEFAULT, s.isolation());
                assertEquals(IsolationLevel.READ_COMMITTED, s.currentIsolation().join());
                assertEquals("READ COMMITTED", server(s));
                s.rollback().join();
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = IsolationLevel.class, names = {"READ_UNCOMMITTED", "SERIALIZABLE"})
    void ilPredefinitoEQuelloDelDriverAncheSeIlProfiloNeImpostaUnAltro(IsolationLevel ofProfile) throws Exception {
        try (var s = open(true, ofProfile)) {
            assertEquals(ofProfile, s.currentIsolation().join());
            s.setIsolation(IsolationLevel.DEFAULT).join();
            assertEquals("READ COMMITTED", server(s));
        }
    }

    @Test
    void ilPredefinitoSceltoRestaDopoLaRiconnessione() throws Exception {
        try (var s = open(true, IsolationLevel.SERIALIZABLE)) {
            s.setIsolation(IsolationLevel.DEFAULT).join();
            try {
                s.execute("SHUTDOWN", ExecutionOptions.DEFAULT).join();
            } catch (CompletionException e) {
                // H2 può segnalare la chiusura come errore dell'istruzione stessa.
            }
            assertEquals("READ COMMITTED", server(s));
        }
    }
}
