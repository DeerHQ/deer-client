package deer.client.connections;

import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** I gruppi di connessioni, nell'ordine scelto dall'utente, in un file della configurazione. */
public final class ConnectionGroups {
    /**
     * @param name il nome, unico
     * @param color il colore in esadecimale, come {@code #3b82f6}
     * @param members gli id delle connessioni, in ordine
     */
    public record Group(String name, String color, List<String> members) {
        public Group {
            name = name == null ? "" : name.strip();
            color = color == null || !color.matches("#[0-9a-fA-F]{6}") ? "#808080" : color;
            members = members == null ? List.of() : List.copyOf(members);
        }
    }

    /** Il contenuto del file. */
    public record Content(List<Group> groups) {
        public Content {
            groups = groups == null ? List.of() : List.copyOf(groups);
        }
    }

    private final JsonFileStore<Content> store;

    public ConnectionGroups(Path configDir) {
        this.store = new JsonFileStore<>(configDir.resolve("connection-groups.json"), Content.class);
    }

    public List<Group> all() throws IOException {
        return new ArrayList<>(store.read().map(Content::groups).orElse(List.of()));
    }

    public void save(List<Group> groups) throws IOException {
        store.write(new Content(groups));
    }
}
