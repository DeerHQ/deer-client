package deer.client.connections;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.core.Environment;
import java.util.List;
import org.junit.jupiter.api.Test;

class BulkEditTest {
    @Test
    void senzaCampiSceltiNonCambiaNulla() {
        assertEquals(List.of(), new BulkEdit(null, null, null).apply(List.of()));
        assertEquals(List.of(), BulkEdit.duplicates(List.of()));
        assertEquals(List.of(), new BulkEdit(Environment.values()[0], "a", true).apply(List.of()));
    }
}
