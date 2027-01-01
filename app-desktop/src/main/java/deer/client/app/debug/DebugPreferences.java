package deer.client.app.debug;

import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;

/** Dopo quanti secondi di sosta si avvisa che la routine ferma può bloccare altri utenti. */
public record DebugPreferences(int warnSeconds) {
    public static final DebugPreferences DEFAULTS = new DebugPreferences(60);

    public DebugPreferences {
        warnSeconds = Math.max(1, Math.min(warnSeconds, 86_400));
    }

    static JsonFileStore<DebugPreferences> store(Path configDir) {
        return new JsonFileStore<>(configDir.resolve("debug.json"), DebugPreferences.class);
    }

    static DebugPreferences read(Path configDir) {
        try {
            return store(configDir).read().orElse(DEFAULTS);
        } catch (IOException | RuntimeException e) {
            return DEFAULTS;
        }
    }
}
