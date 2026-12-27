package deer.client.app.save;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Il file fermo delle prove dice se si è liberato prima del tempo. */
class FileFermoTest {
    private static final Path FILE = Path.of("fermo.json");
    private static final Duration LONG = Duration.ofSeconds(30);

    @Test
    void aFileFreedByItsLimitFailsTheTest() throws Exception {
        WriteBehind writes = new WriteBehind();
        FileFermo fermo = new FileFermo(writes, FILE, Duration.ofMillis(100));
        assertTrue(writes.drain(LONG));

        // Sbloccarlo dopo non cancella ciò che è successo.
        fermo.sblocca();
        AssertionError problem = assertThrows(AssertionError.class, fermo::close);
        assertTrue(problem.getMessage().contains("fermo.json"), problem.getMessage());
    }

    @Test
    void aFileFreedByTheTestIsFine() throws Exception {
        WriteBehind writes = new WriteBehind();
        FileFermo fermo = new FileFermo(writes, FILE);
        fermo.sblocca();
        assertTrue(writes.drain(LONG));

        assertDoesNotThrow(fermo::close);
    }
}
