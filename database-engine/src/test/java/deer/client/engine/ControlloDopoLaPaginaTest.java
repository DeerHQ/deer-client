package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.ExecutionResult;
import deer.client.sql.SqlFlavor;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * In commit manuale la sessione chiede al server se una query ha scritto con
 * una funzione. Per l'editor lo chiede dopo aver consegnato la pagina
 *, e chi decide sulla transazione aspetta la risposta. Su H2, con un
 * plugin che risponde ciò che dice la prova; il server vero è in
 * {@code LiveOpenTransactionTest}.
 */
class ControlloDopoLaPaginaTest {
    private static final AtomicInteger NAMES = new AtomicInteger();
    private static final ExecutionOptions EDITOR = new ExecutionOptions(500, 10, false).withDeferredOrigin(true);
    private static final String READ = "SELECT id FROM t ORDER BY id";

    private static final class Plugin implements DatabasePlugin {
        final AtomicInteger checks = new AtomicInteger();
        final CountDownLatch checking = new CountDownLatch(1);
        volatile boolean wrote = true;
        volatile CountDownLatch hold;

        @Override
        public boolean queryMayHaveWritten(Connection connection) throws SQLException {
            checks.incrementAndGet();
            checking.countDown();
            CountDownLatch wait = hold;
            if (wait != null) {
                try {
                    wait.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    throw new SQLException(e);
                }
            }
            return wrote;
        }

        @Override
        public String id() {
            return "prova";
        }

        @Override
        public String displayName() {
            return "Prova";
        }

        @Override
        public int defaultPort() {
            return 0;
        }

        @Override
        public boolean fileBased() {
            return true;
        }

        @Override
        public SqlFlavor flavor() {
            return SqlFlavor.STANDARD;
        }

        @Override
        public DriverSource driverSource() {
            return new DriverSource.Bundled("org.h2.Driver");
        }

        @Override
        public String jdbcUrl(ConnectionProfile profile) {
            return "jdbc:h2:mem:" + profile.database();
        }
    }

    /** Una sessione in commit manuale, che da sola non controlla: lo fa solo chi ne ha bisogno. */
    private static DatabaseSession open(Plugin plugin) throws SQLException {
        String name = "controllo" + NAMES.incrementAndGet();
        ConnectionProfile p = new ConnectionProfile("c", "prova", "prova", "", 0, name, "sa", "", Map.of(),
                Environment.DEV, "", false, false, false, null);
        Connection main = DriverManager.getConnection("jdbc:h2:mem:" + name, "sa", "");
        try (Statement st = main.createStatement()) {
            st.execute("CREATE TABLE t (id INTEGER PRIMARY KEY)");
            st.execute("INSERT INTO t SELECT x FROM SYSTEM_RANGE(1, 100)");
        }
        ConnectionFactory.Opener opener = () -> {
            try {
                return DriverManager.getConnection("jdbc:h2:mem:" + name, "sa", "");
            } catch (SQLException e) {
                throw deer.client.db.DatabaseException.of(e);
            }
        };
        DatabaseSession s = new DatabaseSession(p, plugin, main, opener, opener, null);
        s.setAutoCommit(false).join();
        s.checkIdle(Duration.ofMinutes(5));
        return s;
    }

    private static ExecutionResult.Rows read(DatabaseSession s, ExecutionOptions options) {
        return (ExecutionResult.Rows) s.execute(READ, options).join();
    }

