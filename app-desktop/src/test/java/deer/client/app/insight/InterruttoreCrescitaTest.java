package deer.client.app.insight;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.growth.GrowthSettings;
import deer.client.app.automation.FileQueue;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** L'interruttore di «Crescita» con un file fermo. */
class InterruttoreCrescitaTest {
    @TempDir
    Path dir;

    @Test
    void conUnFileFermoNessunoAspettaEIClicArrivanoNellOrdine() throws Exception {
        GrowthSettings settings = new GrowthSettings(dir);
        FileQueue files = new FileQueue("prova");
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        // Ogni lettura e scrittura di growth.json prende il lucchetto di settings: così il file è fermo.
        Thread stalled = new Thread(() -> {
            synchronized (settings) {
                held.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        try {
            stalled.start();
            assertTrue(held.await(30, TimeUnit.SECONDS));
            var clicks = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
                CompletableFuture<Void> on = GrowthSwitch.write(files, settings, "c1", true);
                CompletableFuture<Boolean> between = GrowthSwitch.read(files, settings, "c1");
                CompletableFuture<Void> off = GrowthSwitch.write(files, settings, "c1", false);
                assertFalse(on.isDone() || between.isDone() || off.isDone());
                return between;
            });
            release.countDown();
            assertTrue(clicks.get(30, TimeUnit.SECONDS), "la lettura non vede il clic di prima");
            assertFalse(GrowthSwitch.read(files, settings, "c1").get(30, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            files.close(Duration.ofSeconds(30));
        }
    }
}
