package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import deer.client.app.save.FileFermo;
import deer.client.app.save.FileTurns;
import deer.client.app.save.WriteBehind;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** «Esegui script» con il file fermo: il clic non aspetta, e vale il testo ancora in scrittura. */
class EseguiScriptFermoTest {
    @TempDir
    Path dir;

    @Test
    void theScriptIsReadLaterWithItsQueuedText() throws Exception {
        WriteBehind writes = new WriteBehind();
        Path file = Files.writeString(dir.resolve("esegui.sql"), "SELECT 1;");
        try (FileFermo stuck = new FileFermo(writes, file)) {
            writes.save(file, new StringBuilder("SELECT 2;"), text -> {
                Files.writeString(file, text.toString());
                return true;
            });
            CompletableFuture<String> read = ScriptRunDialog.readScript(writes, file);
            assertFalse(read.isDone());
            stuck.sblocca();
            assertEquals("SELECT 2;", read.get(30, TimeUnit.SECONDS));
        }
    }

    @Test
    void aFailedSaveDoesNotLeaveTheOldTextToRun() throws Exception {
        WriteBehind writes = new WriteBehind();
        Path file = Files.writeString(dir.resolve("esegui.sql"), "SELECT 1;");
        try (FileFermo stuck = new FileFermo(writes, file)) {
            writes.save(file, new StringBuilder("SELECT 2;"), text -> {
                throw new java.io.IOException("disco pieno");
            });
            CompletableFuture<String> read = ScriptRunDialog.readScript(writes, file);
            stuck.sblocca();
            var e = assertThrows(ExecutionException.class, () -> read.get(30, TimeUnit.SECONDS));
            assertInstanceOf(FileTurns.SaveFailed.class, e.getCause());
        }
    }

    @Test
    void theScriptWaitsForTheSaveThroughALinkedFolder() throws Exception {
        WriteBehind writes = new WriteBehind();
        Path real = Files.createDirectory(dir.resolve("vera"));
        Path linked;
        try {
            linked = Files.createSymbolicLink(dir.resolve("collegata"), real);
        } catch (java.io.IOException | UnsupportedOperationException e) {
            org.junit.jupiter.api.Assumptions.abort("collegamenti simbolici non disponibili: " + e);
            return;
        }
        Path file = Files.writeString(real.resolve("esegui.sql"), "SELECT 1;");
        Path written = linked.resolve("esegui.sql");
        try (FileFermo stuck = new FileFermo(writes, written)) {
            writes.save(written, new StringBuilder("SELECT 2;"), text -> {
                Files.writeString(written, text.toString());
                return true;
            });
            CompletableFuture<String> read = ScriptRunDialog.readScript(writes, file);
            assertThrows(TimeoutException.class, () -> read.get(1, TimeUnit.SECONDS));
            stuck.sblocca();
            assertEquals("SELECT 2;", read.get(30, TimeUnit.SECONDS));
        }
    }
}
