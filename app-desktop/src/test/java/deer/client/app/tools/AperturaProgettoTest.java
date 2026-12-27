package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.automation.FileQueue;
import deer.client.connections.ConnectionStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** L'apertura di un progetto con un file fermo. */
class AperturaProgettoTest {
    @TempDir
    Path dir;

    @Test
    void chiApreNonAspettaEIlProgettoArrivaDopo() throws Exception {
        Path project = Files.createDirectories(dir.resolve("negozio"));
        Path scripts = Files.createDirectories(project.resolve("sql"));
        Files.writeString(project.resolve(ProjectFile.FILE),
                "{\"format\":1,\"name\":\"Negozio\",\"connections\":[],\"scripts\":\"sql\"}");
        Path config = Files.createDirectories(dir.resolve("config"));
        Path[] used = new Path[1];
        ProjectOpen.Services services = new ProjectOpen.Services(new ConnectionStore(config), id -> true, config,
                () -> dir.resolve("scripts"), folder -> used[0] = folder);
        ProjectOpen.Questions ask = new ProjectOpen.Questions(c -> ConnectionImportDialog.Choice.SKIP,
                folder -> true, folder -> false);
        FileQueue files = new FileQueue("prova");
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            files.submit(() -> {
                started.countDown();
                return release.await(30, TimeUnit.SECONDS);
            });
            assertTrue(started.await(30, TimeUnit.SECONDS));
            CompletableFuture<ProjectOpen.Opened> opened = assertTimeoutPreemptively(Duration.ofSeconds(10),
                    () -> ProjectOpen.open(files, services, project, ask, Runnable::run));
            assertFalse(opened.isDone());
            release.countDown();
            ProjectOpen.Opened done = opened.get(30, TimeUnit.SECONDS);
            assertEquals("Negozio", done.name());
            assertEquals(scripts.toAbsolutePath().normalize(), done.outcome().scripts());
            assertEquals(done.outcome().scripts(), used[0]);
        } finally {
            release.countDown();
            files.close(Duration.ofSeconds(30));
        }
    }
}
