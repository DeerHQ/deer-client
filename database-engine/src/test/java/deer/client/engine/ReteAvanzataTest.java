package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.ProxySettings;
import deer.client.core.Secret;
import deer.client.core.SshHop;
import deer.client.core.SshSettings;
import deer.client.db.DatabaseException;
import deer.client.db.ExecutionResult;
import deer.client.drivers.DriverLibrary;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.forward.AcceptAllForwardingFilter;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.h2.tools.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Jump host SSH e proxy con password, veri e in locale: due server SSH di
 * Apache MINA SSHD (il jump host e il server del tunnel, ognuno con il suo
 * utente e la sua password), un server H2 in TCP come database, un proxy
 * SOCKS 5 con utente e password e un proxy HTTP {@code CONNECT} con
 * l'autenticazione Basic, scritti qui. Le password sono valori di prova.
 */
class ReteAvanzataTest {
    private static final String TARGET_PW = "prova-tunnel";
    private static final String JUMP_PW = "prova-salto";
    private static final String PROXY_PW = "prova-proxy";

    @TempDir
    Path dir;
    private SshServer target;
    private SshServer jump;
    private Server h2;
    private final AtomicInteger targetLogins = new AtomicInteger();
    private final AtomicInteger jumpLogins = new AtomicInteger();
    private final List<String> asked = new CopyOnWriteArrayList<>();

    @BeforeEach
    void start() throws Exception {
        target = sshd("target", "ada", TARGET_PW, targetLogins);
        jump = sshd("jump", "bea", JUMP_PW, jumpLogins);
        h2 = Server.createTcpServer("-tcpPort", "0", "-ifNotExists", "-baseDir", dir.toString()).start();
    }

    private SshServer sshd(String name, String user, String password, AtomicInteger logins) throws IOException {
        SshServer s = SshServer.setUpDefaultServer();
        s.setHost("127.0.0.1");
        s.setPort(0);
        s.setKeyPairProvider(new SimpleGeneratorHostKeyProvider(dir.resolve(name + ".ser")));
        s.setPasswordAuthenticator((u, p, session) -> {
            boolean ok = u.equals(user) && p.equals(password);
            if (ok) {
                logins.incrementAndGet();
            }
            return ok;
        });
        s.setForwardingFilter(AcceptAllForwardingFilter.INSTANCE);
        s.start();
        return s;
    }

    @AfterEach
    void stop() throws IOException {
        target.stop(true);
        jump.stop(true);
        h2.stop();
    }

    private ConnectionFactory factory() {
        var f = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        f.setKnownHostsFile(dir.resolve("known_hosts"));
        f.setHostKeyPrompt((host, port, type, fingerprint) -> {
            asked.add(host + ":" + port);
            return true;
        });
        return f;
    }

    private ConnectionProfile profile(ConnectionOptions options) {
        return new ConnectionProfile("rete", "rete", "h2", "localhost", h2.getPort(), "", "sa",
                "jdbc:h2:tcp://localhost:" + h2.getPort() + "/./prova", Map.of(), Environment.DEV, "", false, true,
                false, options);
    }

    private SshSettings tunnelVia(SshHop... hops) {
        return new SshSettings(true, "127.0.0.1", target.getPort(), "ada", SshSettings.SshAuth.PASSWORD, "", false,
                List.of(hops));
    }

    private SshHop jumpHop() {
        return new SshHop("127.0.0.1", jump.getPort(), "bea", SshSettings.SshAuth.PASSWORD, "", false);
    }

    private static String version(DatabaseSession s) {
        var r = (ExecutionResult.Rows) s.execute("SELECT H2VERSION()", ExecutionOptions.DEFAULT).join();
        return String.valueOf(r.rows().getFirst().getFirst());
    }

