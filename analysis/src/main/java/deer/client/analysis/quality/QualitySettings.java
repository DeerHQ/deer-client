package deer.client.analysis.quality;

import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Dove stanno le regole: di norma nella cartella {@code quality} della
 * configurazione; se l'utente sceglie una cartella (per esempio quella di un
 * progetto in Git), il percorso sta in {@code quality.json}. Lo leggono allo
 * stesso modo l'applicazione e la riga di comando.
 */
public final class QualitySettings {
    /** Il contenuto del file. */
    public record Document(int format, String folder) {}

    private final Path configDir;
    private final JsonFileStore<Document> file;

    public QualitySettings(Path configDir) {
        this.configDir = configDir;
        this.file = new JsonFileStore<>(configDir.resolve("quality.json"), Document.class);
    }

    /** La cartella predefinita. */
    public Path defaultFolder() {
        return configDir.resolve("quality");
    }

    /** La cartella delle regole in uso. */
    public synchronized Path folder() throws IOException {
        Optional<Document> doc = file.read();
        String chosen = doc.map(Document::folder).orElse("");
        return chosen == null || chosen.isBlank() ? defaultFolder() : Path.of(chosen);
    }

    /** Sceglie la cartella; {@code null} torna a quella predefinita. */
    public synchronized void setFolder(Path folder) throws IOException {
        file.write(new Document(1, folder == null ? "" : folder.toAbsolutePath().normalize().toString()));
    }

    /** Gli insiemi della cartella in uso. */
    public QualityStore store() throws IOException {
        return new QualityStore(folder());
    }
}
