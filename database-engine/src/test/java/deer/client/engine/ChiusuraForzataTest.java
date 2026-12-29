package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.ExecutionResult;
import deer.client.sql.SqlFlavor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.Statement;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * La chiusura forzata: quando l'annullamento non basta,
 * {@link DatabaseSession#forceClose()} interrompe la connessione, la sessione
 * la riapre e l'istruzione interrotta non si ripete mai. Il driver è H2 in
 * memoria dietro una connessione «sorda»: un'istruzione che contiene
 * {@code ATTESA} resta ferma e ignora {@link Statement#cancel()}, come una
 * chiamata che il server non interrompe; esce solo quando la connessione si
 * chiude.
 */
class ChiusuraForzataTest {
    private static final String WAIT = "ATTESA";
    private static final AtomicInteger NAMES = new AtomicInteger();

    private String url;
    private Connection keeper;
    /** Quante volte è partita un'istruzione che resta ferma. */
    private final AtomicInteger waits = new AtomicInteger();
    /** Quante volte il driver ha ricevuto un annullamento, ignorandolo. */
    private final AtomicInteger cancels = new AtomicInteger();
    /** Quante connessioni ha aperto la sessione per riaprirsi. */
    private final AtomicInteger reopened = new AtomicInteger();
    /** Quante riaperture devono ancora fallire. */
    private final AtomicInteger failingOpens = new AtomicInteger();
    private final AtomicBoolean loseNextResponse = new AtomicBoolean();
    private volatile CountDownLatch started = new CountDownLatch(1);

    @BeforeEach
    void prepara() throws SQLException {
        url = "jdbc:h2:mem:forzata" + NAMES.incrementAndGet() + ";DB_CLOSE_DELAY=-1";
        // Tiene vivo il database in memoria mentre la sessione chiude e riapre.
        keeper = DriverManager.getConnection(url, "sa", "");
        try (Statement st = keeper.createStatement()) {
            st.execute("CREATE TABLE t (id INT)");
        }
    }

    @AfterEach
    void chiudi() throws SQLException {
        try (Statement st = keeper.createStatement()) {
            st.execute("SHUTDOWN");
        }
    }

    /** Una connessione su cui le istruzioni con {@code ATTESA} non finiscono e non si annullano. */
    private Connection deaf() throws SQLException {
        Connection real = DriverManager.getConnection(url, "sa", "");
        CountDownLatch gone = new CountDownLatch(1);
        return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Connection.class},
                (proxy, method, args) -> {
                    try {
                        switch (method.getName()) {
                            case "abort", "close" -> {
                                gone.countDown();
                                real.close();
                                return null;
                            }
                            case "createStatement" -> {
                                return deaf((Statement) method.invoke(real, args), gone);
                            }
                            default -> {
                                return method.invoke(real, args);
                            }
                        }
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    private Statement deaf(Statement real, CountDownLatch gone) {
        return (Statement) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Statement.class},
                (proxy, method, args) -> {
                    try {
                        if (method.getName().equals("cancel")) {
                            cancels.incrementAndGet();
                            return null;
                        }
                        if (method.getName().equals("execute") && String.valueOf(args[0]).contains(WAIT)) {
                            waits.incrementAndGet();
                            started.countDown();
                            if (!gone.await(30, TimeUnit.SECONDS)) {
                                throw new SQLException("la prova non ha chiuso la connessione");
                            }
                            throw new SQLNonTransientConnectionException("connessione chiusa", "08006");
                        }
                        Object result = method.invoke(real, args);
                        if (method.getName().equals("execute") && loseNextResponse.getAndSet(false)) {
                            throw new SQLNonTransientConnectionException("risposta persa", "08006");
                        }
                        return result;
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    private DatabaseSession session(boolean autoReconnect, boolean autoCommit) throws SQLException {
        ConnectionProfile p = new ConnectionProfile("f", "forzata", "sorda", "", 0, "", "sa", "", Map.of(),
                Environment.DEV, "", false, autoCommit, false,
                ConnectionOptions.DEFAULTS.withKeepAlive(0, autoReconnect));
        ConnectionFactory.Opener opener = () -> {
            reopened.incrementAndGet();
            if (failingOpens.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                throw new DatabaseException("il server non risponde");
            }
            try {
                return deaf();
            } catch (SQLException e) {
                throw DatabaseException.of(e);
            }
        };
        Connection first = deaf();
        // La prima connessione la prepara chi apre la sessione; le riaperture le prepara la sessione.
        first.setAutoCommit(autoCommit);
        return new DatabaseSession(p, new DeafPlugin(), first, opener, opener, null);
    }

    /** Lancia un'istruzione che resta ferma e aspetta che sia arrivata al driver. */
    private CompletableFuture<ExecutionResult> stuck(DatabaseSession s, String sql) throws InterruptedException {
        started = new CountDownLatch(1);
        CompletableFuture<ExecutionResult> running = s.execute(sql, ExecutionOptions.DEFAULT);
        assertTrue(started.await(10, TimeUnit.SECONDS), "l'istruzione è partita");
        return running;
    }

    private static DatabaseException failure(CompletableFuture<?> running) throws Exception {
        try {
            running.get(10, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            return assertInstanceOf(DatabaseException.class, e.getCause());
        }
        throw new AssertionError("l'istruzione interrotta deve finire con un errore");
    }

    private long count() throws SQLException {
        try (Statement st = keeper.createStatement(); var rs = st.executeQuery("SELECT COUNT(*) FROM t")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static long one(DatabaseSession s) throws Exception {
        var r = (ExecutionResult.Rows) s.execute("SELECT 1", ExecutionOptions.DEFAULT).get(10, TimeUnit.SECONDS);
        return ((Number) r.rows().getFirst().getFirst()).longValue();
    }

    @Test
    void unaLetturaCheIgnoraLAnnullamentoSiInterrompeENonSiRipete() throws Exception {
        try (DatabaseSession s = session(true, true)) {
            var running = stuck(s, "SELECT '" + WAIT + "'");
            s.cancel();
            Thread.sleep(200);
            assertEquals(1, cancels.get(), "l'annullamento è arrivato al driver");
            assertFalse(running.isDone(), "l'annullamento da solo non basta");

            long start = System.nanoTime();
            s.forceClose().get(10, TimeUnit.SECONDS);
            DatabaseException error = failure(running);
            System.out.println("MISURA chiusura-forzata ms=" + (System.nanoTime() - start) / 1_000_000);
            assertTrue(error.getMessage().contains("chiusa su richiesta ed è stata riaperta"), error.getMessage());
            assertTrue(error.getMessage().contains("non è stata eseguita di nuovo"), error.getMessage());
            assertEquals(1, waits.get(), "anche con la riconnessione automatica la lettura non si ripete");
            assertEquals(1, reopened.get(), "una sola connessione nuova");
            assertEquals(1L, one(s), "la sessione risponde sulla connessione nuova");
            assertEquals(1, reopened.get());
        }
    }

    @Test
    void unaSelectConRispostaPersaFaAvanzareLaSequenzaUnaSolaVolta() throws Exception {
        String sql = "SELECT NEXT VALUE FOR risposta_persa";
        try (Statement st = keeper.createStatement(); DatabaseSession s = session(true, true)) {
            AtomicInteger lost = new AtomicInteger();
            s.onConnectionLost(ignored -> lost.incrementAndGet());
            st.execute("CREATE SEQUENCE risposta_persa");
            assertEquals(1L, one(s));
            loseNextResponse.set(true);

            DatabaseException error = failure(s.execute(sql, ExecutionOptions.DEFAULT));
            assertTrue(error.getMessage().contains("esito è incerto"), error.getMessage());
            try (var rs = st.executeQuery(sql)) {
                assertTrue(rs.next());
                assertEquals(2L, rs.getLong(1));
            }
            assertEquals(1, reopened.get());
            assertEquals(1L, one(s));
            assertEquals(0, lost.get());
        }
    }

    @Test
    void conUnaTransazioneApertaLeModificheSonoPerseELoDice() throws Exception {
        try (DatabaseSession s = session(true, false)) {
            s.execute("INSERT INTO t VALUES (1)", ExecutionOptions.DEFAULT).get(10, TimeUnit.SECONDS);
            assertTrue(s.transactionPending());
            var running = stuck(s, "UPDATE t SET id = 2 WHERE id = 1 /* " + WAIT + " */");
            s.cancel();
            s.forceClose().get(10, TimeUnit.SECONDS);
            DatabaseException error = failure(running);
            assertTrue(error.getMessage().contains("transazione aperta sono andate perse"), error.getMessage());
            assertEquals(1, waits.get(), "la modifica interrotta non si ripete");
            assertFalse(s.transactionPending(), "nessuna transazione sulla connessione nuova");
            assertEquals(java.util.List.of(), s.transactionLog());
            assertFalse(s.isAutoCommit(), "la connessione nuova ha le impostazioni di prima");
            assertEquals(1L, one(s));
            assertEquals(0, count(), "la riga non confermata non c'è");
        }
    }

    @Test
    void siRiapreAncheConLaRiconnessioneAutomaticaSpenta() throws Exception {
        try (DatabaseSession s = session(false, true)) {
            var running = stuck(s, "SELECT '" + WAIT + "'");
            s.forceClose().get(10, TimeUnit.SECONDS);
            assertTrue(failure(running).getMessage().contains("ed è stata riaperta"));
            assertEquals(1, waits.get());
            assertEquals(1L, one(s));
            assertEquals(1, reopened.get());
        }
    }

    @Test
    void senzaIstruzioniInCorsoLaConnessioneSiRiapreESiUsa() throws Exception {
        try (DatabaseSession s = session(true, true)) {
            s.forceClose().get(10, TimeUnit.SECONDS);
            assertEquals(1, reopened.get());
            assertEquals(1L, one(s));
            s.execute("INSERT INTO t VALUES (7)", ExecutionOptions.DEFAULT).get(10, TimeUnit.SECONDS);
            assertEquals(1, count());
        }
    }

    @Test
    void seLaRiaperturaFallisceLaRitentaLaProssimaIstruzione() throws Exception {
        try (DatabaseSession s = session(false, true)) {
            failingOpens.set(1);
            var running = stuck(s, "SELECT '" + WAIT + "'");
            s.forceClose().get(10, TimeUnit.SECONDS);
            DatabaseException error = failure(running);
            assertTrue(error.getMessage().contains("chiusa su richiesta."), error.getMessage());
            assertFalse(error.getMessage().contains("riaperta"), error.getMessage());
            assertEquals(1L, one(s), "la prossima istruzione riapre la connessione");
            assertEquals(2, reopened.get());
            assertEquals(1, waits.get());
        }
    }

    /** Il minimo per una sessione su H2 in memoria. */
    private static final class DeafPlugin implements DatabasePlugin {
        @Override
        public String id() {
            return "sorda";
        }

        @Override
        public String displayName() {
            return "Sorda";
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
            return "jdbc:h2:mem:sorda";
        }
    }
}
