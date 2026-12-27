package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.automation.Automation;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.engine.ExecutionOptions;
import deer.client.platform.common.DirectoryResolver;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code jdbc-trace.json} fermo all'avvio: una pipe con nome che non
 * risponde finché la prova non ci scrive. Lo aspetta chi prepara i servizi,
 * fuori dal thread JavaFX; l'avvio del pianificatore, su quel thread, non lo
 * tocca più, e la traccia vale dalla prima connessione.
 */
class TracciaAllAvvioTest {
    private static final Duration LIMIT = Duration.ofSeconds(30);

    @TempDir
    Path dir;

    private String home;
    private AppContext app;

    @BeforeEach
    void cartella() {
        home = System.getProperty(DirectoryResolver.HOME_PROPERTY);
        System.setProperty(DirectoryResolver.HOME_PROPERTY, dir.resolve("home").toString());
    }

    @AfterEach
    void ripristina() {
        Automation.stop();
        if (app != null) {
            app.close();
        }
        if (home == null) {
            System.clearProperty(DirectoryResolver.HOME_PROPERTY);
        } else {
            System.setProperty(DirectoryResolver.HOME_PROPERTY, home);
        }
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void laTracciaValeDallaPrimaConnessioneELAvvioNonAspettaIlFile() throws Exception {
        Path file = Files.createDirectories(DirectoryResolver.resolve().config()).resolve("jdbc-trace.json");
        pipe(file);
        CompletableFuture<AppContext> ready = new CompletableFuture<>();
        Thread.ofPlatform().daemon().start(() -> {
            try {
                ready.complete(new AppContext());
            } catch (IOException | RuntimeException e) {
                ready.completeExceptionally(e);
            }
        });
        assertThrows(TimeoutException.class, () -> ready.get(3, TimeUnit.SECONDS),
                "i servizi sono pronti senza sapere quali connessioni si tracciano");
        assertTimeoutPreemptively(LIMIT, () -> {
            Files.writeString(file, "{\"format\":1,\"enabled\":[\"tracciata\"],\"toFile\":false}");
        });
        app = ready.get(LIMIT.toSeconds(), TimeUnit.SECONDS);

        // Di nuovo fermo, senza nessuno che risponda: chi lo rileggesse non tornerebbe.
        pipe(file);
        assertTimeoutPreemptively(LIMIT, () -> {
            Automation.start(app);
        });
        query("altra");
        assertTrue(app.trace().events().isEmpty(), "si traccia una connessione non scelta");
        query("tracciata");
        assertFalse(app.trace().events().isEmpty(), "la prima connessione non è tracciata");
    }

    private void query(String id) throws Exception {
        try (var session = app.connectionFactory().open(profile(id), Secret.of(""))) {
            session.execute("SELECT 1", ExecutionOptions.DEFAULT).get(LIMIT.toSeconds(), TimeUnit.SECONDS);
        }
    }

    private ConnectionProfile profile(String id) {
        return new ConnectionProfile(id, id, "sqlite", "", 0, dir.resolve(id + ".db").toString(), "", "", Map.of(),
                Environment.DEV, "", false, true, false, ConnectionOptions.DEFAULTS);
    }

    private static void pipe(Path file) throws Exception {
        Files.deleteIfExists(file);
        assertEquals(0, new ProcessBuilder("mkfifo", file.toString()).inheritIO().start().waitFor());
    }
}
