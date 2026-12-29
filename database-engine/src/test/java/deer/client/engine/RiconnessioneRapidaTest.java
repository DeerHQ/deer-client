package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabaseException;
import deer.client.db.ExecutionResult;
import deer.client.drivers.DriverLibrary;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.h2.tools.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Riconnessione rapida (voce 13): una connessione caduta si riconosce presto
 * e si riapre senza interrompere un'istruzione se la caduta è rilevata prima
 * dell'invio. Tra il driver e un server H2 c'è un inoltro TCP che si rompe a comando: «reset»
 * chiude le socket, «buco nero» smette di inoltrare tenendole aperte.
 * Le righe {@code MISURA} danno i tempi o i viaggi. Dove si può si verificano
 * conteggi; i limiti di tempo rimasti sono larghi, per non dipendere dalla
 * velocità della macchina della CI.
 */
class RiconnessioneRapidaTest {
    @TempDir
    Path dir;
    private Server h2;
    private Relay relay;

    @BeforeEach
    void avvia() throws Exception {
        h2 = startH2(dir);
        relay = new Relay(h2.getPort());
    }

    /**
     * Avvia il server H2 su una porta libera. H2 ascolta su tutti gli
     * indirizzi: se un altro processo ascolta già su 127.0.0.1 alla stessa
     * porta, le connessioni vanno a lui. Si prova la porta e, se non risponde
     * H2, se ne prende un'altra.
     */
    static Server startH2(Path dir) throws Exception {
        SQLException last = null;
        for (int attempt = 0; attempt < 5; attempt++) {
            Server server = Server.createTcpServer("-tcpPort", "0", "-ifNotExists", "-baseDir", dir.toString())
                    .start();
            try {
                java.sql.DriverManager.getConnection("jdbc:h2:tcp://127.0.0.1:" + server.getPort() + "/./prova",
                        "sa", "").close();
                return server;
            } catch (SQLException e) {
                last = e;
                server.stop();
            }
        }
        throw last;
    }

    @AfterEach
    void ferma() {
        relay.close();
        h2.stop();
    }

    private ConnectionProfile profile(boolean autoReconnect, boolean autoCommit, int keepAliveSeconds) {
        return new ConnectionProfile("r", "relay", "h2", "127.0.0.1", relay.port(), "", "sa",
                "jdbc:h2:tcp://127.0.0.1:" + relay.port() + "/./prova", Map.of(), Environment.DEV, "", false,
                autoCommit, false, ConnectionOptions.DEFAULTS.withKeepAlive(keepAliveSeconds, autoReconnect));
    }

    private DatabaseSession open(boolean autoReconnect, boolean autoCommit) throws Exception {
        return open(profile(autoReconnect, autoCommit, 0));
    }

    private DatabaseSession open(ConnectionProfile profile) throws Exception {
        var s = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(profile, null);
        s.execute("CREATE TABLE IF NOT EXISTS t (id INT)", ExecutionOptions.DEFAULT).get(30, TimeUnit.SECONDS);
        if (!profile.autoCommit()) {
            s.commit().get(30, TimeUnit.SECONDS);
        }
        return s;
    }

    private static long count(DatabaseSession s) throws Exception {
        var r = (ExecutionResult.Rows) s.execute("SELECT COUNT(*) FROM t", ExecutionOptions.DEFAULT)
                .get(30, TimeUnit.SECONDS);
        return ((Number) r.rows().getFirst().getFirst()).longValue();
    }

    /** Esegue, stampa il tempo e restituisce il risultato o l'errore. */
    private static Outcome misura(String label, Callable<?> c) {
        long start = System.nanoTime();
        Object value = null;
        Throwable error = null;
        try {
            value = c.call();
        } catch (ExecutionException | CompletionException e) {
            error = e.getCause();
        } catch (Exception e) {
            error = e;
        }
        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        System.out.println("MISURA " + label + " ms=" + ms + " esito="
                + (error == null ? "ok" : "errore: " + error.getMessage()).replace('\n', ' '));
        return new Outcome(value, error, ms);
    }

    private record Outcome(Object value, Throwable error, long millis) {
    }

    @Test
    void unaLetturaSuUnaConnessioneResettataSiRiaprePrimaDellInvio() throws Exception {
        try (var s = open(true, true)) {
            s.validateAfterIdle(Duration.ZERO);
            int before = relay.accepted();
            relay.reset();
            var out = misura("dopo lettura dopo reset", () -> count(s));
            assertNull(out.error(), String.valueOf(out.error()));
            assertEquals(0L, out.value());
            assertTrue(relay.accepted() > before, "la lettura è passata da una connessione nuova");
            assertTrue(out.millis() < 15_000, "durata " + out.millis() + " ms");
        }
    }

