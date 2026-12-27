package deer.client.app.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.app.save.WriteBehind;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Quali chiavi ci sono, senza chiederlo ogni volta all'archivio. */
class AiMemoryTest {
    @TempDir
    Path dir;

    private AiMemory memory() {
        return new AiMemory(dir, new WriteBehind());
    }

    @Test
    void unaChiaveNonCercataNonHaRisposta() {
        AiMemory memory = memory();
        assertEquals(Optional.empty(), memory.hasKey("k"));
        memory.lookFor("k", () -> true);
        assertEquals(Optional.of(true), memory.hasKey("k"));
        memory.lookFor("k", () -> false);
        assertEquals(Optional.of(false), memory.hasKey("k"), "un secondo controllo aggiorna il primo");
    }

    @Test
    void unaChiaveCambiataMentreLaSiCercaVince() {
        AiMemory memory = memory();
        memory.lookFor("k", () -> {
            memory.keyChanged("k", true);
            return false;
        });
        assertEquals(Optional.of(true), memory.hasKey("k"), "salvata durante la ricerca");
        memory.lookFor("k", () -> {
            memory.keyChanged("k", false);
            return true;
        });
        assertEquals(Optional.of(false), memory.hasKey("k"), "cancellata durante la ricerca");
    }
}
