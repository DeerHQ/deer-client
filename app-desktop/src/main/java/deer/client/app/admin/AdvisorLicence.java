package deer.client.app.admin;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import deer.client.core.JsonFileStore;

/** Per quali connessioni l'utente ha dichiarato la licenza dei consulenti e dei profili. Si può revocare. */
final class AdvisorLicence {
    record Choices(Set<String> connections) {
        Choices {
            connections = connections == null ? Set.of() : Set.copyOf(connections);
        }
    }

    private final JsonFileStore<Choices> store;

    AdvisorLicence(Path data) {
        this.store = new JsonFileStore<>(data.resolve("advisor-licence.json"), Choices.class);
    }

    /** La policy vince sulla dichiarazione; un file che non si legge vale come nessuna scelta. */
    synchronized boolean allowed(String connection, boolean forbidden) {
        try {
            return !forbidden && store.read().map(c -> c.connections().contains(connection)).orElse(false);
        } catch (IOException e) {
            return false;
        }
    }

    synchronized void set(String connection, boolean declared) {
        try {
            Set<String> all = new HashSet<>(store.read().map(Choices::connections).orElse(Set.of()));
            if (declared) {
                all.add(connection);
            } else {
                all.remove(connection);
            }
            store.write(new Choices(all));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
