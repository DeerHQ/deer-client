package deer.client.driver.oracle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.db.ConnectionFileFormat;
import deer.client.db.ImportedConnection;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Il file {@code connections.json} dei client Oracle. La password non si legge mai. */
final class OracleConnectionsJsonFormat implements ConnectionFileFormat {
    @Override
    public String id() {
        return "oracle-connections-json";
    }

    @Override
    public String displayName() {
        return "Oracle (connections.json)";
    }

    @Override
    public List<String> filePatterns() {
        return List.of("connections.json", "*.json");
    }

    @Override
    public List<String> unrecognized(String content) {
        List<String> out = new ArrayList<>();
        try {
            for (JsonNode c : new ObjectMapper().readTree(content).path("connections")) {
                if (c.path("info").path("hostname").asText("").isEmpty()
                        && c.path("info").path("customUrl").asText("").isEmpty()) {
                    out.add(c.path("name").asText("?"));
                }
            }
        } catch (IOException e) {
            return List.of();
        }
        return out;
    }

    @Override
    public List<ImportedConnection> parse(String content) throws IOException {
        JsonNode list;
        try {
            list = new ObjectMapper().readTree(content).path("connections");
        } catch (IOException e) {
            throw new ExplainedIOException(Explanation.of(TnsProblem.NOT_CONNECTIONS_FILE));
        }
        List<ImportedConnection> out = new ArrayList<>();
        for (JsonNode c : list) {
            JsonNode info = c.path("info");
            String host = info.path("hostname").asText("");
            String service = info.path("serviceName").asText("");
            String database = service.isEmpty() ? info.path("sid").asText("") : service;
            String url = info.path("customUrl").asText("");
            if (host.isEmpty() && url.isEmpty()) {
                continue;
            }
            // Un URL con utente e password dentro non si porta.
            if (url.matches("(?i)jdbc:oracle:[a-z]+:[^@]+/.*@.*")) {
                url = "";
            }
            out.add(new ImportedConnection(c.path("name").asText(host), "oracle", "oracle", host,
                    info.path("port").asInt(1521), database, info.path("user").asText(""), url,
                    service.isEmpty() && !database.isEmpty() ? Map.of("deer.oracle.sid", "true") : Map.of(), "",
                    null, List.of(), null));
        }
        if (out.isEmpty()) {
            throw new ExplainedIOException(Explanation.of(TnsProblem.NOT_CONNECTIONS_FILE));
        }
        return out;
    }
}
