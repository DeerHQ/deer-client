package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.ProxySettings;
import deer.client.core.Secret;
import deer.client.core.SshSettings;
import deer.client.db.DatabaseException;
import deer.client.drivers.DriverLibrary;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.h2.tools.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Il tempo d'apertura e l'annullamento, verso un server che accetta la
 * connessione TCP e poi non risponde più: come un host irraggiungibile, ma
 * senza dipendere dalla rete della macchina che prova.
 */
class AperturaConnessioneTest {
    @TempDir
    Path dir;
    private Blackhole hole;

    @BeforeEach
    void start() throws IOException {
        hole = new Blackhole();
    }

    @AfterEach
    void stop() throws IOException {
        hole.close();
    }

    private ConnectionFactory factory() {
        var f = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        f.setKnownHostsFile(dir.resolve("known_hosts"));
        f.setHostKeyPrompt((host, port, type, fingerprint) -> true);
        return f;
    }

    private static ConnectionProfile h2(int port, ConnectionOptions options) {
        return h2("127.0.0.1", port, options);
    }

    private static ConnectionProfile h2(String host, int port, ConnectionOptions options) {
        return new ConnectionProfile("muto", "muto", "h2", host, port, "", "sa",
                "jdbc:h2:tcp://" + host + ":" + port + "/./prova", Map.of(), Environment.DEV, "", false, true, false, options);
    }

    private static ConnectionOptions timeout(int seconds) {
        return ConnectionOptions.DEFAULTS.withConnectTimeout(seconds);
    }

    /** Il tempo, in millisecondi, che impiega l'apertura a fallire, e l'errore. */
    private record Outcome(long millis, Throwable error) {}

