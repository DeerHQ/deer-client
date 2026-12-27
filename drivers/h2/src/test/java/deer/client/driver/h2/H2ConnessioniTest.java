package deer.client.driver.h2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Come H2 si riconosce: URL, nomi degli altri strumenti, estensione doppia dei file. */
class H2ConnessioniTest {
    @Test
    void h2SiRiconosceDaUrlNomiEFile() {
        var plugin = new H2Plugin();
        assertTrue(plugin.acceptsUrl("jdbc:h2:file:/tmp/x"));
        assertTrue(plugin.knownNames().containsAll(List.of("h2", "h2_embedded", "h2.unified")));
        assertEquals(List.of("mv.db"), plugin.fileExtensions());
        assertTrue(plugin.discoveryPorts().isEmpty());
    }
}
