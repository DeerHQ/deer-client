package deer.client.ai.mcp;

import deer.client.core.Secret;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Il lanciatore stdio del server MCP: un agente come Claude Code lo avvia
 * come processo e gli parla con un messaggio JSON-RPC per riga; il ponte
 * passa ogni messaggio all'endpoint HTTP dell'applicazione aperta, con il
 * token, e scrive la risposta su una riga. Il token non passa dagli
 * argomenti del processo: arriva dall'ambiente o dall'archivio delle
 * credenziali.
 */
public final class McpStdioBridge {
    private final HttpClient client;
    private final URI endpoint;
    private final Secret token;

    /**
     * @param endpoint l'endpoint dell'applicazione, su questo computer
     * @param token il token; resta di chi lo passa
     */
    public McpStdioBridge(HttpClient client, URI endpoint, Secret token) {
        if (endpoint.getHost() == null || !McpHttpServer.localHost(endpoint.getHost())) {
            throw new IllegalArgumentException("Il ponte parla solo con questo computer");
        }
        this.client = client == null ? HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build() : client;
        this.endpoint = endpoint;
        this.token = token;
    }

    /**
     * Passa i messaggi finché l'ingresso non finisce.
     *
     * @param in i messaggi dell'agente, uno per riga
     * @param out le risposte, una per riga
     * @param err i messaggi per chi guarda il log dell'agente
     */
    public void run(InputStream in, PrintStream out, PrintStream err) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isBlank()) {
                continue;
            }
            String answer = forward(line, err);
            if (answer != null && !answer.isBlank()) {
                out.println(answer.strip().replace("\n", " "));
                out.flush();
            }
        }
    }

    private String forward(String message, PrintStream err) {
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofMinutes(McpHttpServer.ANSWER_MINUTES + 1))
                .header("content-type", "application/json")
                .header("accept", "application/json, text/event-stream")
                .header("authorization", "Bearer " + token.reveal())
                .POST(HttpRequest.BodyPublishers.ofString(message, StandardCharsets.UTF_8)).build();
        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(
                    StandardCharsets.UTF_8));
            if (response.statusCode() == 200) {
                return response.body();
            }
            if (response.statusCode() != 202) {
                err.println("Deer Client MCP: HTTP " + response.statusCode());
                return errorFor(message, "Deer Client ha risposto HTTP " + response.statusCode());
            }
            return null;
        } catch (IOException e) {
            err.println("Deer Client MCP: applicazione non raggiungibile (" + e.getClass().getSimpleName() + ")");
            return errorFor(message, "Deer Client non è aperto, o il server MCP è spento");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /** Una risposta d'errore per una richiesta, o niente per una notifica. */
    static String errorFor(String message, String text) {
        try {
            var json = new com.fasterxml.jackson.databind.ObjectMapper();
            var request = json.readTree(message);
            if (request == null || !request.has("id") || request.get("id").isNull()) {
                return null;
            }
            var r = json.createObjectNode();
            r.put("jsonrpc", "2.0");
            r.set("id", request.get("id"));
            r.putObject("error").put("code", -32000).put("message", text);
            return r.toString();
        } catch (IOException e) {
            return null;
        }
    }
}
