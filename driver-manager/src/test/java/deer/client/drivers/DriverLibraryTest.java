package deer.client.drivers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import deer.client.db.DriverSource;
import deer.client.db.MavenArtifact;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DriverLibraryTest {
    private static final byte[] JAR = "finto jar".getBytes(StandardCharsets.UTF_8);
    private HttpServer server;
    private URI repo;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/m2/org/example/drv/1.0/drv-1.0.jar", exchange -> {
            exchange.sendResponseHeaders(200, JAR.length);
            exchange.getResponseBody().write(JAR);
            exchange.close();
        });
        server.createContext("/m2/org/example/drv/1.0/drv-1.0-all.jar", exchange -> {
            exchange.sendResponseHeaders(200, JAR.length);
            exchange.getResponseBody().write(JAR);
            exchange.close();
        });
        server.start();
        repo = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/m2/");
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static String sha(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    @Test
    void unDriverConLImprontaGiustaSiConserva(@TempDir Path dir) throws Exception {
        var artifact = new MavenArtifact("org.example", "drv", "1.0", sha(JAR), JAR.length, "Apache-2.0", "");
        var library = new DriverLibrary(dir, repo);
        assertFalse(library.isReady(new DriverSource.Download(artifact, "x.Driver")));
        Path jar = library.download(artifact, n -> {});
        assertTrue(Files.isRegularFile(jar));
        assertTrue(library.isReady(new DriverSource.Download(artifact, "x.Driver")));
    }

    /** Un driver senza dimensione dichiarata ha comunque un limite. */
    @Test
    void unDriverSenzaDimensioneOltreIlLimiteSiScarta(@TempDir Path dir) throws Exception {
        var artifact = new MavenArtifact("org.example", "drv", "1.0", sha(JAR), 0, "", "");
        var library = new DriverLibrary(dir, repo);
        library.maxUndeclared = JAR.length - 1;
        var error = assertThrows(IOException.class, () -> library.download(artifact, n -> {}));
        assertTrue(error.getMessage().contains("dimensione dichiarata"), error.getMessage());
        assertFalse(Files.exists(library.jarOf(artifact)));
        library.maxUndeclared = JAR.length;
        assertTrue(Files.isRegularFile(library.download(artifact, n -> {})));
    }

    @Test
    void unDriverConLImprontaSbagliataSiScarta(@TempDir Path dir) throws Exception {
        var artifact = new MavenArtifact("org.example", "drv", "1.0", sha("altro".getBytes()), 0, "", "");
        var library = new DriverLibrary(dir, repo);
        var error = assertThrows(IOException.class, () -> library.download(artifact, n -> {}));
        assertTrue(error.getMessage().contains("SHA-256"));
        assertFalse(Files.exists(library.jarOf(artifact)));
        try (var files = Files.walk(dir)) {
            assertEquals(0, files.filter(Files::isRegularFile).count(), "nessun file parziale resta");
        }
    }

    @Test
    void coordinateMavenConPercorsiRelativiSiRifiutano() {
        assertThrows(IllegalArgumentException.class,
                () -> new MavenArtifact("..", "drv", "1.0", "0".repeat(64), 0, "", ""));
    }

    @Test
    void unDriverScaricatoSiVedeSiEliminaESiScaricaDiNuovo(@TempDir Path dir) throws Exception {
        var artifact = new MavenArtifact("org.example", "drv", "1.0", sha(JAR), JAR.length, "Apache-2.0", "");
        var library = new DriverLibrary(dir, repo);
        assertFalse(library.status(artifact).present());
        library.download(artifact, n -> {});
        var status = library.status(artifact);
        assertTrue(status.present());
        assertEquals(JAR.length, status.size());
        assertTrue(library.delete(artifact));
        assertFalse(library.status(artifact).present());
        assertFalse(library.delete(artifact), "eliminare due volte non è un errore");
        library.download(artifact, n -> {});
        assertTrue(library.isReady(new DriverSource.Download(artifact, "x.Driver")));
    }

    @Test
    void unDriverPersonalizzatoEProntoSoloConJarEClasse(@TempDir Path dir) throws Exception {
        var library = new DriverLibrary(dir, repo);
        Path jar = Files.write(dir.resolve("mio.jar"), JAR);
        assertTrue(library.isReady(new DriverSource.LocalJars(java.util.List.of(jar.toString()), "x.Driver")));
        assertFalse(library.isReady(new DriverSource.LocalJars(java.util.List.of(jar.toString()), "")));
        assertFalse(library.isReady(new DriverSource.LocalJars(java.util.List.of(dir.resolve("no.jar").toString()),
                "x.Driver")));
    }

    @Test
    void unDriverConClassificatoreSiScaricaDalSuoJar(@TempDir Path dir) throws Exception {
        var artifact = new MavenArtifact("org.example", "drv", "1.0", sha(JAR), JAR.length, "Apache-2.0", "", "all");
        assertEquals("org/example/drv/1.0/drv-1.0-all.jar", artifact.path());
        assertEquals("org.example:drv:1.0:all", artifact.coordinates());
        var library = new DriverLibrary(dir, repo);
        Path jar = library.download(artifact, n -> {});
        assertEquals("drv-1.0-all.jar", jar.getFileName().toString());
        assertTrue(library.isReady(new DriverSource.Download(artifact, "x.Driver")));
        var plain = new MavenArtifact("org.example", "drv", "1.0", sha(JAR), JAR.length, "Apache-2.0", "");
        assertEquals("", plain.classifier());
        assertEquals("drv-1.0.jar", plain.fileName());
        assertThrows(IllegalArgumentException.class,
                () -> new MavenArtifact("org.example", "drv", "1.0", sha(JAR), 0, "", "", "../x"));
    }
}
