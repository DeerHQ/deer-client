package deer.client.app.ai.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class McpAppTest {
    @Test
    void laRegistrazioneInClaudeCodeNonContieneIlToken() {
        String r = McpPreferencesPage.registration(7471);
        assertTrue(r.contains("http://127.0.0.1:7471/mcp"));
        assertTrue(r.contains("${DEER_MCP_TOKEN}"));
        assertTrue(r.contains("--mcp-stdio"));
    }

    @Test
    void consentiSempreSiAccendeESiSpegnePerConnessione() {
        McpSettings s = McpSettings.defaults();
        assertFalse(s.enabled());
        s = s.withAlwaysAllow("a", true).withAlwaysAllow("b", true).withAlwaysAllow("a", false);
        assertEquals(List.of("b"), s.alwaysAllow());
        assertEquals(McpSettings.DEFAULT_PORT, new McpSettings(true, 70000, null).port());
    }

    @Test
    void ilLanciatoreLeggeLaPortaDallAmbienteODalFile(@TempDir Path dir) throws Exception {
        Path f = dir.resolve(McpService.ENDPOINT_FILE);
        assertEquals(Optional.empty(), McpLauncher.port(null, f));
        Files.writeString(f, "{\"port\":43210}");
        assertEquals(Optional.of(43210), McpLauncher.port(null, f));
        assertEquals(Optional.of(5000), McpLauncher.port("5000", f));
    }

    /** La policy che vieta l'assistente AI vieta anche il server MCP. */
    @Test
    void laPolicyCheVietaLAssistenteSpegneIlServer() {
        var forbid = new deer.client.core.AdminPolicy(false, java.util.Set.of(), false, true, false, false, false, List.of(),
                List.of());
        try {
            deer.client.app.tools.AdminGuard.install(forbid);
            assertTrue(McpService.policyBlock().isPresent());
        } finally {
            deer.client.app.tools.AdminGuard.install(deer.client.core.AdminPolicy.NONE);
        }
        assertTrue(McpService.policyBlock().isEmpty());
    }
}
