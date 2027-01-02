package deer.client.analysis.send;

import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Le destinazioni di invio, in {@code send-destinations.json}. */
public final class SendStore {
    /** Il contenuto del file. */
    public record Content(List<SendDestination> destinations) {}

    private final JsonFileStore<Content> file;

    public SendStore(Path configDir) {
        this.file = new JsonFileStore<>(configDir.resolve("send-destinations.json"), Content.class);
    }

    public List<SendDestination> all() throws IOException {
        return file.read().map(Content::destinations).orElse(List.of());
    }

    public Optional<SendDestination> byName(String name) throws IOException {
        return all().stream().filter(d -> d.name().equals(name)).findFirst();
    }

    public void save(SendDestination destination) throws IOException {
        List<SendDestination> next = new ArrayList<>(all());
        next.removeIf(d -> d.name().equals(destination.name()));
        next.add(destination);
        file.write(new Content(next));
    }

    public void delete(String name) throws IOException {
        List<SendDestination> next = new ArrayList<>(all());
        next.removeIf(d -> d.name().equals(name));
        file.write(new Content(next));
    }
}
