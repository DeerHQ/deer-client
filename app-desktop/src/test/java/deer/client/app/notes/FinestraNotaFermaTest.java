package deer.client.app.notes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.save.FileFermo;
import deer.client.app.save.WriteBehind;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** La finestra di una nota legge e salva con il file fermo. */
class FinestraNotaFermaTest {
    private static final Duration LIMIT = Duration.ofSeconds(30);
    private static final NoteKey TABLE = NoteKey.table("", "clienti");

    @TempDir
    Path dir;

    private final WriteBehind writes = new WriteBehind();

    @Test
    void salvataggiELettureRestanoNellOrdineDellUtente() throws Exception {
        ObjectNotes.init(dir);
        try (FileFermo fermo = new FileFermo(writes, ObjectNotes.turns())) {
            var requested = assertTimeoutPreemptively(LIMIT, () -> {
                var first = ObjectNotes.saving(writes, "c1", TABLE, "Prima.", "");
                var second = ObjectNotes.saving(writes, "c1", TABLE, "Seconda.", "Prima.");
                var read = ObjectNotes.loading(writes, "c1", TABLE);
                assertFalse(first.isDone() || second.isDone() || read.isDone(), "chi chiede non aspetta il file");
                return read;
            });
            fermo.sblocca();
            assertTrue(writes.drain(LIMIT), "la chiusura dell'app aspetta la nota");
            assertEquals("Seconda.", requested.join().text());
            assertTrue(requested.join().project().isEmpty());
        }
        assertEquals("Seconda.", NoteBook.read(dir.resolve(ObjectNotes.LOCAL_FILE)).get("c1", TABLE).orElseThrow());
    }
}
