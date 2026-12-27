package deer.client.app.ai;

import deer.client.ai.AiConfig;
import deer.client.app.ai.mcp.McpSettings;
import deer.client.app.save.KeptFile;
import deer.client.app.save.WriteBehind;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

/**
 * Ciò che le finestre dell'assistente chiedono di continuo, tenuto in memoria: configurazione, scelte del
 * pannello, prompt salvati, scelte del server MCP e quali chiavi ci sono. I file si leggono all'avvio, fuori dal
 * thread JavaFX. Le chiavi non stanno qui: solo se l'archivio le ha.
 */
public final class AiMemory {
    private final KeptFile<AiConfig> config;
    private final KeptFile<AiPrefs.Chat> chat;
    private final KeptFile<AiPrefs.Prompts> prompts;
    private final KeptFile<McpSettings> mcp;
    /** Se l'archivio ha la chiave, per le chiavi già cercate. */
    private final Map<String, Boolean> keys = new ConcurrentHashMap<>();

    /**
     * @param configDir la cartella della configurazione
     * @param writes la coda delle scritture dell'applicazione
     */
    public AiMemory(Path configDir, WriteBehind writes) {
        config = new KeptFile<>(writes, configDir.resolve("ai-assistant.json"), AiConfig.class);
        chat = new KeptFile<>(writes, configDir.resolve("ai-chat.json"), AiPrefs.Chat.class);
        prompts = new KeptFile<>(writes, configDir.resolve("ai-prompts.json"), AiPrefs.Prompts.class);
        mcp = new KeptFile<>(writes, configDir.resolve("ai-mcp.json"), McpSettings.class);
    }

    /** Legge i file, tutti insieme: dall'avvio, che sul disco lento ne aspetta così uno solo. */
    public CompletableFuture<Void> load(Executor background) {
        return CompletableFuture.allOf(Stream.of(config, chat, prompts, mcp)
                .map(file -> CompletableFuture.runAsync(file::load, background)).toArray(CompletableFuture[]::new));
    }

    KeptFile<AiConfig> config() {
        return config;
    }

    KeptFile<AiPrefs.Chat> chat() {
        return chat;
    }

    KeptFile<AiPrefs.Prompts> prompts() {
        return prompts;
    }

    /** Le scelte del server MCP. */
    public KeptFile<McpSettings> mcp() {
        return mcp;
    }

    /** Se l'archivio ha la chiave; vuoto se non si è ancora guardato. */
    Optional<Boolean> hasKey(String key) {
        return Optional.ofNullable(keys.get(key));
    }

    /** La chiave è stata salvata o cancellata adesso. */
    void keyChanged(String key, boolean present) {
        keys.put(key, present);
    }

    /** Guarda nell'archivio, che può essere lento; una chiave salvata o cancellata nel frattempo vince. */
    void lookFor(String key, BooleanSupplier stored) {
        Boolean before = keys.get(key);
        boolean found = stored.getAsBoolean();
        keys.compute(key, (k, now) -> Objects.equals(now, before) ? Boolean.valueOf(found) : now);
    }
}