    @Test
    void unaScritturaDopoUnResetNonSiRipeteELErroreLoDice() throws Exception {
        try (var s = open(true, true)) {
            relay.reset();
            var out = misura("dopo scrittura dopo reset", () -> s.execute("INSERT INTO t VALUES (1)",
                    ExecutionOptions.DEFAULT).get(30, TimeUnit.SECONDS));
            var e = assertInstanceOf(DatabaseException.class, out.error());
            assertTrue(e.getMessage().contains("non è stata eseguita di nuovo"), e.getMessage());
            assertEquals(0, count(s), "la scrittura non è stata ripetuta, e la sessione funziona di nuovo");
        }
    }

    @Test
    void unaTransazionePersaSiDiceELaLetturaNonSiRipete() throws Exception {
        try (var s = open(true, false)) {
            s.execute("INSERT INTO t VALUES (1)", ExecutionOptions.DEFAULT).get(30, TimeUnit.SECONDS);
            assertTrue(s.hasOpenTransaction());
            relay.reset();
            var out = misura("dopo lettura con transazione aperta dopo reset", () -> count(s));
            var e = assertInstanceOf(DatabaseException.class, out.error());
            assertTrue(e.getMessage().contains("transazione aperta sono andate perse"), e.getMessage());
            assertFalse(s.hasOpenTransaction());
            assertEquals(0, count(s), "la riga non confermata è persa, la sessione legge di nuovo");
        }
    }

    @Test
    void senzaRiconnessioneAutomaticaLaSessioneNonSiRiapre() throws Exception {
        try (var s = open(false, true)) {
            relay.reset();
            var out = misura("dopo lettura senza riconnessione automatica", () -> count(s));
            assertInstanceOf(DatabaseException.class, out.error());
            var again = misura("dopo seconda lettura senza riconnessione automatica", () -> count(s));
            assertInstanceOf(DatabaseException.class, again.error(), "la riconnessione resta una scelta del profilo");
        }
    }

    /** Chi tiene la sessione lo sa una volta sola, e un errore qualunque non è una caduta. */
    @Test
    void senzaRiconnessioneAutomaticaLaCadutaSiDiceUnaVoltaSola() throws Exception {
        List<Boolean> lost = new CopyOnWriteArrayList<>();
        try (var s = open(false, false)) {
            s.onConnectionLost(lost::add);
            misura("istruzione sbagliata", () -> s.execute("SELEC 1", ExecutionOptions.DEFAULT)
                    .get(30, TimeUnit.SECONDS));
            assertEquals(List.of(), lost);
            s.execute("INSERT INTO t VALUES (1)", ExecutionOptions.DEFAULT).get(30, TimeUnit.SECONDS);
            relay.reset();
            misura("prima lettura dopo la caduta", () -> count(s));
            misura("seconda lettura dopo la caduta", () -> count(s));
        }
        assertEquals(List.of(true), lost, "una volta, e la transazione aperta è persa");
    }

    @Test
    void conLaRiconnessioneAutomaticaLaCadutaNonSiDice() throws Exception {
        List<Boolean> lost = new CopyOnWriteArrayList<>();
        try (var s = open(true, true)) {
            s.onConnectionLost(lost::add);
            // Se il controllo rileva la caduta prima dell'invio, la query parte sulla nuova connessione.
            s.validateAfterIdle(Duration.ZERO);
            int before = relay.accepted();
            relay.reset();
            assertEquals(0, count(s));
            assertTrue(relay.accepted() > before);
        }
        assertEquals(List.of(), lost);
    }

    @Test
    void seLaCadutaSiScopreDuranteLaQueryLaSessioneSiRiapreMaLesitoRestaIncerto() throws Exception {
        List<Boolean> lost = new CopyOnWriteArrayList<>();
        try (var s = open(true, true)) {
            s.onConnectionLost(lost::add);
            int before = relay.accepted();
            relay.reset();
            var out = misura("caduta durante la query", () -> count(s));
            var error = assertInstanceOf(DatabaseException.class, out.error());
            assertTrue(error.getMessage().contains("esito è incerto"), error.getMessage());
            assertTrue(relay.accepted() > before);
            assertEquals(0, count(s));
        }
        assertEquals(List.of(), lost);
    }

    /** L'editor cerca prima la tabella d'origine: se la caduta si scopre lì, la lettura non è mai partita. */
    @Test
    void seLaCadutaSiScopreCercandoLaTabellaLaLetturaSiFaUnaVolta() throws Exception {
        try (var s = open(true, true)) {
            int before = relay.accepted();
            relay.reset();
            var out = misura("caduta cercando la tabella", () -> s.execute("SELECT id FROM t",
                    ExecutionOptions.DEFAULT.withLocateTable(true)).get(30, TimeUnit.SECONDS));
            assertNull(out.error(), String.valueOf(out.error()));
            var rows = assertInstanceOf(ExecutionResult.Rows.class, out.value());
            assertEquals(List.of(), rows.rows());
            assertTrue(rows.origin() != null, "la tabella d'origine si cerca di nuovo");
            assertTrue(relay.accepted() > before);
        }
    }

