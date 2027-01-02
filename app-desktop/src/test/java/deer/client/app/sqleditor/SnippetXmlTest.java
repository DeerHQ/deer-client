package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import org.junit.jupiter.api.Test;

class SnippetXmlTest {
    @Test
    void convertePartiVariabiliEDollari() {
        assertEquals("SELECT ${tab:clienti} $$ ${cursor}",
                SnippetXml.convert("SELECT $tab$ $ $end$", Map.of("tab", "clienti")));
    }
}
