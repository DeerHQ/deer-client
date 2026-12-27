package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/**
 * Il giudizio delle prove con il file fermo, con un thread qualunque al
 * posto di quello JavaFX: un'attesa vera si scopre, un thread lento no.
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class SondaFileFermoTest {
    private static final Duration WINDOW = Duration.ofMillis(300);
    /** Quanto basta per le prove in cui il thread non deve rispondere: più lento è il runner, più è vero. */
    private static final Duration SHORT = Duration.ofSeconds(4);
    /** Per le prove in cui deve rispondere. */
    private static final Duration LONG = Duration.ofSeconds(60);

    /** Un thread con la sua coda, che si può servire anche dentro un'azione, come fa un dialogo. */
    private static final class Loop implements Executor {
        private final BlockingQueue<Runnable> queue = new LinkedBlockingQueue<>();
        private final Thread thread = Thread.ofPlatform().daemon().start(() -> serve(new AtomicBoolean()));

        @Override
        public void execute(Runnable task) {
            queue.add(task);
        }

        void serve(AtomicBoolean closed) {
            while (!closed.get()) {
                try {
                    queue.take().run();
                } catch (InterruptedException e) {
                    return;
                } catch (RuntimeException e) {
                    // Come JavaFX: un'azione che fallisce non ferma il ciclo.
                }
            }
        }
    }

    @TempDir
    Path dir;

    private Loop ui;

    @BeforeEach
    void loop() {
        ui = new Loop();
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void aReadOfTheStuckFileIsFound() throws Exception {
        Path pipe = ProvaFile.pipe(dir.resolve("letto.json"));
        CompletableFuture<String> read = new CompletableFuture<>();

        SondaFileFermo.Outcome seen = watch(() -> read.complete(readString(pipe)),
                () -> Files.writeString(pipe, "arrivato"), SHORT);

        assertNotNull(seen.problem(), "una lettura del file fermo non si scopre");
        // Il file si è liberato e la prova va avanti.
        assertEquals("arrivato", read.get(30, TimeUnit.SECONDS));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void aWriteToTheStuckFileIsFound() throws Exception {
        Path pipe = ProvaFile.pipe(dir.resolve("scritto.json"));
        CompletableFuture<String> written = new CompletableFuture<>();

        SondaFileFermo.Outcome seen = watch(() -> writeString(pipe, "scritto"),
                () -> written.complete(Files.readString(pipe)), SHORT);

        assertNotNull(seen.problem(), "una scrittura nel file fermo non si scopre");
        assertEquals("scritto", written.get(30, TimeUnit.SECONDS));
    }

    /** L'azione risponde, ma due turni dopo un lavoro che ha accodato legge il file. */
    @Test
    @DisabledOnOs(OS.WINDOWS)
    void aReadQueuedByTheActionIsFound() throws Exception {
        Path pipe = ProvaFile.pipe(dir.resolve("dopo.json"));

        SondaFileFermo.Outcome seen = watch(() -> ui.execute(() -> ui.execute(() -> readString(pipe))),
                () -> Files.writeString(pipe, "arrivato"), SHORT);

        assertNotNull(seen.problem(), "una lettura accodata dall'azione non si scopre");
    }

    /** L'attesa finirebbe da sola con il file ancora fermo, e poi il thread risponderebbe. */
    @Test
    void aWaitWithItsOwnLimitIsFound() throws Exception {
        CompletableFuture<Void> file = new CompletableFuture<>();

        SondaFileFermo.Outcome seen = watch(() -> {
            try {
                file.get(40, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }, () -> file.complete(null), LONG);

        assertNotNull(seen.problem(), "un'attesa più breve della scadenza non si scopre");
        assertTrue(seen.waited() >= 1500, "attesa di " + seen.waited() + " ms");
    }

    /** Come il primo caricamento delle classi: il thread lavora più del vecchio limite e non aspetta nessuno. */
    @Test
    void aSlowThreadThatDoesNotWaitIsNotAProblem() throws Exception {
        SondaFileFermo.Outcome seen = watch(() -> {
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (System.nanoTime() < end) {
                Thread.onSpinWait();
            }
        }, () -> { }, LONG);

        assertNull(seen.problem());
        assertTrue(seen.longest() > 1500, "il fermo più lungo non si vede: " + seen.longest() + " ms");
    }

    /** Un dialogo torna solo alla sua chiusura, ma intanto il suo ciclo risponde. */
    @Test
    void aDialogAnswersAndTheFileInsideItIsFound() throws Exception {
        AtomicBoolean closed = new AtomicBoolean();
        assertNull(watch(() -> ui.serve(closed), () -> { }, LONG).problem());

        CompletableFuture<Void> file = new CompletableFuture<>();
        assertNotNull(watch(file::join, () -> file.complete(null), LONG).problem(),
                "un'attesa dentro il dialogo non si scopre");
        ui.execute(() -> closed.set(true));
    }

    @Test
    void anActionThatFailsIsAProblem() throws Exception {
        SondaFileFermo.Outcome seen = watch(() -> {
            throw new IllegalArgumentException("voluto");
        }, () -> { }, LONG);

        assertTrue(seen.problem().contains("voluto"), seen.problem());
    }

    /** Un thread che non torna neanche con il file libero non tiene la prova ad aspettare. */
    @Test
    void aThreadThatNeverComesBackDoesNotHoldTheTest() throws Exception {
        SondaFileFermo probe = new SondaFileFermo(ui, ui.thread, () -> { }, WINDOW, Duration.ofSeconds(1));
        probe.start(() -> new CompletableFuture<Void>().join());

        assertThrows(IllegalStateException.class, probe::settle);
        assertNotNull(probe.stop().problem());
    }

    /** I controlli «con il file fermo» vengono prima del testo, anche se durano più dei tre secondi di prima. */
    @Test
    @DisabledOnOs(OS.WINDOWS)
    void theFileStaysStuckUntilTheChecksAreDone() throws Exception {
        ProvaFile prova = new ProvaFile("sonda", ui, ui.thread);
        Path pipe = ProvaFile.pipe(dir.resolve("controlli.json"));
        CompletableFuture<String> read = new CompletableFuture<>();
        AtomicBoolean checked = new AtomicBoolean();

        prova.stuck(pipe, "arrivato", "lettura in sottofondo", () -> Thread.ofPlatform().daemon()
                .start(() -> read.complete(readString(pipe))), () -> {
                    assertThrows(TimeoutException.class, () -> read.get(4, TimeUnit.SECONDS));
                    checked.set(true);
                });

        assertTrue(checked.get());
        assertEquals("arrivato", read.get(30, TimeUnit.SECONDS));
        assertEquals(List.of(), prova.failures());
        // Tolta la pipe, chi ci scriveva non la ricrea.
        Files.delete(pipe);
        ProvaFile.sleep(1);
        assertFalse(Files.exists(pipe));
    }

    /** Un runner carico: chi legge non ha ancora chiuso quando il testo sarebbe pronto per la lettura dopo. */
    @Test
    @DisabledOnOs(OS.WINDOWS)
    void aSlowReaderGetsTheTextOnce() throws Exception {
        ProvaFile prova = new ProvaFile("sonda", ui, ui.thread);
        Path pipe = ProvaFile.pipe(dir.resolve("lento.json"));
        CompletableFuture<String> first = new CompletableFuture<>();

        prova.stuck(pipe, "arrivato", "lettura lenta", () -> Thread.ofPlatform().daemon()
                .start(() -> first.complete(readSlowly(pipe))));

        assertEquals("arrivato", first.get(30, TimeUnit.SECONDS));
        assertEquals("arrivato", readSlowly(pipe), "seconda lettura");
        assertEquals(List.of(), prova.failures());
        ProvaFile.removePipe(pipe);
    }

    /** Chi scrive nella pipe è nella pausa fra due scritture, o aspetta un lettore: il file nuovo non lo tocca. */
    @Test
    @DisabledOnOs(OS.WINDOWS)
    void theFileThatReplacesThePipeIsNotOverwritten() throws Exception {
        ProvaFile prova = new ProvaFile("sonda", ui, ui.thread);
        for (double pause : new double[] {0, 1}) {
            Path pipe = ProvaFile.pipe(dir.resolve("sostituito.json"));
            CompletableFuture<String> read = new CompletableFuture<>();
            prova.stuck(pipe, "dalla pipe", "lettura in sottofondo", () -> Thread.ofPlatform().daemon()
                    .start(() -> read.complete(readString(pipe))));
            assertEquals("dalla pipe", read.get(30, TimeUnit.SECONDS));
            ProvaFile.sleep(pause);

            ProvaFile.replacePipe(pipe, "nuovo");

            ProvaFile.sleep(1);
            assertEquals("nuovo", Files.readString(pipe), "pausa di " + pause + " s");
        }
        assertEquals(List.of(), prova.failures());
    }

    private SondaFileFermo.Outcome watch(Runnable action, ProvaFile.Steps release, Duration deadline)
            throws Exception {
        SondaFileFermo probe = new SondaFileFermo(ui, ui.thread, release, WINDOW, deadline);
        probe.start(action);
        probe.settle();
        return probe.stop();
    }

    private static String readString(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Legge fino in fondo con una pausa dopo ogni pezzo, più lunga dei 0,3 s che separavano due scritture. */
    private static String readSlowly(Path file) {
        StringBuilder text = new StringBuilder();
        byte[] chunk = new byte[1024];
        try (InputStream in = Files.newInputStream(file)) {
            for (int n = in.read(chunk); n > 0 && text.length() < 200; n = in.read(chunk)) {
                text.append(new String(chunk, 0, n, StandardCharsets.UTF_8));
                ProvaFile.sleep(1);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
        return text.toString();
    }

    private static void writeString(Path file, String text) {
        try {
            Files.writeString(file, text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