    @Test
    void iMetadatiSiRiapronoDaSoliDopoUnReset() throws Exception {
        try (var s = open(false, true)) {
            s.metadata().roots().get(30, TimeUnit.SECONDS);
            relay.reset();
            var out = misura("dopo metadati dopo reset", () -> s.metadata().roots().get(30, TimeUnit.SECONDS));
            assertNull(out.error(), String.valueOf(out.error()));
            assertFalse(((List<?>) out.value()).isEmpty());
        }
    }

    @Test
    void unaConnessioneMutaSiRiconosceDopoLInattivitaEntroPochiSecondi() throws Exception {
        try (var s = open(true, true)) {
            s.validateAfterIdle(Duration.ofMillis(200));
            relay.blackhole();
            Thread.sleep(300);
            var out = misura("dopo lettura dopo buco nero", () -> count(s));
            assertNull(out.error(), String.valueOf(out.error()));
            assertEquals(0L, out.value());
            assertTrue(out.millis() < 15_000, "durata " + out.millis() + " ms");
        }
    }

    @Test
    void leLettureUnaDopoLAltraNonProvanoLaConnessione() throws Exception {
        try (var s = open(true, true)) {
            int before = relay.accepted();
            long start = System.nanoTime();
            for (int i = 0; i < 200; i++) {
                s.execute("SELECT 1", ExecutionOptions.DEFAULT).get(30, TimeUnit.SECONDS);
            }
            System.out.println("MISURA dopo 200 letture di fila ms="
                    + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
            assertEquals(before, relay.accepted(), "nessuna riconnessione");
        }
    }

    /** Il tempo di una chiamata, in millisecondi. */
    private static long millis(Callable<?> c) throws Exception {
        long start = System.nanoTime();
        c.call();
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    /**
     * Si contano le prove e i viaggi al server, non i millisecondi: su una
     * macchina carica una pausa vera tra il keep-alive e la query basta a far
     * scadere una soglia breve. Con la soglia a zero ogni lettura è «dopo
     * un'inattività», e il keep-alive ogni 60 secondi non parte da sé durante
     * la prova: lo fa solo {@code ping()}.
     */
    @Test
    void dopoIlKeepAliveLaPrimaQueryNonProvaLaConnessione() throws Exception {
        try (var s = open(profile(true, true, 60))) {
            s.validateAfterIdle(Duration.ZERO);
            // La prima SELECT della sessione fa dei viaggi in più: non si conta.
            count(s);

            int validations = s.validations();
            int trips = relay.trips();
            count(s);
            int withProbe = relay.trips() - trips;
            assertEquals(validations + 1, s.validations(), "senza keep-alive la connessione si prova");

            s.ping().get(30, TimeUnit.SECONDS);
            validations = s.validations();
            trips = relay.trips();
            count(s);
            int afterKeepAlive = relay.trips() - trips;
            System.out.println("MISURA prima query dopo inattività: con prova viaggi=" + withProbe
                    + ", subito dopo il keep-alive viaggi=" + afterKeepAlive);
            assertEquals(validations, s.validations(), "il keep-alive appena riuscito evita la prova");
            assertTrue(afterKeepAlive < withProbe,
                    "senza la prova ci sono meno viaggi: " + afterKeepAlive + " contro " + withProbe);
        }
    }

    @Test
    void laConnessioneDeiMetadatiPreparataNonAllungaLaPrimaLettura() throws Exception {
        relay.delay(40);
        long cold;
        try (var s = open(true, true)) {
            cold = millis(() -> s.metadata().roots().get(30, TimeUnit.SECONDS));
        }
        long warm;
        try (var s = open(true, true)) {
            s.metadata().warmUp().get(30, TimeUnit.SECONDS);
            warm = millis(() -> s.metadata().roots().get(30, TimeUnit.SECONDS));
        }
        System.out.println("MISURA prima lettura dei metadati: senza preparazione ms=" + cold
                + ", con la connessione preparata ms=" + warm);
        assertTrue(warm + 80 < cold, "la connessione preparata toglie l'apertura: " + warm + " contro " + cold
                + " ms");
    }

    @Test
    void gliErroriDiConnessioneSiRiconoscono() {
        assertTrue(ConnectionHealth.isConnectionError(new SQLException("x", "08006")));
        assertTrue(ConnectionHealth.isConnectionError(new java.sql.SQLRecoverableException("x")));
        assertTrue(ConnectionHealth.isConnectionError(new RuntimeException(
                new java.sql.SQLTransientConnectionException("x"))));
        assertTrue(ConnectionHealth.isConnectionError(DatabaseException.of(new SQLException("x", "08001"))));
        assertFalse(ConnectionHealth.isConnectionError(new SQLException("sintassi", "42000")));
        assertFalse(ConnectionHealth.isConnectionError(new SQLException("senza stato")));
    }

    /**
     * Un inoltro TCP tra il driver e il server H2, che si può rompere in due
     * modi: «reset» chiude le socket aperte, «buco nero» smette di inoltrare
     * ma le tiene aperte. Le connessioni nuove passano sempre.
     */
    static final class Relay implements AutoCloseable {
        private final ServerSocket server;
        private final int target;
        private final List<Pair> pairs = new CopyOnWriteArrayList<>();
        private final java.util.concurrent.atomic.AtomicInteger accepted = new java.util.concurrent.atomic.AtomicInteger();
        private final java.util.concurrent.atomic.AtomicInteger trips = new java.util.concurrent.atomic.AtomicInteger();
        /** Il ritardo di ogni pezzo inoltrato, in una direzione: metà del tempo di andata e ritorno. */
        private volatile int delayMillis;

        private static final class Pair {
            final Socket client;
            final Socket upstream;
            volatile boolean hole;
            /** Vero se l'ultimo pezzo passato veniva dal client. */
            private boolean clientSpoke;

            Pair(Socket client, Socket upstream) {
                this.client = client;
                this.upstream = upstream;
            }

            void close() {
                try {
                    client.setSoLinger(true, 0);
                } catch (IOException ignored) {
                    // Già chiusa.
                }
                closeQuietly(client);
                closeQuietly(upstream);
            }
        }

        Relay(int target) throws IOException {
            this.target = target;
            this.server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            Thread.ofPlatform().daemon().name("relay-accept").start(this::acceptLoop);
        }

        /** Le connessioni accettate finora. */
        int accepted() {
            return accepted.get();
        }

        /**
         * I viaggi finora: le volte che un client ha ripreso a parlare dopo il
         * server, o per la prima volta. Si contano i cambi di direzione, non i
         * pezzi letti, che TCP può spezzare o unire.
         */
        int trips() {
            return trips.get();
        }

        private void seen(Pair p, boolean fromClient) {
            synchronized (p) {
                if (fromClient && !p.clientSpoke) {
                    trips.incrementAndGet();
                }
                p.clientSpoke = fromClient;
            }
        }

        int port() {
            return server.getLocalPort();
        }

        /** Chiude tutte le connessioni aperte, come un reset della rete. */
        void reset() {
            for (Pair p : pairs) {
                pairs.remove(p);
                p.close();
            }
        }

        /** Ritarda ogni pezzo inoltrato di {@code millis}, in tutte e due le direzioni: una rete lontana. */
        void delay(int millis) {
            this.delayMillis = millis;
        }

        /** Le connessioni aperte smettono di passare dati, ma restano aperte. */
        void blackhole() {
            for (Pair p : pairs) {
                p.hole = true;
            }
        }

        private void acceptLoop() {
            while (!server.isClosed()) {
                try {
                    Socket client = server.accept();
                    Socket upstream = new Socket(InetAddress.getLoopbackAddress(), target);
                    Pair p = new Pair(client, upstream);
                    pairs.add(p);
                    accepted.incrementAndGet();
                    Thread.ofPlatform().daemon().start(() -> pump(p, client, upstream));
                    Thread.ofPlatform().daemon().start(() -> pump(p, upstream, client));
                } catch (IOException e) {
                    return;
                }
            }
        }

        private void pump(Pair p, Socket from, Socket to) {
            byte[] buf = new byte[8192];
            try (InputStream in = from.getInputStream(); OutputStream out = to.getOutputStream()) {
                int n;
                while ((n = in.read(buf)) >= 0) {
                    if (!p.hole) {
                        int d = delayMillis;
                        if (d > 0) {
                            try {
                                Thread.sleep(d);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                return;
                            }
                        }
                        // Prima di inoltrare: la risposta non può essere contata prima della domanda.
                        seen(p, from == p.client);
                        out.write(buf, 0, n);
                        out.flush();
                    }
                }
            } catch (IOException e) {
                // La socket è chiusa.
            } finally {
                if (!p.hole) {
                    pairs.remove(p);
                    p.close();
                }
            }
        }

        private static void closeQuietly(Socket s) {
            try {
                s.close();
            } catch (IOException ignored) {
                // Già chiusa.
            }
        }

        @Override
        public void close() {
            closeQuietly2(server);
            for (Pair p : pairs) {
                p.close();
            }
        }

        private static void closeQuietly2(ServerSocket s) {
            try {
                s.close();
            } catch (IOException ignored) {
                // Già chiusa.
            }
        }
    }
}
