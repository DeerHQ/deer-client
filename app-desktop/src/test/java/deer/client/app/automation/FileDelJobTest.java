package deer.client.app.automation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.osjob.OsJobs;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** I file del «Job di sistema» con il disco fermo. */
class FileDelJobTest {
    @TempDir
    Path dir;

    @Test
    void scritturaEControlloNonFannoAspettareEArrivanoNellOrdine() throws Exception {
        Path file = dir.resolve("jobs").resolve("job.xml");
        OsJobs.OsJob job = new OsJobs.OsJob(OsJobs.Os.WINDOWS,
                List.of(new OsJobs.GeneratedFile(file, "contenuto", StandardCharsets.UTF_8)), List.of(), List.of(), "");
        FileQueue files = new FileQueue("prova");
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            files.submit(() -> {
                started.countDown();
                return release.await(30, TimeUnit.SECONDS);
            });
            assertTrue(started.await(30, TimeUnit.SECONDS));
            CompletableFuture<Boolean> checked = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
                CompletableFuture<Integer> written = OsJobDialog.write(files, job);
                CompletableFuture<Boolean> all = OsJobDialog.written(files, job);
                assertFalse(written.isDone() || all.isDone());
                return all;
            });
            assertFalse(Files.exists(file));
            release.countDown();
            assertTrue(checked.get(30, TimeUnit.SECONDS), "il controllo non ha visto i file chiesti prima");
            assertEquals("contenuto", Files.readString(file));
        } finally {
            release.countDown();
            files.close(Duration.ofSeconds(30));
        }
    }

    @Test
    void laRispostaDiScriviIFileSuperataNonCambiaIlTesto() {
        OsJobs.OsJob asked = job(OsJobs.Os.WINDOWS);
        OsJobs.OsJob[] current = {asked};
        List<String> shown = new ArrayList<>();
        OsJobDialog.View view = new OsJobDialog.View(current, shown::add, null);

        CompletableFuture<Integer> done = new CompletableFuture<>();
        OsJobDialog.showWritten(Runnable::run, done, view, asked);
        current[0] = job(OsJobs.Os.LINUX);
        done.complete(1);
        assertEquals(List.of(), shown, "è comparsa sotto l'anteprima di un altro sistema");

        current[0] = asked;
        OsJobDialog.showWritten(Runnable::run, done, view, asked);
        assertEquals(1, shown.size());
    }

    private static OsJobs.OsJob job(OsJobs.Os os) {
        return new OsJobs.OsJob(os, List.of(), List.of(), List.of(), "");
    }
}
