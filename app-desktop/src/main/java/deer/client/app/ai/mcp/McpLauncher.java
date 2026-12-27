package deer.client.app.ai.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.ai.mcp.McpStdioBridge;
import deer.client.connections.CredentialService;
import deer.client.core.Secret;
import deer.client.platform.AppDirectories;
import deer.client.platform.common.DirectoryResolver;
import deer.client.platform.common.PlatformServicesFactory;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Il lanciatore stdio del server MCP: {@code deer-client --mcp-stdio}. Un
 * agente come Claude Code lo avvia come processo; il lanciatore passa i
 * messaggi all'applicazione aperta, sull'endpoint di {@code 127.0.0.1}.
 * La porta viene da {@code DEER_MCP_PORT} o dal file che l'applicazione
 * scrive quando il server si accende; il token da {@code DEER_MCP_TOKEN} o
 * dall'archivio delle credenziali. Nessun segreto passa dagli argomenti.
 * Lo standard output è solo per il protocollo: tutto il resto va su stderr.
 */
public final class McpLauncher {
    /** L'argomento che accende il lanciatore. */
    public static final String ARG = "--mcp-stdio";

    private McpLauncher() {}

    /** Parte dal lanciatore dell'applicazione, prima di JavaFX. */
    public static int run() {
        PrintStream protocol = System.out;
        // I log e qualunque scritta della libreria vanno su stderr: stdout è del protocollo.
        System.setOut(System.err);
        AppDirectories dirs = DirectoryResolver.resolve();
        Optional<Integer> port = port(System.getenv("DEER_MCP_PORT"), dirs.config().resolve(
                McpService.ENDPOINT_FILE));
        if (port.isEmpty()) {
            System.err.println("Deer Client MCP: server spento. Accendilo in Preferenze › Server MCP, "
                    + "con Deer Client aperto.");
            return 2;
        }
        try (Secret token = token()) {
            if (token == null) {
                System.err.println("Deer Client MCP: token non trovato (DEER_MCP_TOKEN o archivio delle credenziali)");
                return 2;
            }
            new McpStdioBridge(null, URI.create("http://127.0.0.1:" + port.get() + "/mcp"), token)
                    .run(System.in, protocol, System.err);
            return 0;
        } catch (IOException | RuntimeException e) {
            System.err.println("Deer Client MCP: " + e.getMessage());
            return 1;
        }
    }

    static Optional<Integer> port(String env, Path endpointFile) {
        try {
            if (env != null && !env.isBlank()) {
                return Optional.of(Integer.parseInt(env.strip()));
            }
            if (Files.isRegularFile(endpointFile)) {
                int p = new ObjectMapper().readTree(endpointFile.toFile()).path("port").asInt(0);
                return p > 0 ? Optional.of(p) : Optional.empty();
            }
        } catch (IOException | NumberFormatException e) {
            System.err.println("Deer Client MCP: porta non leggibile (" + e.getClass().getSimpleName() + ")");
        }
        return Optional.empty();
    }

    private static Secret token() {
        String env = System.getenv("DEER_MCP_TOKEN");
        if (env != null && !env.isBlank()) {
            return Secret.of(env.strip());
        }
        try {
            return new CredentialService(PlatformServicesFactory.create().credentials()).secret(McpService.TOKEN_KEY)
                    .orElse(null);
        } catch (deer.client.platform.CredentialException | RuntimeException e) {
            System.err.println("Deer Client MCP: archivio delle credenziali non disponibile");
            return null;
        }
    }
}