    @Test
    void ilTunnelPassaDalJumpHostOgnunoConLaSuaPasswordEChiaveControllata() throws Exception {
        var options = ConnectionOptions.DEFAULTS.withSsh(tunnelVia(jumpHop()));
        var secrets = new RouteSecrets(Secret.of(TARGET_PW), List.of(Secret.of(JUMP_PW)), null);
        try (var s = factory().openRoute(profile(options), null, secrets, new ConnectAttempt())) {
            assertFalse(version(s).isEmpty());
        }
        assertEquals(1, jumpLogins.get(), "il jump host ha autenticato il suo utente");
        assertEquals(1, targetLogins.get(), "il server del tunnel ha autenticato il suo");
        assertEquals(List.of("127.0.0.1:" + jump.getPort(), "127.0.0.1:" + target.getPort()), asked,
                "si chiede l'impronta di ogni server, con il suo nome e la sua porta");
    }

    @Test
    void unaPasswordSbagliataDelJumpHostFermaLaStradaENonArrivaAlTunnel() {
        var options = ConnectionOptions.DEFAULTS.withSsh(tunnelVia(jumpHop()));
        var secrets = new RouteSecrets(Secret.of(TARGET_PW), List.of(Secret.of("sbagliata")), null);
        var e = assertThrows(DatabaseException.class,
                () -> factory().testRoute(profile(options), null, secrets, new ConnectAttempt()));
        assertFalse(e.getMessage().contains("sbagliata"), "il messaggio non mostra la password");
        assertEquals(0, targetLogins.get(), "senza il jump host il server del tunnel non vede nessuno");
    }

    @Test
    void dueJumpHostInCatenaSiAprononoEChiudonoInsieme() throws Exception {
        // Lo stesso jump host due volte: la catena è jump → jump → tunnel.
        var options = ConnectionOptions.DEFAULTS.withSsh(tunnelVia(jumpHop(), jumpHop()));
        var secrets = new RouteSecrets(Secret.of(TARGET_PW), List.of(Secret.of(JUMP_PW), Secret.of(JUMP_PW)), null);
        ConnectionFactory f = factory();
        NetworkRoute route = f.route(profile(options), secrets);
        ConnectionProfile effective = route.effectiveProfile();
        assertEquals("127.0.0.1", effective.host());
        assertEquals(2, route.openJumps());
        route.close();
        assertEquals(0, route.openJumps(), "chiusa la strada, si chiudono anche i jump host");
        assertEquals(2, jumpLogins.get());
    }

    @Test
    void ilProxySocksConPasswordLasciaPassareSoloChiLaConosce() throws Exception {
        try (var socks = new Socks5Auth("carla", PROXY_PW)) {
            var proxy = new ProxySettings(true, "127.0.0.1", socks.port(), ProxySettings.ProxyType.SOCKS5, "carla",
                    false);
            var options = ConnectionOptions.DEFAULTS.withProxy(proxy);
            var ok = new RouteSecrets(null, List.of(), Secret.of(PROXY_PW));
            try (var s = factory().openRoute(profile(options), null, ok, new ConnectAttempt())) {
                assertFalse(version(s).isEmpty());
            }
            assertEquals("localhost:" + h2.getPort(), socks.lastTarget, "il nome lo risolve il proxy");
            assertTrue(socks.accepted.get() >= 1);
            var wrong = new RouteSecrets(null, List.of(), Secret.of("no"));
            var e = assertThrows(DatabaseException.class,
                    () -> factory().testRoute(profile(options.withConnectTimeout(5)), null, wrong, new ConnectAttempt()));
            assertFalse(e.getMessage().contains("no\""));
            assertTrue(socks.refused.get() >= 1, "il proxy ha rifiutato la password sbagliata");
        }
    }

    @Test
    void ilTunnelSshAttraversaUnProxyHttpConnectConPassword() throws Exception {
        try (var http = new HttpConnectProxy("dario", PROXY_PW)) {
            var proxy = new ProxySettings(true, "127.0.0.1", http.port(), ProxySettings.ProxyType.HTTP, "dario",
                    false);
            var options = ConnectionOptions.DEFAULTS.withSsh(tunnelVia()).withProxy(proxy);
            var secrets = new RouteSecrets(Secret.of(TARGET_PW), List.of(), Secret.of(PROXY_PW));
            try (var s = factory().openRoute(profile(options), null, secrets, new ConnectAttempt())) {
                assertFalse(version(s).isEmpty());
            }
            assertEquals("127.0.0.1:" + target.getPort(), http.lastTarget, "dal proxy passa la connessione SSH");
        }
    }

