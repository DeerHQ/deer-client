package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabasePlugin;
import deer.client.driver.h2.H2Plugin;
import deer.client.drivers.DriverLibrary;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.h2.tools.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Una query d'avvio ferma su un lock, con «Annulla» e con il timeout: dopo
 * che il lock si libera, i dati si controllano da un'altra sessione. Su H2 in memoria.
 */
class AvvioAnnullatoTest {
    private static final String UPDATE = "UPDATE conteggio SET valore = valore + 1 WHERE id = 1";
    /** Un SET dopo una modifica: nessuna transazione, ogni istruzione si conferma da sé. */
    private static final String[] MIXED = {"INSERT INTO conteggio VALUES (2, 0)", "SET @prova = 1", UPDATE};

    @TempDir
    Path dir;
    private String url;
    private Connection holder;

    @BeforeEach
    void start() throws SQLException {
        url = "jdbc:h2:mem:avvio-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=30000";
        holder = DriverManager.getConnection(url, "sa", "");
        try (Statement st = holder.createStatement()) {
            st.execute("CREATE TABLE conteggio (id INT PRIMARY KEY, valore INT NOT NULL)");
            st.execute("INSERT INTO conteggio VALUES (1, 0)");
        }
    }

    @AfterEach
    void stop() throws SQLException {
        try (Statement st = holder.createStatement()) {
            holder.rollback();
            st.execute("SHUTDOWN");
        } finally {
            holder.close();
        }
    }

    private void lock() throws SQLException {
        holder.setAutoCommit(false);
        try (Statement st = holder.createStatement()) {
            st.executeQuery("SELECT id FROM conteggio WHERE id = 1 FOR UPDATE").close();
        }
    }

    /** Il valore visto da un'altra sessione, dopo aver liberato il lock. */
    private int valueAfterRelease() throws Exception {
        holder.rollback();
        // Il tempo, a un'istruzione rimasta in attesa, di finire.
        Thread.sleep(500);
        try (Connection other = DriverManager.getConnection(url, "sa", "");
                Statement st = other.createStatement();
                ResultSet rows = st.executeQuery("SELECT valore FROM conteggio WHERE id = 1")) {
            rows.next();
            return rows.getInt(1);
        }
    }

    private ConnectionFactory factory() {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
    }

    private ConnectionProfile profile(boolean autoCommit, int timeoutSeconds, String... startup) {
        ConnectionOptions o = ConnectionOptions.DEFAULTS.withStartup(List.of(startup), "", "")
                .withConnectTimeout(timeoutSeconds);
        return new ConnectionProfile("avvio", "avvio", "h2", "localhost", 0, "", "sa", url, Map.of(),
                Environment.DEV, "", false, autoCommit, false, o);
    }

    private Throwable cancelWhileRunning(ConnectionProfile p) throws Exception {
        return cancelWhileRunning(p, new ConnectAttempt());
    }

    private Throwable cancelWhileRunning(ConnectionProfile p, ConnectAttempt attempt) throws Exception {
        var f = factory();
        CompletableFuture<Throwable> running = CompletableFuture.supplyAsync(() -> TransazioniSmartTest.catchIt(
                () -> f.open(p, null, null, attempt)));
        // L'istruzione è sul lock: finisce solo se la si ferma.
        Thread.sleep(2000);
        assertFalse(running.isDone(), "l'apertura aspetta il lock");
        assertTrue(attempt.cancel());
        Throwable error = running.get(20, TimeUnit.SECONDS);
        assertTrue(ConnectCancelledException.is(error), String.valueOf(error));
        return error;
    }

    @Test
    void annullareNonLasciaLaScritturaDopoIlRilascioDelLock() throws Exception {
        lock();
        Throwable error = cancelWhileRunning(profile(true, 60, UPDATE));
        assertTrue(ConnectCancelledException.warning(error).isEmpty(), "la transazione non è stata confermata");
        assertEquals(0, valueAfterRelease());
    }

    @Test
    void ilTimeoutNonLasciaLaScritturaDopoIlRilascioDelLock() throws Exception {
        lock();
        Throwable error = TransazioniSmartTest.catchIt(() -> factory().open(profile(true, 2, UPDATE), null));
        assertTrue(error.getMessage().contains("2 secondi"), error.getMessage());
        assertFalse(error.getMessage().contains("controlla il database"), error.getMessage());
        assertEquals(0, valueAfterRelease());
    }