    private static Outcome measure(TransazioniSmartTest.ThrowingRunnable r) {
        long start = System.nanoTime();
        Throwable e = TransazioniSmartTest.catchIt(r);
        return new Outcome(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), e);
    }

    @Test
    void unServerCheNonRispondeSiAbbandonaAlloScadereDelTempoDelProfilo() {
        var out = measure(() -> factory().open(h2(hole.port(), timeout(1)), null));
        assertInstanceOf(DatabaseException.class, out.error());
        assertFalse(ConnectCancelledException.is(out.error()), "scadere non è annullare");
        assertTrue(out.error().getMessage().contains("1 secondi"), out.error().getMessage());
        assertTrue(out.millis() >= 900 && out.millis() < 5_000, "durata " + out.millis() + " ms");
        assertTrue(hole.allClosedWithin(Duration.ofSeconds(5)), "la connessione a metà si chiude");
    }

    @Test
    void ilTempoPredefinitoValeQuandoIlProfiloNonNeChiedeUno() {
        var f = factory();
        f.setDefaultConnectTimeout(Duration.ofSeconds(1));
        assertEquals(Duration.ofSeconds(1), f.connectTimeout(h2(hole.port(), ConnectionOptions.DEFAULTS)));
        assertEquals(Duration.ofSeconds(7), f.connectTimeout(h2(hole.port(), timeout(7))));
        var out = measure(() -> f.test(h2(hole.port(), ConnectionOptions.DEFAULTS), null, null));
        assertInstanceOf(DatabaseException.class, out.error());
        assertTrue(out.millis() < 5_000, "durata " + out.millis() + " ms");
    }

    @Test
    void annullareFermaSubitoLAperturaEChiudeLaSocketAMeta() throws Exception {
        var attempt = new ConnectAttempt();
        var f = factory();
        CompletableFuture<Outcome> running = CompletableFuture.supplyAsync(() -> measure(() ->
                f.open(h2(hole.port(), timeout(60)), null, null, attempt)));
        assertTrue(hole.awaitAccepted(Duration.ofSeconds(10)), "il driver ha aperto la connessione TCP");
        long start = System.nanoTime();
        assertTrue(attempt.cancel());
        Outcome out = running.get(10, TimeUnit.SECONDS);
        long afterCancel = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertTrue(ConnectCancelledException.is(out.error()), String.valueOf(out.error()));
        assertTrue(afterCancel < 2_000, "dopo l'annullamento passano " + afterCancel + " ms");
        assertTrue(hole.allClosedWithin(Duration.ofSeconds(5)), "la socket a metà si chiude");
        assertFalse(attempt.cancel(), "annullare due volte non fa niente");
    }

    @Test
    void dopoUnAnnullamentoLoStessoProfiloSiApre() throws Exception {
        Server h2 = Server.createTcpServer("-tcpPort", "0", "-ifNotExists", "-baseDir", dir.toString()).start();
        try {
            var f = factory();
            var cancelled = new ConnectAttempt();
            cancelled.cancel();
            var e = TransazioniSmartTest.catchIt(() -> f.open(h2(h2.getPort(), timeout(5)), null, null, cancelled));
            assertTrue(ConnectCancelledException.is(e), String.valueOf(e));
            try (var s = f.open(h2(h2.getPort(), timeout(5)), null, null, new ConnectAttempt())) {
                assertFalse(s.profile().name().isEmpty());
            }
        } finally {
            h2.stop();
        }
    }

    @Test
    void ilTunnelSshVersoUnServerMutoRispettaIlTempo() {
        var ssh = new SshSettings(true, "127.0.0.1", hole.port(), "ada", SshSettings.SshAuth.PASSWORD, "", false);
        var out = measure(() -> factory().test(h2(9, timeout(1).withSsh(ssh)), null, Secret.of("x")));
        assertInstanceOf(DatabaseException.class, out.error());
        assertTrue(out.millis() < 5_000, "durata " + out.millis() + " ms");
        assertTrue(hole.allClosedWithin(Duration.ofSeconds(5)), "la connessione SSH a metà si chiude");
    }

    @Test
    void annullareDuranteIlTunnelSshChiudeLaConnessioneAlServerSsh() throws Exception {
        var ssh = new SshSettings(true, "127.0.0.1", hole.port(), "ada", SshSettings.SshAuth.PASSWORD, "", false);
        var attempt = new ConnectAttempt();
        var f = factory();
        CompletableFuture<Outcome> running = CompletableFuture.supplyAsync(() -> measure(() ->
                f.open(h2(9, timeout(60).withSsh(ssh)), null, Secret.of("x"), attempt)));
        assertTrue(hole.awaitAccepted(Duration.ofSeconds(10)));
        attempt.cancel();
        Outcome out = running.get(10, TimeUnit.SECONDS);
        assertTrue(ConnectCancelledException.is(out.error()), String.valueOf(out.error()));
        assertTrue(hole.allClosedWithin(Duration.ofSeconds(5)), "la connessione SSH a metà si chiude");
    }

    @Test
    void ilProxySocksMutoRispettaIlTempo() {
        var proxy = new ProxySettings(true, "127.0.0.1", hole.port());
        var out = measure(() -> factory().test(h2(9, timeout(1).withProxy(proxy)), null, null));
        assertInstanceOf(DatabaseException.class, out.error());
        assertTrue(out.millis() < 5_000, "durata " + out.millis() + " ms");
        assertTrue(hole.allClosedWithin(Duration.ofSeconds(5)), "la connessione al proxy si chiude");
    }

    @Test
    void unIndirizzoNonInstradabileSiAbbandonaEntroIlTempo() {
        var out = measure(() -> factory().test(h2("10.255.255.1", 9092, timeout(1)), null, null));
        assertInstanceOf(DatabaseException.class, out.error());
        assertTrue(out.millis() < 5_000, "durata " + out.millis() + " ms");
    }

    /** Accetta le connessioni e non risponde mai; ricorda chi è ancora collegato. */
    private static final class Blackhole implements AutoCloseable {
        private final ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        private final List<Socket> accepted = new CopyOnWriteArrayList<>();

        Blackhole() throws IOException {
            Thread.ofVirtual().start(() -> {
                while (!server.isClosed()) {
                    try {
                        accepted.add(server.accept());
                    } catch (IOException e) {
                        return;
                    }
                }
            });
        }

        int port() {
            return server.getLocalPort();
        }

        boolean awaitAccepted(Duration max) throws InterruptedException {
            long end = System.nanoTime() + max.toNanos();
            while (accepted.isEmpty() && System.nanoTime() < end) {
                Thread.sleep(20);
            }
            return !accepted.isEmpty();
        }

        /** Vero se ogni connessione accettata è stata chiusa dall'altra parte entro il tempo. */
        boolean allClosedWithin(Duration max) {
            long end = System.nanoTime() + max.toNanos();
            for (Socket s : accepted) {
                try {
                    int left = (int) Math.max(1, TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime()));
                    s.setSoTimeout(left);
                    while (s.getInputStream().read() >= 0) {
                        // Scarta ciò che il client manda prima di chiudere.
                    }
                } catch (IOException e) {
                    if (e instanceof java.net.SocketTimeoutException) {
                        return false;
                    }
                }
            }
            return true;
        }

        @Override
        public void close() throws IOException {
            server.close();
            for (Socket s : accepted) {
                s.close();
            }
        }
    }
}
