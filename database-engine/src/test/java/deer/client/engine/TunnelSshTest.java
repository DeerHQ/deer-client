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
import deer.client.db.ExecutionResult;
import deer.client.drivers.DriverLibrary;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.sshd.agent.common.AbstractAgentClient;
import org.apache.sshd.agent.local.AgentImpl;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.config.keys.PublicKeyEntry;
import org.apache.sshd.common.config.keys.writer.openssh.OpenSSHKeyEncryptionContext;
import org.apache.sshd.common.config.keys.writer.openssh.OpenSSHKeyPairResourceWriter;
import org.apache.sshd.common.util.buffer.Buffer;
import org.apache.sshd.common.util.buffer.ByteArrayBuffer;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.forward.AcceptAllForwardingFilter;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.h2.tools.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tunnel SSH e proxy SOCKS veri, in locale: un server SSH di Apache MINA
 * SSHD con l'inoltro delle porte, un server H2 in TCP come database e un
 * piccolo proxy SOCKS 5 scritto qui.
 */
class TunnelSshTest {
    private static final String SSH_PASSWORD = "segreta-ssh";

    @TempDir
    Path dir;
    private SshServer sshd;
    private Server h2;
    private KeyPair clientKey;
    private final AtomicInteger sshLogins = new AtomicInteger();
    private final java.util.List<String> asked = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** La chiave pubblica che il server accetta oltre a {@code clientKey}, come riga OpenSSH senza commento. */
    private volatile String agentKeyLine;

    @BeforeEach
    void start() throws Exception {
        clientKey = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        sshd = SshServer.setUpDefaultServer();
        sshd.setHost("127.0.0.1");
        sshd.setPort(0);
        sshd.setKeyPairProvider(new SimpleGeneratorHostKeyProvider(dir.resolve("hostkey.ser")));
        sshd.setPasswordAuthenticator((user, password, session) -> {
            boolean ok = user.equals("ada") && password.equals(SSH_PASSWORD);
            if (ok) {
                sshLogins.incrementAndGet();
            }
            return ok;
        });
        sshd.setPublickeyAuthenticator((user, key, session) -> user.equals("ada")
                && (KeyUtils.compareKeys(key, clientKey.getPublic())
                        || PublicKeyEntry.toString(key).equals(agentKeyLine)));
        sshd.setForwardingFilter(AcceptAllForwardingFilter.INSTANCE);
        sshd.start();
        h2 = Server.createTcpServer("-tcpPort", "0", "-ifNotExists", "-baseDir", dir.toString()).start();
    }

    @AfterEach
    void stop() throws IOException {
        if (sshd != null) {
            sshd.stop(true);
        }
        if (h2 != null) {
            h2.stop();
        }
    }

    private ConnectionFactory factory() {
        var f = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        f.setKnownHostsFile(dir.resolve("known_hosts"));
        // L'utente delle prove si fida del server: l'impronta che vede resta in «asked».
        f.setHostKeyPrompt((host, port, type, fingerprint) -> {
            asked.add(host + ":" + port + " " + type + " " + fingerprint);
            return true;
        });
        return f;
    }

    /** Un profilo H2 in TCP verso «localhost»: senza tunnel il driver ci va diretto. */
    private ConnectionProfile profile(ConnectionOptions options) {
        return new ConnectionProfile("tun", "tunnel", "h2", "localhost", h2.getPort(), "", "sa",
                "jdbc:h2:tcp://localhost:" + h2.getPort() + "/./prova", Map.of(), Environment.DEV, "", false, true,
                false, options);
    }

    private SshSettings ssh(SshSettings.SshAuth auth, String key) {
        return new SshSettings(true, "127.0.0.1", sshd.getPort(), "ada", auth, key, false);
    }

    private static String product(DatabaseSession s) {
        var r = (ExecutionResult.Rows) s.execute("SELECT H2VERSION()", ExecutionOptions.DEFAULT).join();
        return String.valueOf(r.rows().getFirst().getFirst());
    }