    @Test
    void conUnaScritturaFuoriDaUnaTransazioneLAnnullamentoAvvisa() throws Exception {
        lock();
        var attempt = new ConnectAttempt();
        Throwable error = cancelWhileRunning(profile(true, 60, MIXED), attempt);
        assertEquals(EngineProblem.STARTUP_CANCELLED_UNCERTAIN,
                ConnectCancelledException.warning(error).orElseThrow().code());
        assertTrue(attempt.startupWarning().isPresent(), "lo sa anche chi ha annullato");
    }

    @Test
    void dopoUnSetLeModificheDiRigheStannoInTransazione() throws Exception {
        lock();
        Throwable error = cancelWhileRunning(profile(true, 60, "SET @prova = 1",
                "INSERT INTO conteggio VALUES (2, 0)", UPDATE));
        assertTrue(ConnectCancelledException.warning(error).isEmpty(), "la transazione non è stata confermata");
        assertEquals(0, valueAfterRelease());
        try (Statement st = holder.createStatement();
                ResultSet rows = st.executeQuery("SELECT COUNT(*) FROM conteggio")) {
            rows.next();
            assertEquals(1, rows.getInt(1), "nemmeno la prima modifica è rimasta");
        }
    }

    @Test
    void inCommitManualeUnSetPrimaDellaModificaNonFaAvvisare() throws Exception {
        lock();
        Throwable error = cancelWhileRunning(profile(false, 60, "SET @prova = 1", "SELECT 1", UPDATE));
        assertTrue(ConnectCancelledException.warning(error).isEmpty(), "niente era stato confermato");
        assertEquals(0, valueAfterRelease());
    }

    @Test
    void unAperturaRiuscitaSaSeLeSueQueryHannoScritto() throws Exception {
        // «Annulla» può arrivare prima che la sessione sia consegnata: chi la chiude deve poterlo dire.
        var writing = new ConnectAttempt();
        factory().open(profile(true, 20, UPDATE), null, null, writing).close();
        assertEquals(EngineProblem.STARTUP_CANCELLED_UNCERTAIN, writing.startupWarning().orElseThrow().code());
        var reading = new ConnectAttempt();
        factory().open(profile(true, 20, "SET @prova = 1"), null, null, reading).close();
        assertTrue(reading.startupWarning().isEmpty());
    }

