package deer.client.app.automation;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.save.WriteBehind;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Che cosa si mostra dopo i clic sulla «Traccia JDBC» con un file fermo. */
class AvvisiTracciaTest {
    @TempDir
    Path dir;

    @Test
    void unErrorePerScritturaEIlTestoSoloDellUltimoClic() throws Exception {
        Path file = dir.resolve("jdbc-trace.json");
        WriteBehind writes = new WriteBehind();
        TraceNotices notices = new TraceNotices();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        WriteBehind.Writer<String> stalled = v -> {
            started.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return true;
        };
        try {
            var first = writes.save(file, "a", stalled);
            assertTrue(notices.newWrite(first));
            var firstText = notices.nextText();
            assertTrue(started.await(30, TimeUnit.SECONDS));
            var second = writes.save(file, "b", stalled);
            assertTrue(notices.newWrite(second));
            var secondText = notices.nextText();
            var third = writes.save(file, "c", stalled);
            assertSame(second, third);
            assertFalse(notices.newWrite(third), "la stessa scrittura mostrerebbe due errori");
            var thirdText = notices.nextText();
            assertFalse(firstText.getAsBoolean() || secondText.getAsBoolean());
            assertTrue(thirdText.getAsBoolean());
        } finally {
            release.countDown();
        }
        assertTrue(writes.drain(Duration.ofSeconds(30)));
    }
}
