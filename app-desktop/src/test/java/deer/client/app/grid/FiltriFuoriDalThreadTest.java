package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.save.WriteBehind;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** La cronologia dei filtri si legge e si scrive fuori dal thread che chiede. */
class FiltriFuoriDalThreadTest {
    @TempDir
    Path dir;

    @Test
    void laLetturaNonSiFaSulThreadChiChiede() {
        List<Runnable> later = new ArrayList<>();
        var loading = FilterHistory.load(dir, new WriteBehind(), later::add);
        assertFalse(loading.isDone(), "letto sul thread di chi chiede");
        later.forEach(Runnable::run);
        assertTrue(loading.isDone());
        assertEquals(loading.join(), FilterHistory.load(dir, new WriteBehind(), later::add).join());
    }

    @Test
    void conUnFileFermoLeModificheTornanoSubitoEArrivanoInOrdine() throws Exception {
        Path file = dir.resolve(FilterHistory.FILE_NAME);
        WriteBehind writes = new WriteBehind();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        writes.save(file, "fermo", value -> {
            started.countDown();
            try {
                return release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new java.io.IOException(e);
            }
        });
        // Se non è ancora cominciata, la scrittura dopo la toglie dalla coda e il file non è più fermo.
        assertTrue(started.await(30, TimeUnit.SECONDS));
        FilterHistory store = new FilterHistory(file, writes);

        var first = store.remember("t", "a = 1", "");
        var second = store.remember("t", "a = 2", "");
        var third = store.setDefault("t", new FilterHistory.DefaultFilter("a = 2", ""));

        assertFalse(first.isDone() || second.isDone() || third.isDone(), "la scrittura non aspetta il file");
        assertEquals(List.of("a = 2", "a = 1"), store.whereHistory("t"));
        release.countDown();
        assertTrue(writes.drain(Duration.ofSeconds(30)));
        FilterHistory again = new FilterHistory(file);
        assertEquals(List.of("a = 2", "a = 1"), again.whereHistory("t"));
        assertEquals("a = 2", again.defaultFilter("t").orElseThrow().where());
    }
}
