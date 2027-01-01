package deer.client.app.repo;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.engine.ObjectState;
import deer.client.core.ConnectionProfile;
import deer.client.core.JsonFileStore;
import deer.client.db.MetaNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Su questo computer: quale cartella è collegata a quale schema, e il testo di
 * ogni oggetto l'ultima volta in cui database e file coincidevano. Le
 * chiamate leggono e scrivono file: non sul thread JavaFX.
 */
public final class RepoLinks {
    private static final ObjectMapper JSON = JsonFileStore.newMapper();

    private final Path data;

    /** @param data la cartella dei dati dell'applicazione */
    public RepoLinks(Path data) {
        this.data = data;
    }

    private static String key(ConnectionProfile profile, String catalog, String schema) {
        return profile.id() + "|" + (catalog == null ? "" : catalog) + "|" + (schema == null ? "" : schema);
    }

    private Path file() {
        return data.resolve("repo-links.json");
    }

    private ObjectNode load() throws IOException {
        return Files.isRegularFile(file()) && JSON.readTree(file().toFile()) instanceof ObjectNode o
                ? o : JSON.createObjectNode();
    }

    /** La cartella collegata allo schema. */
    public Optional<Path> folder(ConnectionProfile profile, String catalog, String schema) throws IOException {
        String s = load().path(key(profile, catalog, schema)).asText("");
        return s.isBlank() ? Optional.empty() : Optional.of(Path.of(s));
    }

    /** La cartella collegata allo schema di un oggetto. */
    public Optional<Path> folder(ConnectionProfile profile, MetaNode node) throws IOException {
        Optional<Path> exact = folder(profile, node.catalog(), node.schema());
        // Nei motori con gli schemi il collegamento può essere stato fatto senza catalogo.
        return exact.isPresent() || node.schema() == null ? exact : folder(profile, null, node.schema());
    }

    public synchronized void link(ConnectionProfile profile, String catalog, String schema, Path folder)
            throws IOException {
        ObjectNode all = load();
        all.put(key(profile, catalog, schema), folder.toAbsolutePath().toString());
        Files.createDirectories(data);
        JSON.writeValue(file().toFile(), all);
    }

    private Path basePath(ConnectionProfile profile, Path objectFile, String side) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(
                    (profile.id() + "|" + objectFile.toAbsolutePath().normalize()).getBytes(StandardCharsets.UTF_8));
            return data.resolve("repo-base").resolve(HexFormat.of().formatHex(h) + side);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Il testo di partenza nel database, o {@code null}. */
    public String baseDatabase(ConnectionProfile profile, Path objectFile) throws IOException {
        return ObjectFiles.read(basePath(profile, objectFile, ".db"));
    }

    /** Il testo di partenza del file, o {@code null}. */
    public String baseFile(ConnectionProfile profile, Path objectFile) throws IOException {
        return ObjectFiles.read(basePath(profile, objectFile, ".file"));
    }

    /** Da ora database e file partono da questi testi. */
    public void setBase(ConnectionProfile profile, Path objectFile, String database, String file) throws IOException {
        ObjectFiles.write(basePath(profile, objectFile, ".db"), ObjectState.normalize(database));
        ObjectFiles.write(basePath(profile, objectFile, ".file"), ObjectState.normalize(file));
    }
}
