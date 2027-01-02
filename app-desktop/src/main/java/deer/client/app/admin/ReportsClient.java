package deer.client.app.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * L'interfaccia REST di un server dei rapporti (v2.0), su HTTPS con
 * autenticazione di base; il certificato lo verifica il JDK. Le chiamate
 * bloccano.
 */
final class ReportsClient implements AutoCloseable {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    private final String base;
    private final String authorization;

    ReportsClient(String url, String user, char[] password) {
        if (!url.toLowerCase(Locale.ROOT).startsWith("https://")) {
            throw new IllegalArgumentException("HTTPS");
        }
        base = url.replaceAll("/+$", "");
        authorization = "Basic " + Base64.getEncoder()
                .encodeToString((user + ":" + new String(password)).getBytes(StandardCharsets.UTF_8));
    }

    /** L'esito HTTP diverso da 2xx: il 404 dice che la versione non offre l'operazione. */
    static final class Refused extends IOException {
        private static final long serialVersionUID = 1L;
        final int status;

        Refused(int status, String body) {
            super("HTTP " + status + (body.isBlank() ? "" : ": " + body));
            this.status = status;
        }
    }

    private HttpRequest.Builder request(URI uri) {
        return HttpRequest.newBuilder(uri).header("Authorization", authorization);
    }

    JsonNode send(String method, String path, String body) throws IOException, InterruptedException {
        HttpRequest.BodyPublisher content = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8);
        HttpResponse<String> response = client.send(request(URI.create(base + "/api/v2.0/" + path))
                .header("Content-Type", "application/json").header("Accept", "application/json")
                .method(method, content).build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() / 100 != 2) {
            throw new Refused(response.statusCode(), response.body());
        }
        return response.body().isBlank() ? JSON.createObjectNode() : JSON.readTree(response.body());
    }

    /** Scarica un rapporto con l'accesso per indirizzo, accanto al portale. */
    void download(String reportPath, String format, String parameters, Path target)
            throws IOException, InterruptedException {
        URI uri = URI.create(renderUrl(base, reportPath, format, parameters));
        HttpResponse<Path> response = client.send(request(uri).GET().build(),
                HttpResponse.BodyHandlers.ofFile(target));
        if (response.statusCode() != 200) {
            java.nio.file.Files.deleteIfExists(target);
            throw new Refused(response.statusCode(), "");
        }
    }

    static String renderUrl(String base, String reportPath, String format, String parameters) {
        String server = base.replaceAll("(?i)/reports$", "/reportserver");
        StringBuilder out = new StringBuilder(server).append('?').append(encode(reportPath))
                .append("&rs:Command=Render&rs:Format=").append(encode(format));
        for (String line : parameters.split("\\R")) {
            int eq = line.indexOf('=');
            if (eq > 0) {
                out.append('&').append(encode(line.substring(0, eq).strip())).append('=')
                        .append(encode(line.substring(eq + 1)));
            }
        }
        return out.toString();
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** Le password non si mostrano, nemmeno se il server le rimandasse. */
    static JsonNode masked(JsonNode node) {
        JsonNode copy = node.deepCopy();
        mask(copy);
        return copy;
    }

    private static void mask(JsonNode node) {
        if (node instanceof ObjectNode object) {
            List<String> names = new ArrayList<>();
            object.fieldNames().forEachRemaining(names::add);
            for (String name : names) {
                String low = name.toLowerCase(Locale.ROOT);
                if ((low.contains("password") || low.contains("secret")) && object.get(name).isTextual()) {
                    object.put(name, "********");
                } else {
                    mask(object.get(name));
                }
            }
        } else if (node instanceof ArrayNode array) {
            array.forEach(ReportsClient::mask);
        }
    }

    static String pretty(JsonNode node) {
        return masked(node).toPrettyString();
    }

    /** Le colonne e le righe di un elenco OData. */
    static List<List<String>> rows(JsonNode list, List<String> columns) {
        Set<String> names = new LinkedHashSet<>();
        JsonNode values = masked(list.path("value"));
        values.forEach(v -> v.fieldNames().forEachRemaining(names::add));
        columns.addAll(names);
        List<List<String>> out = new ArrayList<>();
        values.forEach(v -> out.add(columns.stream().map(c -> {
            JsonNode cell = v.path(c);
            return cell.isValueNode() ? cell.asText() : cell.isMissingNode() ? "" : cell.toString();
        }).toList()));
        return out;
    }

    @Override
    public void close() {
        client.shutdownNow();
    }
}
