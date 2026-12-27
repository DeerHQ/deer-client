package deer.client.app.notes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Navigator e completamento leggono le note senza toccare il disco. */
class NoteFuoriDalThreadTest {
    private static final NoteKey TABLE = NoteKey.table("", "clienti");

    @TempDir
    Path dir;

    private void write(String text) throws IOException {
        NoteBook book = new NoteBook();
        book.put("c1", TABLE, text);
        book.write(dir.resolve(ObjectNotes.LOCAL_FILE));
    }

    @Test
    void conUnFileFermoPeekRispondeSubitoEPoiAvvisa() throws Exception {
        write("Anagrafica.");
        ObjectNotes.init(dir);
        CountDownLatch changed = new CountDownLatch(1);
        Runnable listener = changed::countDown;
        ObjectNotes.onChange(listener);
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        // Chi legge il file tiene il lucchetto della classe: così si ferma la lettura.
        Thread stalled = new Thread(() -> {
            synchronized (ObjectNotes.class) {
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
            assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
                assertTrue(ObjectNotes.ready());
                assertEquals(Optional.empty(), ObjectNotes.peek("c1", TABLE));
            });
            release.countDown();
            assertTrue(changed.await(30, TimeUnit.SECONDS), "nessun avviso dopo la lettura");
            assertEquals(Optional.of("Anagrafica."), ObjectNotes.peek("c1", TABLE));
        } finally {
            release.countDown();
            ObjectNotes.removeListener(listener);
        }
    }

    @Test
    void unaNotaScrittaSiVedeSubito() throws Exception {
        ObjectNotes.init(dir);
        ObjectNotes.put("c1", TABLE, "Nuova.");
        assertEquals(Optional.of("Nuova."), ObjectNotes.peek("c1", TABLE));
    }
}
