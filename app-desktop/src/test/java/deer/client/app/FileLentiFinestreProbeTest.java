package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** La sonda di «file-lenti-finestre», con un thread qualunque al posto di quello JavaFX. */
class FileLentiFinestreProbeTest {
    private static final Map<String, String> SLOW = Map.of("LD_PRELOAD", "slow-open.so", "DEER_SLOW", "a.json");

    @Test
    void anIndirectWaitFailsOnlyWithSlowFiles() throws Exception {
        CountDownLatch otherThreadDone = new CountDownLatch(1);
        try (ExecutorService ui = Executors.newSingleThreadExecutor()) {
            Thread thread = ui.submit(Thread::currentThread).get(10, TimeUnit.SECONDS);
            // Come aspettare un altro thread che è sul file: in cima allo stack non c'è nessun file.
            ui.submit(() -> {
                otherThreadDone.await();
                return null;
            });
            Thread.ofPlatform().daemon().start(() -> {
                try {
                    Thread.sleep(1500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                otherThreadDone.countDown();
            });

            FileLentiFinestreSmoke.Stall stall = FileLentiFinestreSmoke.ping(ui, thread);

            assertFalse(stall.onFile());
            assertTrue(stall.fails(FileLentiFinestreSmoke.slowLimit(SLOW)), "fermo di " + stall.millis() + " ms");
            assertFalse(stall.fails(FileLentiFinestreSmoke.slowLimit(Map.of())));
            assertTrue(Arrays.stream(stall.stack())
                    .anyMatch(f -> f.getClassName().equals(CountDownLatch.class.getName())));
        }
    }

    @Test
    void aShortTurnDoesNotFail() throws Exception {
        try (ExecutorService ui = Executors.newSingleThreadExecutor()) {
            Thread thread = ui.submit(Thread::currentThread).get(10, TimeUnit.SECONDS);
            assertFalse(FileLentiFinestreSmoke.ping(ui, thread).fails(FileLentiFinestreSmoke.slowLimit(SLOW)));
        }
    }
}
