package deer.client.app.save;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Il salvataggio di notebook e modelli con un file fermo. */
class DocumentSavingTest {
    @TempDir
    Path dir;

    private final WriteBehind writes = new WriteBehind();
    /** Il thread dell'interfaccia: gli esiti si applicano quando lo dice la prova. */
    private final ConcurrentLinkedQueue<Runnable> ui = new ConcurrentLinkedQueue<>();
    private final List<String> written = new ArrayList<>();
    private final List<String> saved = new ArrayList<>();
    private final List<Throwable> failed = new ArrayList<>();
    private final DocumentSaving<String> saving = new DocumentSaving<>(writes, ui::add, (value, file) -> {
        written.add(value);
        Files.writeString(file, value);
    });

    private CompletableFuture<Boolean> save(Path file, String value) {
        return saving.save(file, value, (target, text) -> saved.add(target.getFileName() + " " + text), failed::add);
    }

    private void finish() {
        assertTrue(writes.drain(Duration.ofSeconds(30)));
        for (Runnable next = ui.poll(); next != null; next = ui.poll()) {
            next.run();
        }
    }

    @Test
    void repeatedSavesOnAStuckFileWriteOnlyTheLastDocument() throws Exception {
        Path file = dir.resolve("m.deermodel");
        try (FileFermo stuck = new FileFermo(writes, file)) {
            CompletableFuture<Boolean> first = save(file, "uno");
            CompletableFuture<Boolean> second = save(file, "due");
            CompletableFuture<Boolean> third = save(file, "tre");
            assertFalse(third.isDone());
            assertEquals(Optional.of(file), saving.pending());
            assertFalse(Files.exists(file));
            stuck.sblocca();
            finish();
            assertTrue(first.join() && second.join() && third.join());
        }
        assertEquals(List.of("tre"), written);
        assertEquals(List.of("m.deermodel tre"), saved);
        assertEquals("tre", Files.readString(file));
        assertEquals(Optional.empty(), saving.pending());
    }

    @Test
    void aFailedWriteIsSaidOnceAndTheDocumentStaysUnsaved() throws Exception {
        Path file = Files.createDirectory(dir.resolve("cartella"));
        try (FileFermo stuck = new FileFermo(writes, file)) {
            CompletableFuture<Boolean> first = save(file, "uno");
            CompletableFuture<Boolean> second = save(file, "due");
            stuck.sblocca();
            finish();
            assertFalse(first.join());
            assertFalse(second.join());
        }
        assertEquals(1, failed.size());
        assertTrue(failed.getFirst() instanceof IOException, failed.toString());
        assertEquals(List.of(), saved);
        assertEquals(Optional.empty(), saving.pending());
    }

    @Test
    void beforeExitingAFinishedFailureIsSaidAtOnce() throws Exception {
        Path file = Files.createDirectory(dir.resolve("cartella"));
        CompletableFuture<Boolean> done = save(file, "uno");
        assertTrue(writes.drain(Duration.ofSeconds(30)));
        // Il giro dell'interfaccia non è ancora passato.
        assertFalse(done.isDone());
        assertFalse(DocumentSaving.settle(writes));
        assertEquals(1, failed.size());
        assertFalse(done.join());
        finish();
        assertEquals(1, failed.size());
        assertTrue(DocumentSaving.settle(writes));
    }

    @Test
    void beforeExitingASuccessIsAppliedAndAStuckWriteIsNotWaited() throws Exception {
        Path written = dir.resolve("a.deernb");
        Path waiting = dir.resolve("b.deernb");
        try (FileFermo stuck = new FileFermo(writes, waiting)) {
            save(written, "uno");
            CompletableFuture<Boolean> blocked = save(waiting, "due");
            assertTrue(writes.await(written, Duration.ofSeconds(30)));
            assertTrue(DocumentSaving.settle(writes));
            assertEquals(List.of("a.deernb uno"), saved);
            assertFalse(blocked.isDone());
            stuck.sblocca();
            finish();
        }
        assertEquals(List.of("a.deernb uno", "b.deernb due"), saved);
    }

    @Test
    void afterANewDocumentTheOldWriteEndsButDoesNotTouchIt() throws Exception {
        Path file = dir.resolve("prima.deernb");
        try (FileFermo stuck = new FileFermo(writes, file)) {
            CompletableFuture<Boolean> old = save(file, "vecchio");
            saving.forget();
            assertEquals(Optional.empty(), saving.pending());
            stuck.sblocca();
            finish();
            assertTrue(old.join());
        }
        assertEquals("vecchio", Files.readString(file));
        assertEquals(List.of(), saved);
    }
}
