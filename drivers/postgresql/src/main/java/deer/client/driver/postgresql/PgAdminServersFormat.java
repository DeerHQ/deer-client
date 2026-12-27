package deer.client.driver.postgresql;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.core.ExplainedArgumentException;
import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.core.SshSettings;
import deer.client.db.ConnectionFileFormat;
import deer.client.db.ImportedConnection;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Il file che pgAdmin 4 esporta da «Tools → Import/Export Servers» o con
 * {@code setup.py dump-servers}:
 * {@code {"Servers": {"1": {"Name", "Group", "Host", "Port", "MaintenanceDB",
 * "Username", ...}}}}. Le opzioni di connessione stanno nei campi in cima
 * (pgAdmin 6 e precedenti: {@code SSLMode}, {@code SSLRootCert}...) o in
 * {@code ConnectionParameters} (pgAdmin 7 e successivi). pgAdmin non esporta
 * mai le password: ogni voce lo dice nelle note.
 */
final class PgAdminServersFormat implements ConnectionFileFormat {
    /** Oltre questa dimensione il file non è un'esportazione di pgAdmin. */
    static final int MAX_CONTENT = 16 * 1024 * 1024;
    static final Explanation NO_PASSWORD = Explanation.of(PgImportProblem.PGADMIN_NO_PASSWORD);

    /** I parametri di libpq che hanno lo stesso nome tra le proprietà di PgJDBC. */
    private static final Set<String> SAME_NAME = Set.of("sslmode", "sslrootcert", "sslcert", "sslkey", "sslcrl");
    /** I parametri che non servono a PgJDBC o che Deer Client gestisce altrove. */
    private static final Set<String> IGNORED = Set.of("passfile", "password", "host", "hostaddr", "port", "dbname",
            "user", "service", "sslcompression", "sslpassword", "gssencmode");

    private static final ObjectMapper JSON = new ObjectMapper();

    private final String pluginId;

    PgAdminServersFormat(String pluginId) {
        this.pluginId = pluginId;
    }

    @Override
    public String id() {
        return "pgadmin";
    }

    @Override
    public String displayName() {
        return "pgAdmin 4 (servers.json)";
    }

    @Override
    public List<String> filePatterns() {
        return List.of("servers.json", "*.json");
    }

    @Override
    public List<ImportedConnection> parse(String content) throws IOException {
        if (content == null || content.isBlank()) {
            throw new ExplainedIOException(Explanation.of(PgImportProblem.PGADMIN_EMPTY));
        }
        if (content.length() > MAX_CONTENT) {
            throw new ExplainedIOException(Explanation.of(PgImportProblem.PGADMIN_TOO_LARGE));
        }
        JsonNode root;
        try {
            root = JSON.readTree(content);
        } catch (JacksonException e) {
            throw new ExplainedIOException(Explanation.of(PgImportProblem.PGADMIN_NOT_JSON), e);
        }
        JsonNode servers = root == null ? null : root.get("Servers");
        if (servers == null || !servers.isObject()) {
            throw new ExplainedIOException(Explanation.of(PgImportProblem.PGADMIN_NO_SERVERS));
        }
        List<ImportedConnection> out = new ArrayList<>();
        List<Explanation> skipped = new ArrayList<>();
        for (Map.Entry<String, JsonNode> entry : servers.properties()) {
            String key = PgPassFormat.shorten(entry.getKey());
            JsonNode server = entry.getValue();
            if (!server.isObject()) {
                skipped.add(Explanation.of(PgImportProblem.SERVER_NOT_AN_OBJECT, key));
                continue;
            }
            try {
                out.add(server(key, server));
            } catch (IllegalArgumentException e) {
                skipped.add(Explanation.of(PgImportProblem.SERVER_SKIPPED, key, Explanation.detail(e)));
            }
        }
        if (out.isEmpty() && !skipped.isEmpty()) {
            throw new ExplainedIOException(Explanation.of(PgImportProblem.PGADMIN_NO_VALID_SERVER, skipped.getFirst()));
        }
        return PgPassFormat.withNotes(out, skipped);
    }

