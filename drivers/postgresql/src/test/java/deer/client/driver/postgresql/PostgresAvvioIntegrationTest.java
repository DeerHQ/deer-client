package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectAttempt;
import deer.client.engine.ConnectCancelledException;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.PluginRegistry;
import java.net.URI;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Le query d'avvio ferme su un lock, su un PostgreSQL vero: dopo «Annulla» o
 * il timeout il backend non resta in attesa, e a lock liberato i dati non cambiano.
 */
@org.junit.jupiter.api.Tag("servizio")
class PostgresAvvioIntegrationTest {
    private static final String UPDATE = "UPDATE deer_avvio SET valore = valore + 1 WHERE id = 1";
    private static final String WAITING = "SELECT count(*) FROM pg_stat_activity "
            + "WHERE wait_event_type = 'Lock' AND query LIKE 'UPDATE deer_avvio%'";

    @TempDir
    Path dir;

    private static Connection direct() throws SQLException {
        URI u = PostgresIntegrationTest.server();
        var props = new Properties();
        props.setProperty("user", u.getUserInfo());
        try (Secret pw = PostgresIntegrationTest.password()) {
            props.setProperty("password", new String(pw.chars()));
        }
        return DriverManager.getConnection("jdbc:postgresql://" + u.getHost() + ":" + u.getPort() + u.getPath(), props);
    }

    private static int number(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rows = st.executeQuery(sql)) {
            rows.next();
            return rows.getInt(1);
        }
    }

    private static boolean waits(int backends) throws Exception {
        try (Connection c = direct()) {
            for (int i = 0; i < 100; i++) {
                if (number(c, WAITING) == backends) {
                    return true;
                }
                Thread.sleep(100);
            }
            return false;
        }
    }

    private static ConnectionProfile profile(int timeoutSeconds, String... startup) {
        URI u = PostgresIntegrationTest.server();
        ConnectionOptions o = ConnectionOptions.DEFAULTS.withStartup(List.of(startup), "", "")
                .withConnectTimeout(timeoutSeconds);
        return PostgresIntegrationTest.profile(u.getHost(), u.getPort(), u.getPath().substring(1), u.getUserInfo(),
                true).withOptions(o);
    }

    private ConnectionFactory factory() {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir));
    }

    /** Prepara la riga, la blocca, lascia fare e controlla da un'altra sessione a lock liberato. */
    private void locked(Lock body) throws Exception {
        try (Connection holder = direct(); Statement st = holder.createStatement()) {
            st.execute("DROP TABLE IF EXISTS deer_avvio");
            st.execute("CREATE TABLE deer_avvio (id int PRIMARY KEY, valore int NOT NULL)");
            st.execute("INSERT INTO deer_avvio VALUES (1, 0)");
            holder.setAutoCommit(false);
            st.executeQuery("SELECT id FROM deer_avvio WHERE id = 1 FOR UPDATE").close();
            try {
                body.run();
                assertTrue(waits(0), "il backend non resta in attesa del lock");
            } finally {
                holder.rollback();
            }
            holder.setAutoCommit(true);
            assertEquals(0, number(holder, "SELECT valore FROM deer_avvio WHERE id = 1"));
            st.execute("DROP TABLE deer_avvio");
        }
    }

    private interface Lock {
        void run() throws Exception;
    }

    private void cancel(ConnectionProfile p, boolean warns) throws Exception {
        var attempt = new ConnectAttempt();
        var f = factory();
        var running = CompletableFuture.supplyAsync(() -> {
            try (Secret pw = PostgresIntegrationTest.password()) {
                f.open(p, pw, null, attempt).close();
                return null;
            } catch (Exception e) {
                return e;
            }
        });
        assertTrue(waits(1), "l'UPDATE aspetta il lock");
        attempt.cancel();
        Exception error = running.get(20, TimeUnit.SECONDS);
        assertTrue(ConnectCancelledException.is(error), String.valueOf(error));
        assertEquals(warns, ConnectCancelledException.warning(error).isPresent());
    }

    @Test
    void annullareFermaLUpdateDAvvio() throws Exception {
        locked(() -> cancel(profile(60, UPDATE), false));
    }

    @Test
    void annullareFermaLUpdateDopoUnSet() throws Exception {
        locked(() -> cancel(profile(60, "SET application_name = 'avvio'", UPDATE), false));
    }

    @Test
    void annullareFermaLUpdateAncheSenzaTransazione() throws Exception {
        // Con un'altra istruzione nell'elenco ognuna si conferma da sé: conta l'annullamento sul server.
        locked(() -> cancel(profile(60, "SELECT set_config('application_name', 'avvio', false)", UPDATE), true));
    }

    @Test
    void ilTimeoutFermaLUpdateDAvvio() throws Exception {
        locked(() -> {
            try (Secret pw = PostgresIntegrationTest.password()) {
                factory().open(profile(3, UPDATE), pw).close();
                throw new AssertionError("l'apertura doveva scadere");
            } catch (deer.client.db.DatabaseException e) {
                assertTrue(e.getMessage().contains("3 secondi"), e.getMessage());
                assertFalse(e.getMessage().contains("controlla il database"), e.getMessage());
            }
        });
    }
}
