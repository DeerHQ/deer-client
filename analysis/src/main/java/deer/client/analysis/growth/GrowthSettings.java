package deer.client.analysis.growth;

import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Per quali connessioni si registra la crescita: nessuna finché l'utente
 * non la accende, una per una. Sta in {@code growth.json} nella cartella di
 * configurazione.
 */
public final class GrowthSettings {
    /** Il contenuto del file. */
    public record Document(int format, List<String> enabled) {}

    private final JsonFileStore<Document> file;

    public GrowthSettings(Path configDir) {
        this.file = new JsonFileStore<>(configDir.resolve("growth.json"), Document.class);
    }

    /** Le connessioni per cui la crescita è accesa. */
    public synchronized Set<String> enabled() throws IOException {
        Optional<Document> doc = file.read();
        return doc.isEmpty() || doc.get().enabled() == null ? Set.of() : Set.copyOf(doc.get().enabled());
    }

    /** Vero se per la connessione è accesa. */
    public boolean isEnabled(String profileId) throws IOException {
        return enabled().contains(profileId);
    }

    /** Accende o spegne la registrazione per una connessione. */
    public synchronized void setEnabled(String profileId, boolean on) throws IOException {
        Set<String> next = new TreeSet<>(enabled());
        if (on) {
            next.add(profileId);
        } else {
            next.remove(profileId);
        }
        file.write(new Document(1, List.copyOf(next)));
    }
}