    @Test
    void ilTunnelConPasswordPortaIlDriverAlDatabaseESiChiudeConLaSessione() throws Exception {
        var options = ConnectionOptions.DEFAULTS.withSsh(ssh(SshSettings.SshAuth.PASSWORD, ""));
        NetworkRoute[] seen = new NetworkRoute[1];
        try (var s = factory().open(profile(options), null, Secret.of(SSH_PASSWORD))) {
            assertFalse(product(s).isEmpty());
            s.metadata().roots().join();
            assertEquals(1, sshLogins.get(), "una sola sessione SSH per le due connessioni JDBC");
            var route = factory().route(profile(options), Secret.of(SSH_PASSWORD));
            seen[0] = route;
            ConnectionProfile effective = route.effectiveProfile();
            assertEquals("127.0.0.1", effective.host());
            assertTrue(effective.customUrl().startsWith("jdbc:h2:tcp://127.0.0.1:" + effective.port() + "/"),
                    effective.customUrl());
            int local = effective.port();
            route.close();
            assertFalse(portOpen(local), "chiusa la strada, la porta locale non ascolta più");
        }
        assertTrue(Files.readString(dir.resolve("known_hosts")).contains("127.0.0.1"),
                "la chiave del server SSH è stata registrata");
    }

    @Test
    void ilTunnelConChiavePrivataProtettaDaPassphraseFunziona() throws Exception {
        Path key = dir.resolve("id_rsa");
        var ctx = new OpenSSHKeyEncryptionContext();
        ctx.setPassword("frase segreta");
        ctx.setCipherName("AES");
        ctx.setCipherMode("CTR");
        ctx.setCipherType("256");
        try (OutputStream out = Files.newOutputStream(key)) {
            OpenSSHKeyPairResourceWriter.INSTANCE.writePrivateKey(clientKey, "prova", ctx, out);
        }
        var options = ConnectionOptions.DEFAULTS.withSsh(ssh(SshSettings.SshAuth.KEY, key.toString()));
        try (var s = factory().open(profile(options), null, Secret.of("frase segreta"))) {
            assertFalse(product(s).isEmpty());
        }
        var wrong = catchIt(() -> factory().test(profile(options), null, Secret.of("sbagliata")));
        assertInstanceOf(DatabaseException.class, wrong);
        assertTrue(wrong.getMessage().startsWith("Tunnel SSH"), wrong.getMessage());
        assertFalse(wrong.getMessage().contains("sbagliata"), "il messaggio non mostra la passphrase");
    }

    @Test
    void unaPasswordSshSbagliataSiSpiegaSenzaMostrarla() {
        var options = ConnectionOptions.DEFAULTS.withSsh(ssh(SshSettings.SshAuth.PASSWORD, ""));
        var e = catchIt(() -> factory().test(profile(options), null, Secret.of("non-questa")));
        assertInstanceOf(DatabaseException.class, e);
        assertFalse(e.getMessage().contains("non-questa"));
    }

    @Test
    void unServerMaiVistoMostraLImprontaESiRegistraSoloDopoIlSi() throws Exception {
        var options = ConnectionOptions.DEFAULTS.withSsh(ssh(SshSettings.SshAuth.PASSWORD, ""));
        Path known = dir.resolve("known_hosts");

        // Nessuno a cui chiedere: rifiutato, e il messaggio porta l'impronta da controllare.
        var silent = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        silent.setKnownHostsFile(known);
        var e = catchIt(() -> silent.test(profile(options), null, Secret.of(SSH_PASSWORD)));
        assertInstanceOf(DatabaseException.class, e);
        assertTrue(e.getMessage().contains("SHA256:"), e.getMessage());
        assertEquals(0, sshLogins.get(), "senza conferma la password SSH non parte");
        assertFalse(Files.exists(known) && Files.readString(known).contains("127.0.0.1"));

        // L'utente dice di no: stessa cosa.
        var no = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        no.setKnownHostsFile(known);
        java.util.List<String> shown = new java.util.concurrent.CopyOnWriteArrayList<>();
        no.setHostKeyPrompt((host, port, type, fingerprint) -> {
            shown.add(host + ":" + port + " " + fingerprint);
            return false;
        });
        var refused = catchIt(() -> no.test(profile(options), null, Secret.of(SSH_PASSWORD)));
        assertInstanceOf(DatabaseException.class, refused);
        assertTrue(refused.getMessage().contains("non è stata accettata"), refused.getMessage());
        assertEquals(1, shown.size());
        assertTrue(shown.getFirst().startsWith("127.0.0.1:" + sshd.getPort() + " SHA256:"), shown.toString());
        assertEquals(0, sshLogins.get());
        assertFalse(Files.exists(known) && Files.readString(known).contains("127.0.0.1"));

        // L'utente dice di sì: la chiave si registra e la volta dopo non si chiede più.
        factory().test(profile(options), null, Secret.of(SSH_PASSWORD));
        assertEquals(1, asked.size(), asked.toString());
        assertTrue(Files.readString(known).contains("127.0.0.1"));
        factory().test(profile(options), null, Secret.of(SSH_PASSWORD));
        assertEquals(1, asked.size(), "un server già registrato non si chiede di nuovo");
    }