    @Test
    void unProxyHttpChePretendeLaPasswordRispondeConUnErroreChiaro() throws Exception {
        try (var http = new HttpConnectProxy("dario", PROXY_PW)) {
            var proxy = new ProxySettings(true, "127.0.0.1", http.port(), ProxySettings.ProxyType.HTTP, "", false);
            IOException e = assertThrows(IOException.class,
                    () -> ProxyConnector.connect(proxy, new char[0], "localhost", h2.getPort(), 5000));
            assertTrue(e.getMessage().contains("utente e password"), e.getMessage());
        }
    }

    @Test
    void ilDriverUsaLeSueProprietaSocksSoloPerUnProxySocksSenzaPassword() {
        var p = profile(ConnectionOptions.DEFAULTS);
        var none = new ProxySettings(true, "127.0.0.1", 1080);
        var auth = new ProxySettings(true, "127.0.0.1", 1080, ProxySettings.ProxyType.SOCKS5, "u", false);
        var http = new ProxySettings(true, "127.0.0.1", 3128, ProxySettings.ProxyType.HTTP, "", false);
        var plugin = new deer.client.db.DatabasePlugin() {
            @Override
            public String id() {
                return "x";
            }

            @Override
            public String displayName() {
                return "x";
            }

            @Override
            public int defaultPort() {
                return 1;
            }

            @Override
            public boolean fileBased() {
                return false;
            }

            @Override
            public deer.client.sql.SqlFlavor flavor() {
                return deer.client.sql.SqlFlavor.STANDARD;
            }

            @Override
            public deer.client.db.DriverSource driverSource() {
                return new deer.client.db.DriverSource.Bundled("x");
            }

            @Override
            public String jdbcUrl(ConnectionProfile profile) {
                return "";
            }

            @Override
            public Map<String, String> socksProperties(String host, int port) {
                return Map.of("socks", host + ":" + port);
            }
        };
        try (var a = new NetworkRoute(p.withOptions(p.options().withProxy(none)), plugin, null, null, null,
                java.time.Duration.ofSeconds(1), null);
                var b = new NetworkRoute(p.withOptions(p.options().withProxy(auth)), plugin, null, null, null,
                        java.time.Duration.ofSeconds(1), null);
                var c = new NetworkRoute(p.withOptions(p.options().withProxy(http)), plugin, null, null, null,
                        java.time.Duration.ofSeconds(1), null)) {
            assertEquals(Map.of("socks", "127.0.0.1:1080"), a.driverProxyProperties());
            assertEquals(Map.of(), b.driverProxyProperties(), "con la password passa dall'inoltro locale");
            assertEquals(Map.of(), c.driverProxyProperties(), "HTTP passa dall'inoltro locale");
        }
        assertEquals(3128, http.effectivePort());
        assertInstanceOf(ProxySettings.class, ProxySettings.NONE);
    }

    // ------------------------------------------------------------------ proxy di prova

    /** Un proxy che copia i byte dopo la stretta di mano scritta dalle sottoclassi. */
    private abstract static class MiniProxy implements AutoCloseable {
        final ServerSocket server;
        final AtomicInteger accepted = new AtomicInteger();
        volatile String lastTarget;

        MiniProxy() throws IOException {
            server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            Thread.ofVirtual().start(() -> {
                while (!server.isClosed()) {
                    try {
                        Socket c = server.accept();
                        Thread.ofVirtual().start(() -> serve(c));
                    } catch (IOException e) {
                        return;
                    }
                }
            });
        }

        int port() {
            return server.getLocalPort();
        }

        /** La stretta di mano: la destinazione «host:porta», o {@code null} se rifiutata. */
        abstract String handshake(DataInputStream in, OutputStream out) throws IOException;

        abstract void confirm(OutputStream out) throws IOException;

