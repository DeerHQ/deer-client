package deer.client.app.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/** Un'anteprima che non torna si abbandona, e le altre vanno avanti. */
class PreviewThreadTest {
    private static final Duration LONG = Duration.ofMinutes(5);
    private static final Duration SHORT = Duration.ofMillis(200);

    /** Un lavoro sordo: finisce solo quando si apre {@code gate}, anche se lo si interrompe. */
    private static PreviewThread.Work<String> deaf(CountDownLatch gate) {
        return () -> {
            while (gate.getCount() > 0) {
                Thread.onSpinWait();
            }
            return "tardi";
        };
    }

    private static Throwable failure(CompletableFuture<?> future) {
        return assertThrows(ExecutionException.class, () -> future.get(30, TimeUnit.SECONDS)).getCause();
    }

    @Test
    void unLavoroTroppoLungoNonTieneFermiGliAltri() throws Exception {
        PreviewThread thread = new PreviewThread(SHORT, LONG, 1);
        CountDownLatch gate = new CountDownLatch(1);
        try {
            CompletableFuture<String> stuck = thread.submit(deaf(gate), () -> false);
            CompletableFuture<String> waiting = thread.submit(() -> "fatto", () -> false);
            assertInstanceOf(PreviewThread.Stuck.class, failure(stuck));
            assertEquals("fatto", waiting.get(30, TimeUnit.SECONDS));
            assertTrue(thread.isCrowded());
        } finally {
            gate.countDown();
        }
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (thread.isCrowded() && System.nanoTime() < end) {
            Thread.sleep(10);
        }
        assertFalse(thread.isCrowded(), "il thread abbandonato è tornato");
    }

    @Test
    void unLavoroCheNonServePiuSiAbbandonaPrima() throws Exception {
        PreviewThread thread = new PreviewThread(LONG, SHORT, 2);
        CountDownLatch gate = new CountDownLatch(1);
        AtomicBoolean cancelled = new AtomicBoolean();
        try {
            CompletableFuture<String> stuck = thread.submit(deaf(gate), cancelled::get);
            assertEquals("fatto", new PreviewThread(LONG, LONG, 1).submit(() -> "fatto", () -> true)
                    .get(30, TimeUnit.SECONDS));
            assertFalse(stuck.isDone());
            cancelled.set(true);
            assertInstanceOf(PreviewThread.Stuck.class, failure(stuck));
            assertFalse(thread.isCrowded());
        } finally {
            gate.countDown();
        }
    }

    @Test
    void lErroreDiUnLavoroArrivaAChiAspetta() {
        PreviewThread thread = new PreviewThread(LONG, LONG, 1);
        IOException broken = new IOException("rotto");
        assertEquals(broken, failure(thread.submit(() -> {
            throw broken;
        }, () -> false)));
    }
}
