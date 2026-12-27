package deer.client.app.automation;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.save.WriteBehind;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Le impostazioni della «Traccia JDBC» con un file fermo. */
class TracciaFuoriDalThreadTest {
    @TempDir
    Path dir;

    @Test
    void laSceltaValeSubitoESulFileArrivaLUltima() throws Exception {
        TraceSupport trace = new TraceSupport(dir, dir.resolve("logs"));
        WriteBehind writes = new WriteBehind();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        WriteBehind.Writer<TraceSupport.Document> stalled = d -> {
            started.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return trace.store(d);
        };
        try {
            writes.save(trace.settingsFile(), trace.choose("c1", true), stalled);
            assertTrue(started.await(30, TimeUnit.SECONDS));
            assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
                writes.save(trace.settingsFile(), trace.chooseToFile(true), stalled);
                writes.save(trace.settingsFile(), trace.choose("c2", true), stalled);
                writes.save(trace.settingsFile(), trace.choose("c1", false), stalled);
            });
            assertFalse(trace.isEnabled("c1"));
            assertTrue(trace.isEnabled("c2") && trace.toFile());
        } finally {
            release.countDown();
        }
        assertTrue(writes.drain(Duration.ofSeconds(30)));
        TraceSupport again = new TraceSupport(dir, dir.resolve("logs"));
        assertFalse(again.isEnabled("c1"));
        assertTrue(again.isEnabled("c2") && again.toFile());
    }
}
