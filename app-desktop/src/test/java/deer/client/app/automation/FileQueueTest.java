package deer.client.app.automation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** La coda dei lavori sui file delle finestre, con un file fermo al primo lavoro. */
class FileQueueTest {
    private final CountDownLatch file = new CountDownLatch(1);
    private final List<String> done = new ArrayList<>();

    private CompletableFuture<Object> stalled(FileQueue queue) {
        return queue.submit(() -> {
            assertTrue(file.await(30, TimeUnit.SECONDS));
            done.add("primo");
            return null;
        });
    }

    @Test
    void chiChiedeNonAspettaEILavoriArrivanoNellOrdine() {
        FileQueue queue = new FileQueue("prova");
        stalled(queue);
        CompletableFuture<Object> second = queue.submit(() -> done.add("secondo"));
        CompletableFuture<String> read = queue.submit(() -> String.join(",", done));
        assertFalse(second.isDone(), "il secondo lavoro non ha aspettato il primo");
        file.countDown();
        assertEquals("primo,secondo", read.join());
    }

    @Test
    void unErroreArrivaAChiHaChiestoENonFermaLaCoda() {
        FileQueue queue = new FileQueue("prova");
        IOException broken = new IOException("disco pieno");
        CompletableFuture<Object> failed = queue.submit(() -> {
            throw broken;
        });
        CompletableFuture<String> next = queue.submit(() -> "poi");
        assertSame(broken, assertThrows(CompletionException.class, failed::join).getCause());
        assertEquals("poi", next.join());
    }

    @Test
    void allaChiusuraILavoriChiestiSiCompletano() {
        FileQueue queue = new FileQueue("prova");
        stalled(queue);
        queue.submit(() -> done.add("secondo"));
        assertFalse(queue.close(Duration.ofMillis(10)), "il file è ancora fermo");
        file.countDown();
        assertTrue(queue.close(Duration.ofSeconds(30)));
        assertEquals(List.of("primo", "secondo"), done);
        CompletableFuture<String> late = queue.submit(() -> "tardi");
        assertInstanceOf(RejectedExecutionException.class,
                assertThrows(CompletionException.class, late::join).getCause());
    }
}
