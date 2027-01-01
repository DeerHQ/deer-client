package deer.client.app.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.app.I18n;
import deer.client.app.objects.ConnectionFilter;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Il file di progetto condiviso, {@code deer-client.project.json}, in una
 * cartella (per esempio un repository Git): connessioni senza password,
 * filtri del navigator per connessione, la cartella degli script e quella
 * delle regole di qualità dei dati. Il client
 * lo legge e basta: non lo scrive mai. Le password restano nell'archivio
 * delle credenziali di ciascuno.
 *
 * <pre>{@code
 * {
 *   "format": 1,
 *   "name": "Negozio",
 *   "connections": [ { "id": "negozio-dev", "name": "Negozio", "driverId": "…", ... } ],
 *   "filters": { "negozio-dev": { "includeSchemas": "public" } },
 *   "scripts": "sql",
 *   "quality": "qualita",
 *   "disabledRules": [ "…" ],
 *   "format": { "indent": 2, "keywordCase": "upper", "leadingCommas": true },
 *   "snippets": [ { "name": "sel", "description": "", "text": "SELECT * FROM ${table};" } ]
 * }
 * }</pre>
 *
 * @param folder la cartella del progetto
 * @param name il nome del progetto, o il nome della cartella
 * @param connections le connessioni nella forma di un file esportato ({@code format}, {@code connections})
 * @param filters i filtri del navigator per id di connessione
 * @param scripts la cartella degli script condivisi, dentro la cartella del progetto; vuota se non c'è
 * @param quality la cartella delle regole di qualità dei dati, dentro la cartella del progetto; vuota se non c'è
 */
public record ProjectFile(Path folder, String name, JsonNode connections, Map<String, ConnectionFilter> filters,
        Optional<Path> scripts, Optional<Path> quality, ProjectStyle style) {

    /** Il nome del file nella cartella del progetto. */
    public static final String FILE = "deer-client.project.json";
    /** La versione del formato che questo client legge. */
    public static final int FORMAT = 1;

    private static final ObjectMapper JSON = JsonFileStore.newMapper();

    /** Legge il file di progetto di una cartella. */
    public static ProjectFile read(Path folder) throws IOException {
        Path file = folder.resolve(FILE);
        if (!Files.isRegularFile(file)) {
            throw new IOException(I18n.t("project.noFile", FILE));
        }
        JsonNode root = JSON.readTree(file.toFile());
        if (root == null || !root.isObject()) {
            throw new IOException(I18n.t("project.notObject", FILE));
        }
        if (root.path("format").asInt(FORMAT) > FORMAT) {
            throw new IOException(I18n.t("project.newer", FILE));
        }
        String name = root.path("name").asText("");
        if (name.isBlank()) {
            name = folder.getFileName() == null ? folder.toString() : folder.getFileName().toString();
        }
        ObjectNode doc = JSON.createObjectNode();
        doc.put("format", 1);
        doc.set("connections", root.path("connections").isArray() ? root.get("connections")
                : JSON.createArrayNode());
        Map<String, ConnectionFilter> filters = new LinkedHashMap<>();
        root.path("filters").properties().forEach(e -> filters.put(e.getKey(), new ConnectionFilter(
                e.getValue().path("includeSchemas").asText(""), e.getValue().path("excludeSchemas").asText(""),
                e.getValue().path("includeTables").asText(""), e.getValue().path("excludeTables").asText(""))));
        return new ProjectFile(folder, name, doc, filters, inside(folder, root.path("scripts").asText(""),
                "project.scriptsOutside"), inside(folder, root.path("quality").asText(""), "project.qualityOutside"),
                ProjectStyle.read(root));
    }

    /** Una cartella indicata dal file, solo se sta dentro il progetto: un file condiviso non indica percorsi altrove. */
    private static Optional<Path> inside(Path folder, String s, String outsideKey) throws IOException {
        if (s.isBlank()) {
            return Optional.empty();
        }
        Path base = folder.toAbsolutePath().normalize();
        Path dir = base.resolve(s).normalize();
        if (!dir.startsWith(base)) {
            throw new IOException(I18n.t(outsideKey, s));
        }
        return Optional.of(dir);
    }

    /** Scrive le connessioni in un file nella forma di un'esportazione, per l'importazione con revisione. */
    Path connectionsFile(Path dir) throws IOException {
        Path tmp = Files.createTempFile(dir, "progetto", ".json");
        JSON.writeValue(tmp.toFile(), connections);
        return tmp;
    }
}
