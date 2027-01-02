package deer.client.app.debug;

import deer.client.app.save.WriteBehind;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Le espressioni osservate, per connessione e oggetto. */
public record DebugWatches(Map<String, List<String>> objects) {
    /** Ciò che è cambiato da quando l'app è aperta: vale più del file, che si scrive in ritardo. */
    private static final Map<String, List<String>> CHANGED = new ConcurrentHashMap<>();

    public DebugWatches {
        objects = objects == null ? Map.of() : objects;
    }

    private static JsonFileStore<DebugWatches> store(Path configDir) {
        return new JsonFileStore<>(configDir.resolve("debug-watches.json"), DebugWatches.class);
    }

    private static Map<String, List<String>> all(Path configDir) {
        Map<String, List<String>> out = new HashMap<>();
        try {
            store(configDir).read().ifPresent(w -> out.putAll(w.objects()));
        } catch (IOException | RuntimeException e) {
            // Un file illeggibile non ferma il debug: si riparte senza espressioni.
        }
        out.putAll(CHANGED);
        return out;
    }

    /** Legge dal disco: non va chiamato sul thread dell'interfaccia. */
    static List<String> read(Path configDir, String object) {
        return all(configDir).getOrDefault(object, List.of());
    }

    static void save(WriteBehind writes, Path configDir, String object, List<String> expressions) {
        CHANGED.put(object, List.copyOf(expressions));
        var store = store(configDir);
        writes.save(store.file(), object, value -> {
            store.write(new DebugWatches(all(configDir)));
            return true;
        });
    }
}