        private void serve(Socket client) {
            try (client) {
                DataInputStream in = new DataInputStream(client.getInputStream());
                OutputStream out = client.getOutputStream();
                String where = handshake(in, out);
                if (where == null) {
                    return;
                }
                lastTarget = where;
                int colon = where.lastIndexOf(':');
                try (Socket up = new Socket(where.substring(0, colon), Integer.parseInt(where.substring(colon + 1)))) {
                    confirm(out);
                    accepted.incrementAndGet();
                    Thread t = Thread.ofVirtual().start(() -> copy(in, sockOut(up)));
                    copy(up.getInputStream(), out);
                    t.join(1000);
                }
            } catch (IOException | InterruptedException e) {
                // Fine della prova.
            }
        }

        private static OutputStream sockOut(Socket s) {
            try {
                return s.getOutputStream();
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        private static void copy(InputStream in, OutputStream out) {
            byte[] b = new byte[8192];
            try {
                int n;
                while ((n = in.read(b)) >= 0) {
                    out.write(b, 0, n);
                    out.flush();
                }
            } catch (IOException e) {
                // Una parte ha chiuso.
            }
        }

        @Override
        public void close() throws IOException {
            server.close();
        }
    }

    /** SOCKS 5 che accetta solo utente e password (RFC 1929). */
    private static final class Socks5Auth extends MiniProxy {
        private final String user;
        private final String password;
        final AtomicInteger refused = new AtomicInteger();

        Socks5Auth(String user, String password) throws IOException {
            this.user = user;
            this.password = password;
        }

        @Override
        String handshake(DataInputStream in, OutputStream out) throws IOException {
            in.readUnsignedByte();
            int n = in.readUnsignedByte();
            boolean userPass = false;
            for (int i = 0; i < n; i++) {
                userPass |= in.readUnsignedByte() == 2;
            }
            if (!userPass) {
                out.write(new byte[] {5, (byte) 0xFF});
                return null;
            }
            out.write(new byte[] {5, 2});
            in.readUnsignedByte();
            String u = new String(in.readNBytes(in.readUnsignedByte()), StandardCharsets.UTF_8);
            String p = new String(in.readNBytes(in.readUnsignedByte()), StandardCharsets.UTF_8);
            if (!u.equals(user) || !p.equals(password)) {
                refused.incrementAndGet();
                out.write(new byte[] {1, 1});
                return null;
            }
            out.write(new byte[] {1, 0});
            in.readUnsignedByte();
            in.readUnsignedByte();
            in.readUnsignedByte();
            in.readUnsignedByte();
            String host = new String(in.readNBytes(in.readUnsignedByte()), StandardCharsets.UTF_8);
            int port = in.readUnsignedShort();
            return host + ":" + port;
        }

        @Override
        void confirm(OutputStream out) throws IOException {
            out.write(new byte[] {5, 0, 0, 1, 0, 0, 0, 0, 0, 0});
            out.flush();
        }
    }

    /** HTTP {@code CONNECT} con l'autenticazione Basic obbligatoria. */
    private static final class HttpConnectProxy extends MiniProxy {
        private final String expected;

        HttpConnectProxy(String user, String password) throws IOException {
            this.expected = "Basic " + Base64.getEncoder().encodeToString(
                    (user + ":" + password).getBytes(StandardCharsets.UTF_8));
        }

        @Override
        String handshake(DataInputStream in, OutputStream out) throws IOException {
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            while (!head.toString(StandardCharsets.ISO_8859_1).endsWith("\r\n\r\n")) {
                head.write(in.readUnsignedByte());
            }
            List<String> lines = head.toString(StandardCharsets.ISO_8859_1).lines().toList();
            String auth = lines.stream().filter(l -> l.startsWith("Proxy-Authorization: "))
                    .map(l -> l.substring("Proxy-Authorization: ".length())).findFirst().orElse("");
            if (!auth.equals(expected)) {
                out.write("HTTP/1.1 407 Proxy Authentication Required\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                return null;
            }
            return lines.getFirst().split(" ")[1];
        }

        @Override
        void confirm(OutputStream out) throws IOException {
            out.write("HTTP/1.1 200 Connection established\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
        }
    }
}
