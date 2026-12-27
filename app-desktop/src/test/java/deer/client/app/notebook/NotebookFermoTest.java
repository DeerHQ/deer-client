package deer.client.app.notebook;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.save.DocumentSaving;
import deer.client.app.save.FileFermo;
import deer.client.app.save.FileTurns;
import deer.client.app.save.WriteBehind;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Apertura ed esportazione di un notebook con un file fermo. */
class NotebookFermoTest {
    @TempDir
    Path dir;

    private final WriteBehind writes = new WriteBehind();
    private final Notebook notebook = NotebookFile.normalize(new Notebook(Notebook.FORMAT, "Prova",
            Notebook.Settings.DEFAULT, List.of(new Notebook.Cell("t", Notebook.Kind.MARKDOWN, null, null, "# Ciao",
                    null, null))));

    @Test
    void openingWaitsForTheFileOutsideTheCaller() throws Exception {
        Path file = dir.resolve("a.deernb");
        NotebookFile.write(notebook, file);
        try (FileFermo stuck = new FileFermo(writes, file)) {
            CompletableFuture<Notebook> read = FileTurns.submit(writes, file, () -> NotebookFile.read(file));
            assertFalse(read.isDone());
            stuck.sblocca();
            assertEquals("Prova", read.get(30, TimeUnit.SECONDS).title());
        }
    }

    @Test
    void exportingWritesTheFileLater() throws Exception {
        for (boolean pdf : new boolean[] {false, true}) {
            Path file = dir.resolve(pdf ? "a.pdf" : "a.html");
            try (FileFermo stuck = new FileFermo(writes, file)) {
                CompletableFuture<Boolean> written = NotebookExport.exporting(writes, Runnable::run).save(file,
                        new NotebookExport.Job(notebook, Map.of(), pdf), (target, job) -> { },
                        e -> { throw new AssertionError(e); });
                assertFalse(written.isDone());
                assertFalse(Files.exists(file));
                stuck.sblocca();
                written.get(30, TimeUnit.SECONDS);
                assertFalse(Files.readAllBytes(file).length == 0);
            }
        }
    }

    @Test
    void savingWritesTheFileLater() throws Exception {
        Path file = dir.resolve("s.deernb");
        DocumentSaving<Notebook> saving = new DocumentSaving<>(writes, Runnable::run, NotebookFile::write);
        try (FileFermo stuck = new FileFermo(writes, file)) {
            CompletableFuture<Boolean> saved = saving.save(file, notebook, (target, value) -> { },
                    e -> { throw new AssertionError(e); });
            assertFalse(saved.isDone());
            assertFalse(Files.exists(file));
            stuck.sblocca();
            assertTrue(saved.get(30, TimeUnit.SECONDS));
            assertEquals("Prova", NotebookFile.read(file).title());
        }
    }

    @Test
    void anExportThatFailsWhileExitingStopsTheExit() throws Exception {
        // Al posto del file c'è una cartella: la scrittura non riesce.
        Path file = Files.createDirectory(dir.resolve("cartella.html"));
        List<Throwable> failed = new ArrayList<>();
        // Il giro dell'interfaccia non passa: uscendo, l'esito si deve applicare lo stesso.
        CompletableFuture<Boolean> done = NotebookExport.exporting(writes, task -> { }).save(file,
                new NotebookExport.Job(notebook, Map.of(), false), (target, job) -> { }, failed::add);
        assertTrue(writes.drain(Duration.ofSeconds(30)));
        assertFalse(DocumentSaving.settle(writes));
        assertEquals(1, failed.size());
        assertFalse(done.join());
    }
}
