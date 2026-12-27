package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.save.FileFermo;
import deer.client.app.save.WriteBehind;
import deer.client.app.sqleditor.ScriptCommands;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.ReplacingWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code @include} ed {@code @export} con un file fermo: l'istruzione aspetta, chi chiede no. */
class PreparazioneScriptTest {
    @TempDir
    Path dir;

    private final WriteBehind writes = new WriteBehind();
    private final ExecutorService background = Executors.newVirtualThreadPerTaskExecutor();

    @AfterEach
    void stop() {
        background.shutdown();
    }

    private List<SqlStatement> split(String script) {
        return new SqlScriptSplitter(SqlFlavor.STANDARD).split(script);
    }

    @Test
    void includedFilesAreReadLaterWithTheirQueuedText() throws Exception {
        Path included = Files.writeString(dir.resolve("incluso.sql"), "select 'vecchio';\n");
        List<SqlStatement> asked = split("@include \"" + included + "\"\nselect 2;\n");
        assertTrue(ScriptCommands.hasIncludes(asked, SqlFlavor.STANDARD));
        assertFalse(ScriptCommands.hasIncludes(split("select 1;"), SqlFlavor.STANDARD));
        try (FileFermo stuck = new FileFermo(writes, included.toRealPath())) {
            writes.save(included.toRealPath(), new StringBuilder("select 'nuovo';\n"), text -> {
                Files.writeString(included, text.toString());
                return true;
            });
            CompletableFuture<List<SqlStatement>> expanded = ScriptPreparation.include(writes, background, asked,
                    null, SqlFlavor.STANDARD);
            assertFalse(expanded.isDone());
            stuck.sblocca();
            List<String> texts = expanded.get(30, TimeUnit.SECONDS).stream().map(SqlStatement::text).toList();
            assertEquals(List.of("select 'nuovo'", "select 2"), texts);
        }
    }

    @Test
    void anIncludeWaitsForTheSaveThroughALinkedFolder() throws Exception {
        Path real = Files.createDirectory(dir.resolve("vera"));
        Path linked;
        try {
            linked = Files.createSymbolicLink(dir.resolve("collegata"), real);
        } catch (java.io.IOException | UnsupportedOperationException e) {
            org.junit.jupiter.api.Assumptions.abort("collegamenti simbolici non disponibili: " + e);
            return;
        }
        Files.writeString(real.resolve("incluso.sql"), "select 'vecchio';\n");
        Path written = linked.resolve("incluso.sql");
        // La scheda salva sul percorso collegato, l'@include legge quello vero.
        try (FileFermo stuck = new FileFermo(writes, written)) {
            writes.save(written, new StringBuilder("select 'nuovo';\n"), text -> {
                Files.writeString(written, text.toString());
                return true;
            });
            CompletableFuture<List<SqlStatement>> expanded = ScriptPreparation.include(writes, background,
                    split("@include \"" + written + "\"\n"), null, SqlFlavor.STANDARD);
            org.junit.jupiter.api.Assertions.assertThrows(java.util.concurrent.TimeoutException.class,
                    () -> expanded.get(1, TimeUnit.SECONDS));
            stuck.sblocca();
            assertEquals(List.of("select 'nuovo'"),
                    expanded.get(30, TimeUnit.SECONDS).stream().map(SqlStatement::text).toList());
        }
    }

    @Test
    void anIncludeDoesNotRunTheOldTextWhenTheQueuedSaveFails() throws Exception {
        Path included = Files.writeString(dir.resolve("incluso.sql"), "select 'vecchio';\n").toRealPath();
        try (FileFermo stuck = new FileFermo(writes, included)) {
            var saved = writes.save(included, new StringBuilder("select 'nuovo';\n"), text -> {
                throw new java.io.IOException("disco pieno");
            });
            CompletableFuture<List<SqlStatement>> expanded = ScriptPreparation.include(writes, background,
                    split("@include \"" + included + "\"\n"), null, SqlFlavor.STANDARD);
            stuck.sblocca();
            var e = org.junit.jupiter.api.Assertions.assertThrows(java.util.concurrent.ExecutionException.class,
                    () -> expanded.get(30, TimeUnit.SECONDS));
            assertTrue(e.getCause() instanceof deer.client.app.save.FileTurns.SaveFailed, e.toString());
            assertTrue(e.getCause().getMessage().contains("disco pieno"), e.getCause().getMessage());
            assertTrue(saved.isCompletedExceptionally());
        }
    }

    @Test
    void aMissingIncludeStillSaysSo() {
        CompletableFuture<List<SqlStatement>> expanded = ScriptPreparation.include(writes, background,
                split("@include \"" + dir.resolve("manca.sql") + "\"\n"), null, SqlFlavor.STANDARD);
        CompletionException e = org.junit.jupiter.api.Assertions.assertThrows(CompletionException.class,
                expanded::join);
        assertTrue(e.getCause() instanceof ScriptCommands.CommandException, e.toString());
        assertTrue(e.getCause().getMessage().contains("manca.sql"), e.getCause().getMessage());
    }

    @Test
    void theExportFileIsOpenedLater() throws Exception {
        Path file = dir.resolve("sotto").resolve("righe.csv");
        var target = ScriptCommands.exportTarget("@export \"" + file + "\"", null);
        try (FileFermo stuck = new FileFermo(writes, file)) {
            CompletableFuture<ReplacingWriter> opened = ScriptPreparation.openExport(writes, target,
                    ExportOptions.defaults(), Throwable::toString, new AtomicBoolean());
            assertFalse(opened.isDone());
            assertFalse(Files.exists(file.getParent()));
            stuck.sblocca();
            ReplacingWriter writer = opened.get(30, TimeUnit.SECONDS);
            writer.complete();
            writer.close();
            assertTrue(Files.exists(file));
        }
    }

    @Test
    void anAbandonedExportLeavesTheFileAsItWas() throws Exception {
        Path file = Files.writeString(dir.resolve("righe.csv"), "esportazione di prima\n");
        var target = ScriptCommands.exportTarget("@export \"" + file + "\"", null);
        AtomicBoolean abandoned = new AtomicBoolean();
        try (FileFermo stuck = new FileFermo(writes, file)) {
            CompletableFuture<ReplacingWriter> opened = ScriptPreparation.openExport(writes, target,
                    ExportOptions.defaults(), Throwable::toString, abandoned);
            // «Annulla» mentre il passo è ancora in coda.
            abandoned.set(true);
            stuck.sblocca();
            assertNull(opened.get(30, TimeUnit.SECONDS));
        }
        assertEquals("esportazione di prima\n", Files.readString(file));
    }
}
