package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.save.WriteBehind;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** La larghezza del cassetto si legge e si scrive fuori dal thread che chiede. */
class LarghezzaCassettoTest {
    @TempDir
    Path dir;

    private final List<Runnable> later = new ArrayList<>();

    private Path file() throws IOException {
        return Files.writeString(dir.resolve(DrawerWidth.FILE), "width=500\n");
    }

    @Test
    void primaDellaLetturaValeLaPredefinita() throws Exception {
        DrawerWidth width = new DrawerWidth(file(), new WriteBehind(), later::add);
        assertFalse(width.loading().isDone());
        assertEquals(DrawerWidth.DEFAULT, width.get());
        later.forEach(Runnable::run);
        assertEquals(500, width.get());
    }

    @Test
    void unaLetturaInRitardoNonSostituisceLaScelta() throws Exception {
        DrawerWidth width = new DrawerWidth(file(), new WriteBehind(), later::add);
        width.choose(300);
        later.forEach(Runnable::run);
        assertEquals(300, width.get());
    }

    @Test
    void laSceltaDelClicSiRicorda() throws Exception {
        Path file = file();
        WriteBehind writes = new WriteBehind();
        DrawerWidth width = new DrawerWidth(file, writes, Runnable::run);
        assertTrue(width.clickPreview(), "acceso se il file non lo dice");
        width.chooseClickPreview(false);
        width.save();
        assertTrue(writes.drain(Duration.ofSeconds(30)));
        DrawerWidth again = new DrawerWidth(file, writes, Runnable::run);
        assertFalse(again.clickPreview());
        assertEquals(500, again.get());
    }

    @Test
    void conUnFileFermoSiScriveLUltimaScelta() throws Exception {
        Path file = file();
        WriteBehind writes = new WriteBehind();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        writes.save(file, "fermo", value -> {
            started.countDown();
            try {
                return release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
        });
        // Se non è ancora cominciata, la scrittura dopo la toglie dalla coda e il file non è più fermo.
        assertTrue(started.await(30, TimeUnit.SECONDS));
        DrawerWidth width = new DrawerWidth(file, writes, Runnable::run);
        width.choose(300);
        var first = width.save();
        width.choose(640);
        var second = width.save();
        assertFalse(first.isDone() || second.isDone(), "la scrittura non aspetta il file");
        release.countDown();
        assertTrue(writes.drain(Duration.ofSeconds(30)));
        assertTrue(Files.readString(file).contains("width=640"));
    }
}