    private ImportedConnection server(String key, JsonNode s) {
        List<Explanation> notes = new ArrayList<>();
        notes.add(NO_PASSWORD);
        String name = text(s, "Name");
        if (name.isEmpty()) {
            name = "pgAdmin " + key;
        }
        String host = text(s, "Host");
        if (host.isEmpty()) {
            host = text(s, "HostAddr");
        }
        JsonNode params = s.get("ConnectionParameters");
        if (host.isEmpty() && params != null && params.isObject()) {
            host = text(params, "hostaddr");
        }
        String service = text(s, "Service");
        if (host.isEmpty() && service.isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(PgImportProblem.NO_HOST));
        }
        if (host.isEmpty()) {
            notes.add(Explanation.of(PgImportProblem.SERVICE, service));
        }
        int port = port(s.get("Port"), PgImportProblem.PORT_NOT_A_NUMBER, PgImportProblem.PORT_OUT_OF_RANGE);
        Map<String, String> properties = new LinkedHashMap<>();
        // pgAdmin 6 e precedenti: le opzioni in cima.
        putIfSet(properties, "sslmode", text(s, "SSLMode"));
        putIfSet(properties, "sslrootcert", text(s, "SSLRootCert"));
        putIfSet(properties, "sslcert", text(s, "SSLCert"));
        putIfSet(properties, "sslkey", text(s, "SSLKey"));
        putIfSet(properties, "sslcrl", text(s, "SSLCrl"));
        if (s.has("Timeout") && s.get("Timeout").canConvertToInt() && s.get("Timeout").asInt() > 0) {
            properties.put("connectTimeout", String.valueOf(s.get("Timeout").asInt()));
        }
        String passFile = text(s, "PassFile");
        // pgAdmin 7 e successivi: ConnectionParameters.
        if (params != null && params.isObject()) {
            for (Map.Entry<String, JsonNode> p : params.properties()) {
                String param = p.getKey().toLowerCase(Locale.ROOT);
                String value = p.getValue().isValueNode() ? p.getValue().asText("").strip() : "";
                if (param.equals("passfile")) {
                    passFile = value;
                } else if (SAME_NAME.contains(param)) {
                    putIfSet(properties, param, value);
                } else if (param.equals("connect_timeout")) {
                    putIfSet(properties, "connectTimeout", value);
                } else if (param.equals("application_name")) {
                    putIfSet(properties, "ApplicationName", value);
                } else if (param.equals("options")) {
                    putIfSet(properties, "options", value);
                } else if (!IGNORED.contains(param)) {
                    notes.add(Explanation.of(PgImportProblem.PARAMETER_IGNORED, PgPassFormat.shorten(p.getKey())));
                }
            }
        }
        if (!passFile.isEmpty()) {
            notes.add(Explanation.of(PgImportProblem.PASSFILE, PgPassFormat.shorten(passFile)));
        }
        SshSettings ssh = SshSettings.NONE;
        if (flag(s.get("UseSSHTunnel"))) {
            String tunnelHost = text(s, "TunnelHost");
            if (tunnelHost.isEmpty()) {
                notes.add(Explanation.of(PgImportProblem.TUNNEL_NO_HOST));
            } else {
                boolean usesKey = flag(s.get("TunnelAuthentication"));
                String identity = text(s, "TunnelIdentityFile");
                ssh = new SshSettings(true, tunnelHost, port(s.get("TunnelPort"), PgImportProblem.TUNNEL_PORT_NOT_A_NUMBER,
                        PgImportProblem.TUNNEL_PORT_OUT_OF_RANGE),
                        text(s, "TunnelUsername"),
                        usesKey ? SshSettings.SshAuth.KEY : SshSettings.SshAuth.PASSWORD, usesKey ? identity : "", false);
                notes.add(Explanation.of(PgImportProblem.TUNNEL_SECRET));
            }
        }
        String folder = text(s, "Group");
        String database = text(s, "MaintenanceDB");
        return new ImportedConnection(name, pluginId, "postgresql", host, port, database, text(s, "Username"), "",
                properties, folder, ssh, notes, null);
    }

    private static void putIfSet(Map<String, String> map, String key, String value) {
        if (!value.isEmpty()) {
            map.put(key, value);
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || !v.isValueNode() || v.isNull() ? "" : v.asText("").strip();
    }

    /** Vero per {@code 1}, {@code true} o {@code "1"}: pgAdmin scrive i flag come numeri. */
    private static boolean flag(JsonNode node) {
        if (node == null || node.isNull()) {
            return false;
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isNumber()) {
            return node.asInt() != 0;
        }
        String t = node.asText("").strip().toLowerCase(Locale.ROOT);
        return t.equals("1") || t.equals("true");
    }

    /** Una porta scritta come numero o come testo; 0 se manca. */
    private static int port(JsonNode node, PgImportProblem notANumber, PgImportProblem outOfRange) {
        if (node == null || node.isNull() || node.asText("").isBlank()) {
            return 0;
        }
        String text = node.asText("").strip();
        int port;
        try {
            port = Integer.parseInt(text);
        } catch (NumberFormatException e) {
            throw new ExplainedArgumentException(Explanation.of(notANumber, PgPassFormat.shorten(text)));
        }
        if (port < 1 || port > 65_535) {
            throw new ExplainedArgumentException(Explanation.of(outOfRange, port));
        }
        return port;
    }
}