    @Test
    void laPaginaDellEditorArrivaPrimaDelControlloEPoiLaModificaSiVede() throws Exception {
        Plugin plugin = new Plugin();
        try (DatabaseSession s = open(plugin)) {
            s.checkIdle(Duration.ofMillis(20));
            plugin.hold = new CountDownLatch(1);
            CountDownLatch told = new CountDownLatch(1);
            s.onTransactionChange(change -> told.countDown());
            try {
                assertEquals(10, s.execute(READ, EDITOR).thenApply(r -> ((ExecutionResult.Rows) r).rows().size())
                        .get(30, TimeUnit.SECONDS), "la pagina non aspetta la risposta del server");
                assertTrue(plugin.checking.await(30, TimeUnit.SECONDS), "il controllo parte da solo");
                assertTrue(s.busy());
            } finally {
                plugin.hold.countDown();
            }
            assertTrue(told.await(30, TimeUnit.SECONDS), "chi mostra la transazione è avvisato");
            assertTrue(s.transactionPending());
            assertEquals(List.of(READ), s.transactionLog());
        }
    }

    @Test
    void chiStaPerChiudereAspettaDiSapereSeLaQueryHaScritto() throws Exception {
        Plugin plugin = new Plugin();
        try (DatabaseSession s = open(plugin)) {
            read(s, EDITOR);
            assertEquals(0, plugin.checks.get());
            plugin.hold = new CountDownLatch(1);
            CompletableFuture<Boolean> known = s.pendingKnown();
            assertTrue(plugin.checking.await(30, TimeUnit.SECONDS));
            CompletableFuture<Boolean> second = s.pendingKnown();
            assertFalse(second.isDone(), "anche chi chiede durante il controllo aspetta");
            plugin.hold.countDown();
            assertTrue(known.get(30, TimeUnit.SECONDS));
            assertTrue(second.get(30, TimeUnit.SECONDS));
            assertEquals(1, plugin.checks.get(), "si chiede al server una volta sola");
        }
    }

    @Test
    void lAutoCommitNonSiRiaccendeSopraUnaScritturaNonAncoraControllata() throws Exception {
        try (DatabaseSession s = open(new Plugin())) {
            read(s, EDITOR);
            assertFalse(s.autoCommitUnlessPending().join());
            assertFalse(s.isAutoCommit());
            assertTrue(s.transactionPending());
        }
    }

    @Test
    void ilRilascioDelleLettureNonAnnullaUnaScritturaNonAncoraControllata() throws Exception {
        Plugin plugin = new Plugin();
        try (DatabaseSession s = open(plugin)) {
            s.execute("SELECT 1", EDITOR).join();
            assertTrue(s.releaseReads().join());
            assertEquals(1, plugin.checks.get());
            assertTrue(s.transactionPending(), "la modifica resta da confermare");
        }
    }

    @Test
    void ilRegistroNominaLaQueryCheHaScrittoENonQuellaDopo() throws Exception {
        try (DatabaseSession s = open(new Plugin())) {
            read(s, EDITOR);
            s.execute("SELECT 2", EDITOR).join();
            assertTrue(s.pendingKnown().join());
            assertEquals(List.of(READ), s.transactionLog());
        }
    }

    @Test
    void ancheLePagineDopoNonAspettanoIlControllo() throws Exception {
        Plugin plugin = new Plugin();
        try (DatabaseSession s = open(plugin)) {
            ExecutionResult.Rows first = read(s, EDITOR);
            assertEquals(10, s.fetchMore(first.cursor(), 10, 0).join().rows().size());
            assertEquals(0, plugin.checks.get());
            assertTrue(s.pendingKnown().join());
        }
    }

    @Test
    void fuoriDallEditorSiSaGiaAllaConsegna() throws Exception {
        Plugin plugin = new Plugin();
        try (DatabaseSession s = open(plugin)) {
            read(s, new ExecutionOptions(500, 10, false));
            assertEquals(1, plugin.checks.get());
            assertTrue(s.transactionPending());
        }
    }

    @Test
    void unaLetturaSempliceNonLasciaNienteInSospeso() throws Exception {
        Plugin plugin = new Plugin();
        plugin.wrote = false;
        try (DatabaseSession s = open(plugin)) {
            read(s, EDITOR);
            assertFalse(s.pendingKnown().join());
            assertFalse(s.busy());
            assertTrue(s.transactionLog().isEmpty());
        }
    }
}
