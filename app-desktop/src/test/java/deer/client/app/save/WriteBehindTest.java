package deer.client.app.save;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Le scritture fuori dal thread JavaFX, con un file fermo alla prima. */
class WriteBehindTest {
    private static final Path FILE = Path.of("fermo.txt");
    private final WriteBehind writes = new WriteBehind();
    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch started = new CountDownLatch(1);
    private final List<String> done = new CopyOnWriteArrayList<>();

    @AfterEach
    void sblocca() {
        release.countDown();
    }

    private boolean stalled(String value) throws IOException {
        started.countDown();
        try {
            if (!release.await(30, TimeUnit.SECONDS)) {
                throw new IOException("il file non si è mai sbloccato");
            }
        } catch (InterruptedException e) {
            throw new IOException(e);
        }
        done.add(value);
        return true;
    }

    private CompletableFuture<WriteBehind.Written<String>> first() throws InterruptedException {
        var future = writes.save(FILE, "uno", this::stalled);
        assertTrue(started.await(30, TimeUnit.SECONDS));
        return future;
    }

    @Test
    void unFileFermoNonAccumulaEScriveLoStatoPiuRecente() throws Exception {
        var running = first();
        var second = writes.save(FILE, "due", this::stalled);
        var third = writes.save(FILE, "tre", this::stalled);
        var fourth = writes.save(FILE, "quattro", this::stalled);
        assertSame(second, third, "due richieste in attesa invece di una");
        assertSame(second, fourth);
        assertFalse(running.isDone(), "chi chiede non deve aver aspettato il file");
        assertEquals(Optional.of("quattro"), writes.pending(FILE, String.class));
        release.countDown();
        assertEquals("quattro", second.join().value());
        assertEquals(List.of("uno", "quattro"), done);
        assertTrue(writes.drain(Duration.ofSeconds(30)));
        assertEquals(Optional.empty(), writes.pending(FILE, String.class));
    }

    @Test
    void unFileFermoNonFermaGliAltri() throws Exception {
        var running = first();
        var other = writes.save(Path.of("libero.txt"), "altro", value -> done.add(value));
        other.get(30, TimeUnit.SECONDS);
        assertEquals(List.of("altro"), done);
        assertFalse(running.isDone());
    }

    @Test
    void unErroreArrivaAChiHaChiestoEIlFileSiScriveAncora() throws Exception {
        IOException broken = new IOException("disco pieno");
        var failed = writes.save(FILE, "uno", value -> {
            throw broken;
        });
        assertSame(broken, assertThrows(CompletionException.class, failed::join).getCause());
        assertTrue(writes.drain(Duration.ofSeconds(30)), "un errore non è una scrittura in attesa");
        assertEquals(Optional.empty(), writes.pending(FILE, String.class));
        writes.save(FILE, "due", value -> done.add(value)).join();
        assertEquals(List.of("due"), done);
    }

    @Test
    void allaChiusuraSiAspettaFinoAlLimite() throws Exception {
        first();
        writes.save(FILE, "due", this::stalled);
        assertFalse(writes.drain(Duration.ofMillis(50)), "il file è ancora fermo");
        release.countDown();
        assertTrue(writes.drain(Duration.ofSeconds(30)));
        assertEquals(List.of("uno", "due"), done);
    }

    @Test
    void unFileLasciatoNonSiAspettaGliAltriSi() throws Exception {
        first();
        // Una richiesta successiva sullo stesso file resta lasciata: non si aspetta all'infinito.
        writes.save(FILE, "due", this::stalled);
        var left = java.util.Set.copyOf(writes.unfinished(String.class));
        assertEquals(1, left.size());
        assertTrue(writes.drain(Duration.ofMillis(50), left));
        CountDownLatch other = new CountDownLatch(1);
        writes.save(Path.of("sessione.json"), "poi", value -> {
            try {
                return other.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
        });
        assertFalse(writes.drain(Duration.ofMillis(50), left), "chiesta dopo: si aspetta");
        other.countDown();
        assertTrue(writes.drain(Duration.ofSeconds(30), left));
        assertFalse(writes.drain(Duration.ofMillis(50)), "il file lasciato è ancora fermo");
    }

    @Test
    void siToglieSoloLAttesaAutomaticaDiChiLaChiede() throws Exception {
        first();
        Object tab = new Object();
        var mine = writes.submit(FILE, "auto", this::stalled, tab, true, (old, next) -> next);
        writes.cancelAutomatic(FILE, new Object());
        assertFalse(mine.isDone(), "tolta da chi non l'ha chiesta");
        writes.cancelAutomatic(FILE, tab);
        assertTrue(mine.isCancelled());
        var manual = writes.submit(FILE, "a mano", this::stalled, tab, false, (old, next) -> next);
        writes.cancelAutomatic(FILE, tab);
        assertFalse(manual.isDone(), "un salvataggio a mano non si toglie");
        release.countDown();
        manual.join();
        assertEquals(List.of("uno", "a mano"), done);
    }

    @Test
    void leRichiesteDiDueSchedeSulloStessoFileNonSiUniscono() throws Exception {
        first();
        Object one = new Object();
        Object two = new Object();
        var a = writes.submit(FILE, "a1", this::stalled, one, false, (old, next) -> next);
        var b = writes.submit(FILE, "b", this::stalled, two, false, (old, next) -> next);
        var again = writes.submit(FILE, "a2", this::stalled, one, false, (old, next) -> next);
        assertSame(a, again, "una sola in attesa per chi la chiede");
        assertEquals(Optional.of("a2"), writes.pending(FILE, String.class), "l'ultima richiesta");
        release.countDown();
        assertEquals("b", b.join().value());
        assertEquals("a2", a.join().value());
        assertEquals(List.of("uno", "b", "a2"), done, "nell'ordine dell'ultima richiesta di ognuna");
        assertTrue(writes.drain(Duration.ofSeconds(30)));
    }
}
