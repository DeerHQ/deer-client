package deer.client.app.save;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.shell.BackgroundTasks;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/** Il lavoro su un file scelto dall'utente non ferma chi lo chiede e si vede tra le attività. */
class LavoroSuUnFileTest {
    private final WriteBehind writes = new WriteBehind();
    private final BackgroundTasks tasks = new BackgroundTasks();
    private final FileWork work = new FileWork(writes, tasks);
    private final CountDownLatch free = new CountDownLatch(1);

    private String stuck() throws IOException {
        try {
            free.await();
        } catch (InterruptedException e) {
            throw new IOException(e);
        }
        return "letto";
    }

    @Test
    void unFileFermoNonFermaChiLoChiedeNéGliAltriFile() throws Exception {
        CompletableFuture<String> slow = work.run("lento", Path.of("fermo.bin"), null, this::stuck);
        assertEquals("altro", work.run("altro", Path.of("altro.bin"), null, () -> "altro").get(10, TimeUnit.SECONDS));
        assertFalse(slow.isDone());
        assertEquals("lento", tasks.tasks().getFirst().title());
        assertEquals(1, tasks.running());
        assertFalse(writes.drain(Duration.ofMillis(50)), "la chiusura dell'app lo aspetta");
        free.countDown();
        assertEquals("letto", slow.get(10, TimeUnit.SECONDS));
        assertEquals(0, tasks.running());
    }

    @Test
    void annullareFinisceSubitoMaIlTurnoDelFileRestaOccupato() throws Exception {
        AtomicBoolean told = new AtomicBoolean();
        Path file = Path.of("fermo.bin");
        CompletableFuture<String> slow = work.run("lento", file, () -> told.set(true), this::stuck);
        CompletableFuture<String> after = work.run("dopo", file, null, () -> "dopo");
        tasks.tasks().stream().filter(t -> t.title().equals("lento")).findFirst().orElseThrow().cancel();
        assertThrows(CancellationException.class, () -> slow.get(1, TimeUnit.SECONDS));
        assertTrue(told.get());
        assertFalse(after.isDone());
        free.countDown();
        assertEquals("dopo", after.get(10, TimeUnit.SECONDS));
    }

    @Test
    void lErroreDelPassoArrivaAChiLoChiede() {
        var e = assertThrows(ExecutionException.class, () -> work.run("rotto", Path.of("a.bin"), null, () -> {
            throw new IOException("disco rotto");
        }).get(10, TimeUnit.SECONDS));
        assertEquals("disco rotto", deer.client.app.Fx.unwrap(e.getCause()).getMessage());
        assertEquals(BackgroundTasks.State.FAILED, tasks.tasks().getFirst().state());
    }
}
