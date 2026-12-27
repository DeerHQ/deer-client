package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import deer.client.db.MavenArtifact;
import deer.client.drivers.DriverLibrary;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** «Scarica di nuovo» di «Gestione driver» senza rete non elimina il driver. */
class ScaricaDiNuovoTest {
    @Test
    void senzaRepositoryIlDriverPresenteResta(@TempDir Path dir) throws Exception {
        byte[] jar = "finto jar".getBytes(StandardCharsets.UTF_8);
        var artifact = new MavenArtifact("org.example", "drv", "1.0",
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(jar)), jar.length, "", "");
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        try (var library = new DriverLibrary(dir, URI.create("http://127.0.0.1:" + port + "/m2/"))) {
            Path file = library.jarOf(artifact);
            Files.createDirectories(file.getParent());
            Files.write(file, jar);

            assertThrows(IOException.class, () -> DriverManagerDialog.downloadAgain(library, artifact));

            assertArrayEquals(jar, Files.readAllBytes(file));
        }
    }
}
