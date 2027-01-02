package deer.client.connections;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BulkEditFieldsTest {
    @Test
    void cambiaSoloIlCampoScelto() {
        ConnectionProfile p = new ConnectionProfile("1", "n", "sqlite", "h", 5, "d", "u", "", Map.of(),
                Environment.DEV, "f", false, true, false);
        ConnectionProfile out = new BulkEdit(null, null, null, null, 6, null, null, null).apply(List.of(p))
                .getFirst();
        assertEquals(6, out.port());
        assertEquals(p, new BulkEdit(null, null, null, null, 5, null, null, null).apply(List.of(out)).getFirst());
    }
}
