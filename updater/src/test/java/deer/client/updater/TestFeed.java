package deer.client.updater;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/**
 * Un feed di prova: un server HTTPS locale con un certificato e chiavi
 * Ed25519 generati al momento, buttati alla fine. Nessuna chiave del
 * progetto passa di qui.
 */
final class TestFeed implements AutoCloseable {
    private static SSLContext tls;

    final HttpsServer server;
    final Map<String, byte[]> files = new ConcurrentHashMap<>();
    final AtomicInteger requests = new AtomicInteger();

    private TestFeed(HttpsServer server) {
        this.server = server;
    }

    /** Avvia il server su 127.0.0.1, porta libera. */
    static TestFeed start(Path work) throws Exception {
        HttpsServer server = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(tls(work)));
        TestFeed feed = new TestFeed(server);
        server.createContext("/", exchange -> {
            feed.requests.incrementAndGet();
            try (InputStream request = exchange.getRequestBody()) {
                request.transferTo(java.io.OutputStream.nullOutputStream());
                byte[] body = feed.files.get(exchange.getRequestURI().getPath());
                if (body == null) {
                    exchange.sendResponseHeaders(404, -1);
                } else {
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
            } finally {
                exchange.close();
            }
        });
        server.start();
        return feed;
    }

    /** L'indirizzo https di un percorso del server. */
    String url(String path) {
        return "https://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    /** Un client HTTP che si fida solo del certificato di prova. */
    static HttpClient client(Path work) {
        try {
            return HttpClient.newBuilder().sslContext(tls(work)).build();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Una coppia di chiavi Ed25519 nuova. */
    static KeyPair keys() throws GeneralSecurityException {
        return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    }

    /** La chiave pubblica in PEM, come la scrive openssl. */
    static String publicPem(KeyPair keys) {
        return pem("PUBLIC KEY", keys.getPublic().getEncoded());
    }

    /** La chiave privata in PEM PKCS#8, come la scrive openssl. */
    static String privatePem(KeyPair keys) {
        return pem("PRIVATE KEY", keys.getPrivate().getEncoded());
    }

    private static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n" + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(der) + "\n-----END " + type + "-----\n";
    }

    static String sha256(byte[] data) throws GeneralSecurityException {
        return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));
    }

    URI uri(String path) {
        return URI.create(url(path));
    }

    @Override
    public void close() {
        server.stop(0);
    }

    /**
     * Il contesto TLS di prova, creato una volta con keytool del JDK: un
     * certificato autofirmato per 127.0.0.1, con una password a caso passata
     * nell'ambiente, mai negli argomenti.
     */
    private static synchronized SSLContext tls(Path work) throws Exception {
        if (tls != null) {
            return tls;
        }
        Path store = Files.createTempDirectory(work, "tls").resolve("test.p12");
        String password = HexFormat.of().formatHex(new SecureRandom().generateSeed(16));
        String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        ProcessBuilder pb = new ProcessBuilder(keytool, "-genkeypair", "-alias", "test", "-keyalg", "EC",
                "-groupname", "secp256r1", "-dname", "CN=localhost", "-ext", "SAN=ip:127.0.0.1,dns:localhost",
                "-validity", "2", "-storetype", "PKCS12", "-keystore", store.toString(),
                "-storepass:env", "TEST_STORE_PASS", "-keypass:env", "TEST_STORE_PASS");
        pb.environment().put("TEST_STORE_PASS", password);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (p.waitFor() != 0) {
            throw new IOException("keytool non riuscito: " + output);
        }
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(store)) {
            ks.load(in, password.toCharArray());
        }
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, password.toCharArray());
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(ks);
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), tmf.getTrustManagers(), new SecureRandom());
        tls = ctx;
        return ctx;
    }
}
