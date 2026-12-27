package deer.client.app.ai.mcp;

import deer.client.app.AppContext;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Le scelte del server MCP, in {@code ai-mcp.json}: spento all'inizio. Il
 * token non sta qui: sta nell'archivio delle credenziali.
 *
 * @param enabled vero per accendere l'endpoint HTTP su 127.0.0.1
 * @param port la porta; 0 per sceglierne una libera a ogni avvio
 * @param alwaysAllow le connessioni (per identificatore) con «consenti sempre»; negli ambienti protetti non vale
 */
public record McpSettings(boolean enabled, int port, List<String> alwaysAllow) {
    /** La porta proposta. */
    public static final int DEFAULT_PORT = 7471;

    /** Copia la lista. */
    public McpSettings {
        alwaysAllow = alwaysAllow == null ? List.of() : List.copyOf(alwaysAllow);
        port = port < 0 || port > 65535 ? DEFAULT_PORT : port;
    }

    /** Spento. */
    public static McpSettings defaults() {
        return new McpSettings(false, DEFAULT_PORT, List.of());
    }

    /** Lo stesso con «consenti sempre» acceso o spento per una connessione. */
    public McpSettings withAlwaysAllow(String profileId, boolean allow) {
        List<String> next = new ArrayList<>(alwaysAllow);
        next.remove(profileId);
        if (allow) {
            next.add(profileId);
        }
        return new McpSettings(enabled, port, next);
    }

    /** Le scelte salvate, dalla memoria ({@link deer.client.app.ai.AiMemory}). */
    public static McpSettings load(AppContext app) {
        return app.ai().mcp().get().orElse(defaults());
    }

    /** Rende queste le scelte in uso, subito, e le scrive in sottofondo; l'errore arriva nel future. */
    public static CompletableFuture<?> save(AppContext app, McpSettings settings) {
        return app.ai().mcp().set(settings);
    }
}
