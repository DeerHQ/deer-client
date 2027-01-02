package deer.client.db.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class FileStoreTest {
    @Test
    void unNomeNonEsceDallaCartellaScelta() {
        Path folder = Path.of("scarichi");
        assertEquals(folder.resolve("già letto.pdf"), FileStore.target(folder, "già letto.pdf"));
        for (String bad : new String[] {"..", ".", "../x", "a/b", "a\\b", " "}) {
            assertThrows(IllegalArgumentException.class, () -> FileStore.target(folder, bad), bad);
        }
    }
}
