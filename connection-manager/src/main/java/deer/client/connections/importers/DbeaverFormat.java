package deer.client.connections.importers;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.core.ClearSecrets;
import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.core.FileProblem;
import deer.client.core.SshSettings;
import deer.client.db.ConnectionFileFormat;
import deer.client.db.ImportedConnection;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Il file delle connessioni di DBeaver, {@code data-sources.json}. Si leggono
 * nome, driver, server, porta, database, utente, URL, proprietà del driver,
 * cartella e tunnel SSH. Le password no: DBeaver le tiene cifrate in un altro
 * file ({@code credentials-config.json}), che non si apre mai; ogni
 * connessione lo dice nelle note.
 *
 * <p>Il formato cambia da una versione all'altra: un campo mancante o di un
 * tipo inatteso vale vuoto, una voce che non è un oggetto si salta.
 */
public final class DbeaverFormat implements ConnectionFileFormat {
    /** Identificatore del formato. */
    public static final String ID = "dbeaver";

    /** La nota che accompagna ogni connessione importata. */
    public static final Explanation PASSWORD_NOTE = Explanation.of(ImportProblem.DBEAVER_PASSWORD);

    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "DBeaver (data-sources.json)";
    }

    @Override
    public List<String> filePatterns() {
        return List.of("data-sources*.json", "*.json");
    }

    @Override
    public Optional<Path> defaultLocation(Path home) {
        Path rel = Path.of("DBeaverData", "workspace6", "General", ".dbeaver", "data-sources.json");
        List<Path> places = List.of(home.resolve("Library").resolve(rel),
                home.resolve(".local").resolve("share").resolve(rel),
                home.resolve("AppData").resolve("Roaming").resolve(rel));
        for (Path p : places) {
            if (Files.isRegularFile(p)) {
                return Optional.of(p);
            }
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        return Optional.of(os.contains("mac") ? places.get(0) : os.contains("win") ? places.get(2) : places.get(1));
    }

    @Override
    public List<ImportedConnection> parse(String content) throws IOException {
        if (content == null || content.isBlank()) {
            throw new ExplainedIOException(Explanation.of(FileProblem.EMPTY));
        }
        JsonNode root;
        try {
            root = JSON.readTree(content);
        } catch (JacksonException e) {
            throw new ExplainedIOException(Explanation.of(ImportProblem.DBEAVER_NOT_JSON), e);
        }
        if (root == null || !root.isObject() || !root.path("connections").isObject()) {
            throw new ExplainedIOException(Explanation.of(ImportProblem.DBEAVER_NO_CONNECTIONS));
        }
        List<ImportedConnection> out = new ArrayList<>();
        for (Map.Entry<String, JsonNode> e : root.path("connections").properties()) {
            if (e.getValue().isObject()) {
                out.add(connection(e.getKey(), e.getValue()));
            }
        }
        return out;
    }

    private static ImportedConnection connection(String key, JsonNode c) {
        JsonNode cfg = c.path("configuration");
        List<Explanation> notes = new ArrayList<>();
        notes.add(PASSWORD_NOTE);
        String provider = text(c, "provider");
        String driver = text(c, "driver");
        String hint = provider.isEmpty() || "generic".equalsIgnoreCase(provider) || "jdbc".equalsIgnoreCase(provider)
                ? (driver.isEmpty() ? provider : driver)
                : provider;
        String name = text(c, "name");
        if (name.isEmpty()) {
            name = key;
        }
        String host = text(cfg, "host");
        String url = text(cfg, "url");
        boolean urlMode = "url".equalsIgnoreCase(text(cfg, "configurationType")) || host.isEmpty();
        String keptUrl = urlMode ? url : "";
        Map<String, String> props = new LinkedHashMap<>();
        JsonNode p = cfg.path("properties");
        if (p.isObject()) {
            p.properties().forEach(f -> {
                if (f.getValue().isValueNode()) {
                    props.put(f.getKey(), f.getValue().asText());
                }
            });
        }
        if (!ClearSecrets.secretProperties(props).isEmpty()) {
            notes.add(Explanation.of(ImportProblem.SECRET_PROPERTIES,
                    String.join(", ", ClearSecrets.secretProperties(props))));
        }
        Map<String, String> safeProps = ClearSecrets.withoutSecretProperties(props);
        String user = text(cfg, "user");
        SshSettings ssh = ssh(c, cfg, notes);
        return new ImportedConnection(name, "", hint, host, port(cfg.get("port")), text(cfg, "database"), user,
                keptUrl, safeProps, text(c, "folder"), ssh, notes, null);
    }

    /** Il tunnel SSH, cercato dove le varie versioni lo scrivono; gli altri gestori finiscono nelle note. */
    private static SshSettings ssh(JsonNode c, JsonNode cfg, List<Explanation> notes) {
        SshSettings found = SshSettings.NONE;
        for (JsonNode handlers : List.of(cfg.path("handlers"), c.path("handlers"), cfg.path("network-handlers"),
                c.path("network-handlers"))) {
            List<Map.Entry<String, JsonNode>> list = new ArrayList<>();
            if (handlers.isObject()) {
                list.addAll(handlers.properties());
            } else if (handlers.isArray()) {
                for (JsonNode h : handlers) {
                    list.add(Map.entry(text(h, "id"), h));
                }
            }
            for (Map.Entry<String, JsonNode> e : list) {
                JsonNode h = e.getValue();
                if (!h.isObject() || !bool(h.get("enabled"))) {
                    continue;
                }
                String id = (e.getKey() + " " + text(h, "id")).toLowerCase(Locale.ROOT);
                if (!id.contains("ssh") || found.enabled()) {
                    notes.add(Explanation.of(ImportProblem.DBEAVER_HANDLER, e.getKey()));
                    continue;
                }
                JsonNode props = h.path("properties");
                String user = text(h, "user");
                if (user.isEmpty()) {
                    user = text(props, "user");
                }
                String auth = (text(props, "authType") + text(props, "sshAuthType")).toUpperCase(Locale.ROOT);
                SshSettings.SshAuth a = auth.contains("KEY") ? SshSettings.SshAuth.KEY
                        : auth.contains("AGENT") ? SshSettings.SshAuth.AGENT : SshSettings.SshAuth.PASSWORD;
                notes.add(Explanation.of(ImportProblem.SSH_SECRET));
                found = new SshSettings(true, text(props, "host"), port(props.get("port")), user, a,
                        text(props, "keyPath"), false);
            }
        }
        return found;
    }

    private static String text(JsonNode n, String field) {
        if (n == null) {
            return "";
        }
        JsonNode v = n.get(field);
        return v != null && v.isValueNode() && !v.isNull() ? v.asText().strip() : "";
    }

    private static boolean bool(JsonNode n) {
        return n != null && (n.isBoolean() ? n.asBoolean() : "true".equalsIgnoreCase(n.asText()));
    }

    private static int port(JsonNode n) {
        if (n == null || !n.isValueNode()) {
            return 0;
        }
        try {
            int p = n.isNumber() ? n.asInt() : Integer.parseInt(n.asText().strip());
            return p > 0 && p <= 65_535 ? p : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
