package deer.client.app.save;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.JsonFileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Un file di scelte tenuto in memoria. */
class KeptFileTest {
    record Choice(String name) {}

    @TempDir
    Path dir;
    private final WriteBehind writes = new WriteBehind();

    private KeptFile<Choice> kept(Path file) {
        return new KeptFile<>(writes, file, Choice.class);
    }

    @Test
    void siLeggeUnaVoltaSola() throws Exception {
        Path file = dir.resolve("scelte.json");
        new JsonFileStore<>(file, Choice.class).write(new Choice("prima"));
        KeptFile<Choice> kept = kept(file);
        kept.load();
        Files.delete(file);
        kept.load();
        assertEquals(Optional.of(new Choice("prima")), kept.get());
    }

    @Test
    void unFileIllegibileValeComeAssente() throws Exception {
        Path file = Files.writeString(dir.resolve("scelte.json"), "{ non è json");
        assertEquals(Optional.empty(), kept(file).get());
        assertEquals(Optional.empty(), kept(dir.resolve("assente.json")).get());
    }

    @Test
    void unaSceltaValeSubitoAncheConIlFileFermo() throws Exception {
        Path file = dir.resolve("scelte.json");
        KeptFile<Choice> kept = kept(file);
        try (FileFermo fermo = new FileFermo(writes, file)) {
            var first = kept.set(new Choice("prima"));
            var last = kept.set(new Choice("ultima"));
            assertFalse(first.isDone() && last.isDone(), "chi sceglie non aspetta il file");
            assertEquals(Optional.of(new Choice("ultima")), kept.get());
            fermo.sblocca();
            assertTrue(writes.drain(Duration.ofSeconds(30)));
        }
        assertEquals(Optional.of(new Choice("ultima")), new JsonFileStore<>(file, Choice.class).read());
    }

    @Test
    void unaSceltaFattaPrimaDellaLetturaResta() throws Exception {
        Path file = dir.resolve("scelte.json");
        new JsonFileStore<>(file, Choice.class).write(new Choice("dal disco"));
        KeptFile<Choice> kept = kept(file);
        var written = kept.set(new Choice("scelta"));
        kept.load();
        assertEquals(Optional.of(new Choice("scelta")), kept.get());
        written.join();
    }

    @Test
    void unFileCheNonSiScriveLoDiceELaSceltaResta() throws Exception {
        // Il posto della cartella è occupato da un file: scrivere non può riuscire.
        Path taken = Files.writeString(dir.resolve("occupata"), "");
        KeptFile<Choice> kept = kept(taken.resolve("scelte.json"));
        assertThrows(CompletionException.class, kept.set(new Choice("scelta"))::join);
        assertEquals(Optional.of(new Choice("scelta")), kept.get());
    }
}