    @Test
    void unaModificaRifiutataInTransazioneSiRipeteFuori() throws Exception {
        // La chiave doppia fa da istruzione che il server ammette solo fuori da una transazione.
        H2Plugin real = new H2Plugin();
        var plugin = (DatabasePlugin) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {DatabasePlugin.class}, (p, m, args) -> {
                    if (m.getName().equals("startupRefusedInTransaction")) {
                        return "23505".equals(((SQLException) args[0]).getSQLState());
                    }
                    try {
                        return m.invoke(real, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        var f = new ConnectionFactory(new PluginRegistry(List.of(plugin)), new DriverLibrary(dir.resolve("drivers")));
        Throwable error = TransazioniSmartTest.catchIt(
                () -> f.open(profile(true, 20, UPDATE, "INSERT INTO conteggio VALUES (1, 9)"), null));
        assertTrue(error.getMessage().contains("controlla il database"), error.getMessage());
        assertEquals(1, valueAfterRelease(), "annullata, poi ripetuta e confermata una volta sola");
    }

    /**
     * Il keep-alive riapre una connessione caduta mentre una query d'avvio aspetta un lock:
     * la prima, già confermata, non si ripete a ogni giro, e l'utente lo sa alla prima istruzione.
     */
    @Test
    void ilKeepAliveNonRipeteLeQueryDAvvioELAvvisoArrivaAllUtente() throws Exception {
        keepAliveHeld(3, 60_000);
    }

    /** Lo stesso se la riapertura fallisce per un errore SQL qualunque, qui il lock scaduto, e non per il tempo. */
    @Test
    void ilKeepAliveNonRipeteLeQueryDAvvioDopoUnErroreSql() throws Exception {
        keepAliveHeld(30, 500);
    }

    private void keepAliveHeld(int connectSeconds, int lockMillis) throws Exception {
        Server h2 = RiconnessioneRapidaTest.startH2(dir);
        try (var relay = new RiconnessioneRapidaTest.Relay(h2.getPort());
                Connection direct = DriverManager.getConnection(
                        "jdbc:h2:tcp://127.0.0.1:" + h2.getPort() + "/./prova", "sa", "");
                Statement st = direct.createStatement()) {
            st.execute("CREATE TABLE a (v INT)");
            st.execute("INSERT INTO a VALUES (0)");
            st.execute("CREATE TABLE b (v INT)");
            st.execute("INSERT INTO b VALUES (0)");
            ConnectionOptions o = ConnectionOptions.DEFAULTS.withKeepAlive(3600, true)
                    .withConnectTimeout(connectSeconds)
                    .withStartup(List.of("UPDATE a SET v = v + 1", "SET @prova = 1", "UPDATE b SET v = v + 1"),
                            "", "");
            var p = new ConnectionProfile("ka", "ka", "h2", "127.0.0.1", relay.port(), "", "sa",
                    "jdbc:h2:tcp://127.0.0.1:" + relay.port() + "/./prova;LOCK_TIMEOUT=" + lockMillis, Map.of(),
                    Environment.DEV, "", false, true, false, o);
            try (DatabaseSession s = factory().open(p, null)) {
                assertEquals(1, value(st));
                direct.setAutoCommit(false);
                st.executeQuery("SELECT v FROM b FOR UPDATE").close();
                relay.reset();
                assertNotNull(TransazioniSmartTest.catchIt(() -> s.ping().get(30, TimeUnit.SECONDS)));
                assertEquals(2, value(st), "la riapertura ha confermato la prima query");
                assertNotNull(TransazioniSmartTest.catchIt(() -> s.ping().get(30, TimeUnit.SECONDS)));
                assertEquals(2, value(st), "il giro dopo non la ripete");
                Throwable told = TransazioniSmartTest.catchIt(
                        () -> s.execute("SELECT 1", ExecutionOptions.DEFAULT).get(30, TimeUnit.SECONDS));
                assertTrue(String.valueOf(told).contains("controlla il database"), String.valueOf(told));
                assertEquals(2, value(st), "l'avviso arriva prima di riaprire");
                direct.rollback();
                s.execute("SELECT 1", ExecutionOptions.DEFAULT).get(30, TimeUnit.SECONDS);
                assertEquals(3, value(st), "l'istruzione dopo riapre");
            }
        } finally {
            h2.stop();
        }
    }

    private static int value(Statement st) throws SQLException {
        try (ResultSet rows = st.executeQuery("SELECT v FROM a")) {
            rows.next();
            return rows.getInt(1);
        }
    }

    @Test
    void conUnaScritturaFuoriDaUnaTransazioneIlTimeoutAvvisa() throws Exception {
        lock();
        Throwable error = TransazioniSmartTest.catchIt(
                () -> factory().open(profile(true, 2, MIXED), null));
        assertTrue(error.getMessage().contains("controlla il database"), error.getMessage());
    }

    @Test
    void unErroreSqlAvvisaSoloSeUnaQueryPrimaHaScritto() throws Exception {
        String refused = "INSERT INTO conteggio VALUES (1, 9)";
        Throwable first = TransazioniSmartTest.catchIt(
                () -> factory().open(profile(true, 20, refused, "SET @prova = 1", UPDATE), null));
        assertFalse(first.getMessage().contains("controlla il database"), first.getMessage());
        Throwable second = TransazioniSmartTest.catchIt(
                () -> factory().open(profile(true, 20, UPDATE, "SET @prova = 1", refused), null));
        assertTrue(second.getMessage().contains("controlla il database"), second.getMessage());
        assertEquals(1, valueAfterRelease());
    }

    @Test
    void soloUnaProceduraOPiuIstruzioniPossonoFallireAMeta() {
        for (String sql : List.of("CALL aggiorna()", "UPDATE a SET v=1; UPDATE b SET v=1",
                "SET NOCOUNT ON UPDATE a SET v=v+1")) {
            assertTrue(StartupRun.mayFailHalfway(sql), sql);
        }
        for (String sql : List.of(UPDATE + ";", "CREATE TABLE x (id INT)", "SELEC sbagliata", "SET a = 1", "")) {
            assertFalse(StartupRun.mayFailHalfway(sql), sql);
        }
    }

    @Test
    void seUnaQueryDiRigheFallisceNonRestaNienteDelleAltre() throws Exception {
        Throwable error = TransazioniSmartTest.catchIt(() -> factory()
                .open(profile(true, 20, UPDATE, "INSERT INTO conteggio VALUES (1, 9)"), null));
        assertFalse(error.getMessage().contains("controlla il database"), error.getMessage());
        assertEquals(0, valueAfterRelease());
    }

    @Test
    void lAperturaRiuscitaConfermaERestaInAutoCommit() throws Exception {
        try (DatabaseSession s = factory().open(profile(true, 20, UPDATE), null)) {
            assertEquals(1, valueAfterRelease());
            assertTrue(s.isAutoCommit());
        }
    }

    @Test
    void soloLeModificheDiRigheVannoInTransazione() {
        for (String sql : List.of(UPDATE, "-- nota\ninsert into t values (1);", "DELETE FROM t")) {
            assertTrue(StartupRun.rowChange(sql), sql);
        }
        for (String sql : List.of("VACUUM", "PRAGMA foreign_keys=ON", "SET search_path = x", "USE vendite",
                "ALTER SESSION SET NLS_DATE_FORMAT='YYYY'", "CREATE DATABASE x", "UPDATE t SET a=1; VACUUM",
                "SELECT 1")) {
            assertFalse(StartupRun.rowChange(sql), sql);
        }
        assertFalse(StartupRun.mayWrite("SET search_path = x"));
        assertFalse(StartupRun.mayWrite("ALTER SESSION SET NLS_DATE_FORMAT='YYYY'"));
        assertTrue(StartupRun.mayWrite("SET GLOBAL max_connections = 10"));
        assertTrue(StartupRun.mayWrite("CALL aggiorna()"));
    }

    @Test
    void unaScritturaDopoUnSetSullaStessaRigaSiVede() {
        for (String sql : List.of("SET NOCOUNT ON; UPDATE a SET v=v+1; UPDATE b SET v=v+1",
                "SET NOCOUNT ON UPDATE a SET v=v+1", "USE vendite; DELETE FROM a", "RESET ALL; CALL f()",
                "ALTER SESSION SET x=1; INSERT INTO a VALUES (1)", "SET x='a\\'b'; UPDATE a SET v=1",
                "SELECT aggiorna()", "SELECT * INTO b FROM a")) {
            assertTrue(StartupRun.mayWrite(sql), sql);
        }
        for (String sql : List.of("SET NOCOUNT ON; SET LOCK_TIMEOUT 5;", "SET x = 'update'", "SHOW CREATE TABLE a",
                "SELECT 1", "")) {
            assertFalse(StartupRun.mayWrite(sql), sql);
        }
    }

    @Test
    void laTransazioneCominciaDallaPrimaModificaDiRighe() {
        assertEquals(0, StartupRun.transactionFrom(List.of(UPDATE, "SELECT 1", UPDATE)));
        assertEquals(2, StartupRun.transactionFrom(List.of("SET a = 1", "SELECT 1", UPDATE)));
        assertEquals(-1, StartupRun.transactionFrom(List.of()));
        assertEquals(-1, StartupRun.transactionFrom(List.of("SET a = 1")));
        assertEquals(-1, StartupRun.transactionFrom(List.of(UPDATE, "SET a = 1")));
        assertEquals(-1, StartupRun.transactionFrom(List.of("SET autocommit = 1", UPDATE)));
        assertEquals(-1, StartupRun.transactionFrom(List.of("VACUUM", UPDATE)));
    }

    /** Chi chiude l'app interrompe il thread che aspetta: la query si ferma lo stesso sul server. */
    @Test
    void unInterruzioneNonTagliaLAnnullamento() throws Exception {
        lock();
        var error = new CompletableFuture<Throwable>();
        var f = factory();
        Thread opening = Thread.ofPlatform().start(() -> error.complete(
                TransazioniSmartTest.catchIt(() -> f.open(profile(true, 60, MIXED), null))));
        Thread.sleep(2000);
        opening.interrupt();
        opening.interrupt();
        assertTrue(ConnectCancelledException.warning(error.get(20, TimeUnit.SECONDS)).isPresent());
        assertEquals(0, valueAfterRelease());
    }
}
