package deer.client.app.admin;

import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class ExportSaveTest {
    @Test
    void unNomeNonEsceDallaCartella() {
        assertThrows(IllegalArgumentException.class, () -> ExportSave.inside(Path.of("/tmp/a"), "../b"));
    }
}