    /** In una home nuova la cartella {@code .ssh} non c'è. */
    @Test
    void alPrimoSiSiCreanoCartellaEFilePrivatiEBastaUnaConferma() throws Exception {
        var options = ConnectionOptions.DEFAULTS.withSsh(ssh(SshSettings.SshAuth.PASSWORD, ""));
        Path known = dir.resolve("home/.ssh/known_hosts");
        var no = factory();
        no.setKnownHostsFile(known);
        no.setHostKeyPrompt((host, port, type, fingerprint) -> false);
        assertInstanceOf(DatabaseException.class,
                catchIt(() -> no.test(profile(options), null, Secret.of(SSH_PASSWORD))));
        assertFalse(Files.exists(known.getParent()), "un no non registra e non crea niente");

        for (int i = 0; i < 3; i++) {
            var f = factory();
            f.setKnownHostsFile(known);
            f.test(profile(options), null, Secret.of(SSH_PASSWORD));
        }
        assertEquals(1, asked.size(), asked.toString());
        assertEquals(1, entries(known), Files.readString(known));
        if (known.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(known.getParent())));
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(known)));
        }
    }

    @Test
    void dueConnessioniConfermateInsiemeRegistranoUnaVoceSola() throws Exception {
        var options = ConnectionOptions.DEFAULTS.withSsh(ssh(SshSettings.SshAuth.PASSWORD, ""));
        Path known = dir.resolve("insieme/.ssh/known_hosts");
        var both = new java.util.concurrent.CyclicBarrier(2);
        var f = factory();
        f.setKnownHostsFile(known);
        f.setHostKeyPrompt((host, port, type, fingerprint) -> {
            try {
                // Tutte e due hanno già letto il file senza trovare il server.
                both.await(30, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            return true;
        });
        try (var threads = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Callable<String> open = () -> f.test(profile(options), null,
                    Secret.of(SSH_PASSWORD));
            for (var done : threads.invokeAll(java.util.List.of(open, open))) {
                done.get();
            }
        }
        assertEquals(1, entries(known), Files.readString(known));
    }

    @Test
    void seLaChiaveNonSiPuoRegistrareSiCollegaELoDice() throws Exception {
        var options = ConnectionOptions.DEFAULTS.withSsh(ssh(SshSettings.SshAuth.PASSWORD, ""));
        // Un file al posto della cartella: non si crea nemmeno da root.
        Path known = Files.writeString(dir.resolve("occupata"), "").resolve("known_hosts");
        java.util.List<String> lost = new java.util.concurrent.CopyOnWriteArrayList<>();
        var f = factory();
        f.setKnownHostsFile(known);
        f.setHostKeyPrompt(new HostKeyPrompt() {
            @Override
            public boolean accept(String host, int port, String keyType, String fingerprint) {
                return true;
            }

            @Override
            public void notRecorded(String host, int port, Path file, Throwable error) {
                lost.add(host + ":" + port + " " + file);
            }
        });
        f.test(profile(options), null, Secret.of(SSH_PASSWORD));
        assertEquals(java.util.List.of("127.0.0.1:" + sshd.getPort() + " " + known), lost);
    }

    private static long entries(Path known) throws IOException {
        return Files.readAllLines(known).stream().filter(l -> !l.isBlank() && !l.startsWith("#")).count();
    }

    @Test
    void unaChiaveDelServerDiversaDaQuellaRegistrataFaFallireIlTunnel() throws Exception {
        PublicKey other = KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
        Files.writeString(dir.resolve("known_hosts"), "[127.0.0.1]:" + sshd.getPort() + " "
                + PublicKeyEntry.toString(other) + "\n");
        var options = ConnectionOptions.DEFAULTS.withSsh(ssh(SshSettings.SshAuth.PASSWORD, ""));
        var e = catchIt(() -> factory().test(profile(options), null, Secret.of(SSH_PASSWORD)));
        assertInstanceOf(DatabaseException.class, e);
        assertEquals(0, sshLogins.get(), "con una chiave cambiata non si arriva all'autenticazione");
    }

    @Test
    void ilProxySocksSenzaTunnelPassaDaUnInoltroLocale() throws Exception {
        try (var socks = new MiniSocks()) {
            var options = ConnectionOptions.DEFAULTS.withProxy(new ProxySettings(true, "127.0.0.1", socks.port()));
            try (var s = factory().open(profile(options), null, null)) {
                assertFalse(product(s).isEmpty());
            }
            assertTrue(socks.connections.get() >= 1, "il driver è passato dal proxy");
            assertEquals("localhost:" + h2.getPort(), socks.lastTarget, "il nome lo risolve il proxy");
        }
    }

    @Test
    void ilTunnelSshAttraversaIlProxySocks() throws Exception {
        try (var socks = new MiniSocks()) {
            var options = ConnectionOptions.DEFAULTS.withSsh(ssh(SshSettings.SshAuth.PASSWORD, ""))
                    .withProxy(new ProxySettings(true, "127.0.0.1", socks.port()));
            try (var s = factory().open(profile(options), null, Secret.of(SSH_PASSWORD))) {
                assertFalse(product(s).isEmpty());
            }
            assertEquals("127.0.0.1:" + sshd.getPort(), socks.lastTarget, "dal proxy passa la connessione SSH");
            assertTrue(Files.readString(dir.resolve("known_hosts")).contains("[127.0.0.1]:" + sshd.getPort()),
                    "la chiave si registra col nome del server SSH, non con l'inoltro locale");
        }
    }

    private static boolean portOpen(int port) {
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), port)) {
            return s.isConnected();
        } catch (IOException e) {
            return false;
        }
    }

    private static Throwable catchIt(TransazioniSmartTest.ThrowingRunnable r) {
        return TransazioniSmartTest.catchIt(r);
    }

    /** Un proxy SOCKS 5 minimo: senza autenticazione, solo CONNECT. */
    static final class MiniSocks implements AutoCloseable {
        private final ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        final AtomicInteger connections = new AtomicInteger();
        volatile String lastTarget = "";

        MiniSocks() throws IOException {
            Thread.ofVirtual().start(() -> {
                while (!server.isClosed()) {
                    try {
                        Socket c = server.accept();
                        Thread.ofVirtual().start(() -> handle(c));
                    } catch (IOException e) {
                        return;
                    }
                }
            });
        }

        int port() {
            return server.getLocalPort();
        }

        private void handle(Socket client) {
            try (client) {
                DataInputStream in = new DataInputStream(client.getInputStream());
                OutputStream out = client.getOutputStream();
                in.readUnsignedByte();
                int methods = in.readUnsignedByte();
                in.readNBytes(methods);
                out.write(new byte[] {5, 0});
                in.readUnsignedByte();
                in.readUnsignedByte();
                in.readUnsignedByte();
                int type = in.readUnsignedByte();
                String host;
                if (type == 3) {
                    host = new String(in.readNBytes(in.readUnsignedByte()), StandardCharsets.US_ASCII);
                } else if (type == 1) {
                    host = InetAddress.getByAddress(in.readNBytes(4)).getHostAddress();
                } else {
                    host = InetAddress.getByAddress(in.readNBytes(16)).getHostAddress();
                }
                int port = in.readUnsignedShort();
                lastTarget = host + ":" + port;
                connections.incrementAndGet();
                try (Socket upstream = new Socket(host, port)) {
                    out.write(new byte[] {5, 0, 0, 1, 0, 0, 0, 0, 0, 0});
                    out.flush();
                    Thread t = Thread.ofVirtual().start(() -> copy(in, upstreamOut(upstream)));
                    copy(upstream.getInputStream(), out);
                    t.join(1000);
                }
            } catch (IOException | InterruptedException e) {
                // Connessione finita.
            }
        }

        private static OutputStream upstreamOut(Socket s) {
            try {
                return s.getOutputStream();
            } catch (IOException e) {
                return OutputStream.nullOutputStream();
            }
        }

        private static void copy(InputStream in, OutputStream out) {
            try {
                in.transferTo(out);
            } catch (IOException e) {
                // Una parte ha chiuso.
            }
        }

        @Override
        public void close() throws IOException {
            server.close();
        }
    }

    @Test
    void ilTunnelConLAgenteSshFirmaConLaChiaveDellAgente() throws Exception {
        try (var agent = new FakeAgent(dir.resolve("agent.sock"), clientKey)) {
            var f = factory();
            f.setSshAgent(agent.path().toString());
            var options = ConnectionOptions.DEFAULTS.withSsh(ssh(SshSettings.SshAuth.AGENT, ""));
            try (var s = f.open(profile(options), null, null)) {
                assertFalse(product(s).isEmpty());
            }
            assertTrue(agent.signatures.get() >= 1, "la firma l'ha fatta l'agente");
        }
    }

    @Test
    void senzaUnAgenteSshIlTunnelSpiegaCheManca() {
        var f = factory();
        f.setSshAgent(null);
        var options = ConnectionOptions.DEFAULTS.withSsh(ssh(SshSettings.SshAuth.AGENT, ""));
        var e = catchIt(() -> f.test(profile(options), null, null));
        assertInstanceOf(DatabaseException.class, e);
        assertTrue(e.getMessage().contains("SSH_AUTH_SOCK"), e.getMessage());
    }

    @Test
    void unAgenteSshSenzaLaChiaveGiustaNonEntra() throws Exception {
        KeyPair other = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        try (var agent = new FakeAgent(dir.resolve("agent.sock"), other)) {
            var f = factory();
            f.setSshAgent(agent.path().toString());
            var options = ConnectionOptions.DEFAULTS.withSsh(ssh(SshSettings.SshAuth.AGENT, ""));
            var e = catchIt(() -> f.test(profile(options), null, null));
            assertInstanceOf(DatabaseException.class, e);
            assertTrue(e.getMessage().startsWith("Tunnel SSH"), e.getMessage());
        }
    }

    @Test
    void lAgenteSshVeroDelSistemaFunziona() throws Exception {
        Path agentBin = executable("ssh-agent");
        Path keygen = executable("ssh-keygen");
        Path add = executable("ssh-add");
        Assumptions.assumeTrue(agentBin != null && keygen != null && add != null,
                "ssh-agent, ssh-keygen e ssh-add non ci sono");
        Path key = dir.resolve("chiave");
        run(new ProcessBuilder(keygen.toString(), "-q", "-t", "ecdsa", "-b", "256", "-N", "", "-C", "", "-f",
                key.toString()));
        String[] pub = Files.readString(dir.resolve("chiave.pub")).strip().split(" ");
        agentKeyLine = pub[0] + " " + pub[1];
        Path sock = dir.resolve("vero.sock");
        Process agent = new ProcessBuilder(agentBin.toString(), "-D", "-a", sock.toString())
                .redirectErrorStream(true).redirectOutput(dir.resolve("agent.log").toFile()).start();
        try {
            long end = System.nanoTime() + 10_000_000_000L;
            while (!Files.exists(sock) && System.nanoTime() < end) {
                Thread.sleep(50);
            }
            assertTrue(Files.exists(sock), "l'agente ha aperto il suo socket");
            ProcessBuilder adding = new ProcessBuilder(add.toString(), key.toString());
            adding.environment().put("SSH_AUTH_SOCK", sock.toString());
            run(adding);
            var f = factory();
            f.setSshAgent(sock.toString());
            var options = ConnectionOptions.DEFAULTS.withSsh(ssh(SshSettings.SshAuth.AGENT, ""));
            try (var s = f.open(profile(options), null, null)) {
                assertFalse(product(s).isEmpty());
            }
        } finally {
            agent.destroy();
            agent.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    @Test
    void lAgenteSiCercaInSshAuthSockOSuWindowsNellaPipe() {
        assertEquals("/tmp/a.sock", SshAgentConnector.locate(Map.of("SSH_AUTH_SOCK", "/tmp/a.sock"), false));
        assertEquals(null, SshAgentConnector.locate(Map.of(), false));
        assertEquals(SshAgentConnector.WINDOWS_PIPE, SshAgentConnector.locate(Map.of(), true));
        assertEquals("\\\\.\\pipe\\openssh-ssh-agent", SshAgentConnector.WINDOWS_PIPE);
    }

    private static Path executable(String name) {
        for (String d : System.getenv().getOrDefault("PATH", "").split(java.io.File.pathSeparator)) {
            Path p = Path.of(d, name);
            if (Files.isExecutable(p)) {
                return p;
            }
        }
        return null;
    }

    private static void run(ProcessBuilder pb) throws IOException, InterruptedException {
        Process p = pb.redirectErrorStream(true).start();
        byte[] out = p.getInputStream().readAllBytes();
        assertEquals(0, p.waitFor(), new String(out, StandardCharsets.UTF_8));
    }

    /**
     * Un agente SSH finto su un socket Unix: il protocollo lato agente è
     * quello di MINA ({@link AbstractAgentClient}), le chiavi stanno in un
     * {@link AgentImpl} in memoria.
     */
    static final class FakeAgent implements AutoCloseable {
        private final Path path;
        private final ServerSocketChannel server;
        private final AgentImpl keys = new AgentImpl() {
            @Override
            public Map.Entry<String, byte[]> sign(org.apache.sshd.common.session.SessionContext session,
                    PublicKey key, String algo, byte[] data) throws IOException {
                signatures.incrementAndGet();
                return super.sign(session, key, algo, data);
            }
        };
        final AtomicInteger signatures = new AtomicInteger();

        FakeAgent(Path path, KeyPair key) throws IOException {
            this.path = path;
            keys.addIdentity(key, "prova");
            server = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
            server.bind(UnixDomainSocketAddress.of(path));
            Thread.ofVirtual().start(() -> {
                while (server.isOpen()) {
                    try {
                        SocketChannel c = server.accept();
                        Thread.ofVirtual().start(() -> serve(c));
                    } catch (IOException e) {
                        return;
                    }
                }
            });
        }

        Path path() {
            return path;
        }

        private void serve(SocketChannel c) {
            try (c) {
                AbstractAgentClient protocol = new AbstractAgentClient(keys) {
                    @Override
                    protected void reply(Buffer buf) throws IOException {
                        ByteBuffer out = ByteBuffer.wrap(buf.array(), buf.rpos(), buf.available());
                        while (out.hasRemaining()) {
                            c.write(out);
                        }
                    }
                };
                ByteBuffer in = ByteBuffer.allocate(64 * 1024);
                while (c.read(in) >= 0) {
                    in.flip();
                    byte[] chunk = new byte[in.remaining()];
                    in.get(chunk);
                    in.clear();
                    protocol.messageReceived(new ByteArrayBuffer(chunk));
                }
            } catch (IOException e) {
                // Il client ha chiuso.
            }
        }

        @Override
        public void close() throws IOException {
            server.close();
            Files.deleteIfExists(path);
        }
    }
}
