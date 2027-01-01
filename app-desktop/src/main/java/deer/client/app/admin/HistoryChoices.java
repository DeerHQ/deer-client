package deer.client.app.admin;

import deer.client.core.JsonFileStore;
import deer.client.db.history.PerformanceHistory.Source;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** La fonte scelta per ogni connessione, in {@code performance-history.json}. */
public final class HistoryChoices {

    public record Choices(Map<String, Source> sources) {
        public Choices {
            sources = sources == null ? Map.of() : Map.copyOf(sources);
        }
    }

    private final JsonFileStore<Choices> store;

    public HistoryChoices(Path folder) {
        store = new JsonFileStore<>(folder.resolve("performance-history.json"), Choices.class);
    }

    /** La scelta della connessione, o {@code null}: un file che non si legge vale come nessuna scelta. */
    public synchronized Source get(String connection) {
        try {
            return store.read().map(c -> c.sources().get(connection)).orElse(null);
        } catch (IOException e) {
            return null;
        }
    }

    /** Salva la scelta; {@code null} la revoca. */
    public synchronized void set(String connection, Source source) {
        try {
            Map<String, Source> all = new HashMap<>(store.read().map(Choices::sources).orElse(Map.of()));
            if (source == null) {
                all.remove(connection);
            } else {
                all.put(connection, source);
            }
            store.write(new Choices(all));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
