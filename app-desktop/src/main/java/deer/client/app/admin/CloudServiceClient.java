package deer.client.app.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.db.cloud.ServiceApi;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;

/** Le richieste al servizio di gestione con un gettone, che resta solo in memoria. Le chiamate bloccano. */
final class CloudServiceClient implements AutoCloseable {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    private final ServiceApi api;
    private final String authorization;

    CloudServiceClient(ServiceApi api, char[] token) {
        this.api = api;
        this.authorization = "Bearer " + new String(token);
    }

    /** L'indirizzo di una richiesta; il gettone non va mai a un altro servizio. */
    static String url(String base, String path, String version) {
        String url = path.startsWith("https://") ? path : base + path;
        if (!url.startsWith(base + "/")) {
            throw new IllegalArgumentException(url);
        }
        return url.contains("api-version=") || version.isEmpty() ? url
                : url + (url.contains("?") ? "&" : "?") + "api-version=" + version;
    }

    JsonNode send(String method, String path, String version, String body) throws IOException, InterruptedException {
        HttpResponse<String> response = client.send(HttpRequest.newBuilder(URI.create(url(api.base(), path, version)))
                .timeout(Duration.ofSeconds(60)).header("Authorization", authorization)
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() / 100 != 2) {
            throw new IOException("HTTP " + response.statusCode() + ": " + response.body());
        }
        return response.body().isBlank() ? JSON.createObjectNode() : JSON.readTree(response.body());
    }

    /** Un elenco intero, seguendo le pagine. */
    ArrayNode list(String path, String version) throws IOException, InterruptedException {
        ArrayNode out = JSON.createArrayNode();
        String next = path;
        String with = version;
        while (!next.isEmpty()) {
            JsonNode page = send("GET", next, with, null);
            page.path("value").forEach(out::add);
            next = page.path("nextLink").asText("");
            with = "";
        }
        return out;
    }

    /** L'identificativo del server della connessione, cercato in tutti gli abbonamenti; vuoto se non c'è. */
    String[] find(String host) throws IOException, InterruptedException {
        String name = host.toLowerCase(Locale.ROOT).split("[.,\\\\:]", 2)[0];
        String first = "";
        for (JsonNode subscription : list(api.subscriptions(), "")) {
            String id = subscription.path("id").asText();
            first = first.isEmpty() ? id : first;
            for (JsonNode server : list(id + api.servers(), "")) {
                if (server.path("name").asText().equalsIgnoreCase(name)) {
                    return new String[] {id, server.path("id").asText()};
                }
            }
        }
        return new String[] {first, ""};
    }

    /** Le proprietà annidate diventano colonne dell'elenco. */
    static ObjectNode flat(ArrayNode items) {
        ObjectNode out = JSON.createObjectNode();
        ArrayNode rows = out.putArray("value");
        for (JsonNode item : items) {
            ObjectNode row = rows.addObject();
            item.properties().forEach(f -> {
                if (f.getKey().equals("properties")) {
                    f.getValue().properties().forEach(p -> row.set(p.getKey(), p.getValue()));
                } else {
                    row.set(f.getKey(), f.getValue());
                }
            });
        }
        return out;
    }

    @Override
    public void close() {
        client.shutdownNow();
    }
}
