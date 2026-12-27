package deer.client.drivers;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import com.sun.net.httpserver.HttpServer;
import deer.client.db.DriverSource;
import deer.client.db.MavenArtifact;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** «Scarica di nuovo» non tocca il jar di prima finché la nuova copia non è verificata. */
class DriverRedownloadTest {
    private HttpServer server;
    private URI repo;
    private byte[] jar;
    private volatile byte[] served;
    private volatile int status = 200;
    /** Byte dichiarati e non spediti: la connessione cade a metà. */
    private volatile int missing;
    private final AtomicInteger requests = new AtomicInteger();

    @BeforeEach
    void start() throws IOException {
        jar = fakeDriverJar();
        served = jar;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/m2/", exchange -> {
            requests.incrementAndGet();
            byte[] body = served;
            exchange.sendResponseHeaders(status, body.length + missing);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        repo = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/m2/");
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static byte[] fakeDriverJar() throws IOException {
        String entry = FintoDriver.class.getName().replace('.', '/') + ".class";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream in = FintoDriver.class.getResourceAsStream("/" + entry);
                JarOutputStream out = new JarOutputStream(bytes)) {
            out.putNextEntry(new JarEntry(entry));
            in.transferTo(out);
        }
        return bytes.toByteArray();
    }

    private MavenArtifact artifact() throws Exception {
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(jar));
        return new MavenArtifact("org.example", "drv", "1.0", sha, jar.length, "Apache-2.0", "");
    }

    private static void assertNoPartialFile(Path dir) throws IOException {
        try (var files = Files.walk(dir)) {
            assertEquals(List.of(), files.filter(p -> p.toString().endsWith(".part")).toList());
        }
    }

    /** Il file resta byte per byte e una libreria nuova, come alla riapertura dell'app, lo carica. */
    private void assertStillUsable(Path dir, Path file) throws Exception {
        assertArrayEquals(jar, Files.readAllBytes(file));
        assertNoPartialFile(dir);
        try (var library = new DriverLibrary(dir, repo)) {
            var source = new DriverSource.Download(artifact(), FintoDriver.class.getName());
            assertTrue(library.driver(source).acceptsURL("jdbc:finto:x"));
        }
    }

    @Test
    void conIlServerIrraggiungibileIlJarDiPrimaRestaESiCollegaAncora(@TempDir Path dir) throws Exception {
        var library = new DriverLibrary(dir, repo);
        Path file = library.download(artifact(), n -> {});
        var source = new DriverSource.Download(artifact(), FintoDriver.class.getName());
        var loaded = library.driver(source);
        server.stop(0);

        assertThrows(IOException.class, () -> library.redownload(artifact(), n -> {}));

        assertTrue(library.driver(source).acceptsURL("jdbc:finto:x"));
        assertTrue(loaded == library.driver(source), "il class loader aperto resta quello");
        library.close();
        assertStillUsable(dir, file);
    }

    @Test
    void conUnErroreDelServerUnaVerificaFallitaOUnaConnessioneCadutaIlJarResta(@TempDir Path dir) throws Exception {
        Path file;
        try (var library = new DriverLibrary(dir, repo)) {
            file = library.download(artifact(), n -> {});
            status = 503;
            assertThrows(IOException.class, () -> library.redownload(artifact(), n -> {}));
            status = 200;
            served = jar.clone();
            served[served.length - 1] ^= 1;
            assertThrows(IOException.class, () -> library.redownload(artifact(), n -> {}));
            served = "pagina di errore".getBytes(StandardCharsets.UTF_8);
            assertThrows(IOException.class, () -> library.redownload(artifact(), n -> {}));
            missing = 100;
            assertThrows(IOException.class, () -> library.redownload(artifact(), n -> {}));
        }
        assertStillUsable(dir, file);
    }

    @Test
    void conUnAnnullamentoIlJarResta(@TempDir Path dir) throws Exception {
        Path file;
        try (var library = new DriverLibrary(dir, repo)) {
            file = library.download(artifact(), n -> {});
            try {
                assertThrows(Exception.class,
                        () -> library.redownload(artifact(), n -> Thread.currentThread().interrupt()));
            } finally {
                Thread.interrupted();
            }
        }
        assertStillUsable(dir, file);
    }

    @Test
    void scaricaDavveroAncheConUnJarValidoELoLasciaAlSuoPosto(@TempDir Path dir) throws Exception {
        try (var library = new DriverLibrary(dir, repo)) {
            Path file = library.download(artifact(), n -> {});
            library.driver(new DriverSource.Download(artifact(), FintoDriver.class.getName()));
            library.download(artifact(), n -> {});
            assertEquals(1, requests.get(), "download riusa il jar valido");
            // Con il jar valido non si sostituisce nulla: su Windows può essere aperto.
            library.replacer = (from, to) -> {
                throw new AccessDeniedException(to.toString());
            };
            assertEquals(file, library.redownload(artifact(), n -> {}));
            assertEquals(2, requests.get());
            assertArrayEquals(jar, Files.readAllBytes(file));
            assertNoPartialFile(dir);
        }
    }

    @Test
    void unJarGuastoSiSostituisceSoloSeSiPuo(@TempDir Path dir) throws Exception {
        try (var library = new DriverLibrary(dir, repo)) {
            Path file = library.jarOf(artifact());
            Files.createDirectories(file.getParent());
            byte[] old = "guasto".getBytes(StandardCharsets.UTF_8);
            Files.write(file, old);
            var usual = library.replacer;
            library.replacer = (from, to) -> {
                throw new AccessDeniedException(to.toString());
            };
            var error = assertThrows(IOException.class, () -> library.redownload(artifact(), n -> {}));
            assertTrue(error.getMessage().contains(file.getFileName().toString()), error.getMessage());
            assertArrayEquals(old, Files.readAllBytes(file));
            assertNoPartialFile(dir);

            library.replacer = usual;
            library.redownload(artifact(), n -> {});
            assertArrayEquals(jar, Files.readAllBytes(file));
            assertNoPartialFile(dir);
        }
    }

    @Test
    void unJarCheNonSiLeggeSiSostituisce(@TempDir Path dir) throws Exception {
        try (var library = new DriverLibrary(dir, repo)) {
            Path file = library.download(artifact(), n -> {});
            file.toFile().setReadable(false, false);
            assumeFalse(Files.isReadable(file), "su Windows e da root il file si legge comunque");

            library.redownload(artifact(), n -> {});

            assertEquals(2, requests.get());
            assertStillUsable(dir, file);
        }
    }
}
