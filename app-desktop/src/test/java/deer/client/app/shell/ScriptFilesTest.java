package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ScriptFilesTest {
    @TempDir
    Path dir;

    @Test
    void unoScriptNuovoCreaLaCartellaEPrendeUnNomeLibero() throws Exception {
        Path folder = dir.resolve("script");

        assertEquals(folder.resolve("script.sql"), ScriptFiles.create(folder, "script", ".sql"));
        assertEquals(folder.resolve("script-2.sql"), ScriptFiles.create(folder, "script", ".sql"));
    }

    @Test
    void gliScriptCreatiInsiemeHannoNomiDiversi() {
        List<CompletableFuture<Path>> asked = new ArrayList<>();
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 40; i++) {
                asked.add(ScriptFiles.submit(threads, () -> ScriptFiles.create(dir, "script", ".sql")));
            }
        }

        assertEquals(40, new HashSet<>(asked.stream().map(CompletableFuture::join).toList()).size());
    }

    @Test
    void siToglieSoloUnFileRimastoVuoto() throws Exception {
        Path empty = Files.createFile(dir.resolve("vuoto.sql"));
        Path written = Files.writeString(dir.resolve("scritto.sql"), "SELECT 1;\n");

        assertTrue(ScriptFiles.deleteIfEmpty(empty));
        assertFalse(ScriptFiles.deleteIfEmpty(empty), "non c'è già più");
        assertFalse(ScriptFiles.deleteIfEmpty(written));
        assertFalse(Files.exists(empty));
        assertTrue(Files.exists(written));
    }

    @Test
    void deiFileRecentiSiDiceQualiMancano() throws Exception {
        Path here = Files.createFile(dir.resolve("qui.sql"));
        String gone = dir.resolve("sparito.sql").toString();

        assertEquals(Set.of(gone), ScriptFiles.missing(List.of(here.toString(), gone)));
        ScriptFiles.require(here);
        assertThrows(NoSuchFileException.class, () -> ScriptFiles.require(Path.of(gone)));
    }

    @Test
    void lErroreDelLavoroArrivaNelFuture() {
        CompletableFuture<String> read = ScriptFiles.submit(Runnable::run,
                () -> ScriptFiles.read(dir.resolve("sparito.sql")));

        CompletionException e = assertThrows(CompletionException.class, read::join);
        assertInstanceOf(NoSuchFileException.class, e.getCause());
    }
}
