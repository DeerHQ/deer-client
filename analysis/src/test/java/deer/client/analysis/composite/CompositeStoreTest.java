package deer.client.analysis.composite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Due attività composte non si pestano il nome. */
class CompositeStoreTest {
    private static final CompositeTask ALBA = wait("Alba", 1);
    private static final CompositeTask SERA = wait("Sera", 9);

    @TempDir
    Path dir;
    private CompositeStore store;

    private static CompositeTask wait(String name, int seconds) {
        return new CompositeTask(name, List.of(CompositeTask.Step.waitFor(seconds)));
    }

    private List<CompositeTask> onDisk() throws IOException {
        return new CompositeStore(dir).all();
    }

    @BeforeEach
    void prepara() throws IOException {
        store = new CompositeStore(dir);
        store.save(null, ALBA);
        store.save(null, SERA);
    }

    @Test
    void rinominareConIlNomeDiUnAltraNonCambiaNessunaDelleDue() throws IOException {
        IOException e = assertThrows(IOException.class, () -> store.save("Alba", wait("Sera", 1)));
        assertTrue(e.getMessage().contains("«Sera»"), e.getMessage());
        assertEquals(List.of(ALBA, SERA), onDisk());
    }

    @Test
    void unAttivitaNuovaNonSostituisceQuellaOmonima() throws IOException {
        assertThrows(IOException.class, () -> store.save(null, wait("Sera", 1)));
        assertEquals(List.of(ALBA, SERA), onDisk());
    }

    @Test
    void siRinominaESiModificaLasciandoStareLeAltre() throws IOException {
        store.save("Alba", wait("Mattina", 2));
        assertEquals(List.of(wait("Mattina", 2), SERA), onDisk());
        store.save("Sera", wait("Sera", 3));
        assertEquals(List.of(wait("Mattina", 2), wait("Sera", 3)), onDisk());
    }
}
