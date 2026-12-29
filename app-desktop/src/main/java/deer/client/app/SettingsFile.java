package deer.client.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.app.save.JsonFileUpdates;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@code settings.json}. Scrivendo cambia nel file solo ciò che è cambiato
 * qui dall'ultima volta: i campi che questa versione non conosce, scritti da
 * una più recente, restano dove sono.
 */
final class SettingsFile {
    private static final Logger LOG = LoggerFactory.getLogger(SettingsFile.class);
    private static final ObjectMapper MAPPER = JsonFileStore.newMapper();
    private static final JsonFileUpdates UPDATES = new JsonFileUpdates();

    record Loaded(Settings value, Path backup, boolean writable, boolean backupPending) {}

    private final JsonFileStore<JsonNode> tree;
    /** Ultimo stato locale, senza le modifiche delle altre istanze. */
    private JsonNode known;
    private Path recovery;
    private boolean writable = true;

    SettingsFile(Path file) {
        this.tree = new JsonFileStore<>(file, JsonNode.class);
    }

    Path file() {
        return tree.file();
    }

    /** Le preferenze del file; quelle predefinite se non c'è. */
    synchronized Settings read() throws IOException {
        Settings read = Settings.read(file()).orElse(Settings.defaults()).normalized();
        known = MAPPER.valueToTree(read);
        return read;
    }

    /** All'avvio un documento nullo resta al suo posto fino alla prima scrittura. */
    synchronized Loaded load() {
        try {
            return new Loaded(read(), null, true, false);
        } catch (IOException e) {
            LOG.warn("settings.json illeggibile, uso le impostazioni predefinite");
            try {
                if (isNullDocument()) {
                    return new Loaded(Settings.defaults(), null, true, true);
                }
                recovery = backup("settings-", ".recovery.json");
                return new Loaded(Settings.defaults(), recovery, true, false);
            } catch (IOException backupFailure) {
                LOG.warn("Salvataggio delle preferenze sospeso: impossibile conservare il file originale",
                        backupFailure);
                writable = false;
                return new Loaded(Settings.defaults(), null, false, false);
            }
        }
    }

    private boolean isNullDocument() {
        try {
            return tree.readDocument().filter(JsonNode::isNull).isPresent();
        } catch (IOException e) {
            return false;
        }
    }

    /** Rilegge e scrive sotto lo stesso lock, anche fra processi diversi. */
    synchronized boolean write(Settings settings) throws IOException {
        JsonNode next = MAPPER.valueToTree(settings);
        if (!writable || next.equals(known)) {
            return false;
        }
        JsonNode before = known == null ? MAPPER.valueToTree(Settings.defaults()) : known;
        boolean changed = UPDATES.write(tree, before, next, this::current);
        known = next;
        return changed;
    }

    /** Conserva anche un file che si è danneggiato dopo l'avvio. */
    private JsonNode current() throws IOException {
        JsonNode disk;
        try {
            disk = tree.readDocument().orElse(null);
            if (disk == null) {
                return null;
            }
            if (!disk.isNull()) {
                MAPPER.treeToValue(disk, Settings.class);
                return disk;
            }
        } catch (IOException e) {
            // Si può riscrivere il file solo se la copia corrisponde ancora all'originale.
            if (recovery == null || Files.mismatch(file(), recovery) != -1) {
                recovery = backup("settings-", ".recovery.json");
            }
            return null;
        }
        backup("settings.json.", ".bak");
        return null;
    }

    private Path backup(String prefix, String suffix) throws IOException {
        Path copy = Files.createTempFile(file().getParent(), prefix, suffix);
        try (var output = Files.newOutputStream(copy)) {
            Files.copy(file(), output);
        } catch (IOException e) {
            try {
                Files.deleteIfExists(copy);
            } catch (IOException cleanupFailure) {
                e.addSuppressed(cleanupFailure);
            }
            throw e;
        }
        LOG.info("Copia delle preferenze illeggibili in {}", copy.getFileName());
        return copy;
    }
}
