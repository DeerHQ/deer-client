package deer.client.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.core.Explanation;
import deer.client.core.Secret;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.Optional;

/**
 * L'API Messages di Anthropic: {@code POST /v1/messages} con le intestazioni
 * {@code x-api-key} e {@code anthropic-version}; la conversazione con
 * {@code "stream": true}, immagini e strumenti; l'elenco dei modelli da
 * {@code GET /v1/models}.
 */
public final class AnthropicProvider extends HttpAiProvider {
    /** L'indirizzo dell'API. */
    public static final URI ENDPOINT = URI.create("https://api.anthropic.com/v1/messages");
    /** La versione dell'API che il client parla. */
    public static final String API_VERSION = "2023-06-01";

    private final URI endpoint;
    private final String model;
    private final Secret key;

    /**
     * @param key la chiave API; chi la passa la chiude quando la richiesta è finita
     */
    public AnthropicProvider(String model, Secret key) {
        this(defaultClient(), ENDPOINT, model, key, REQUEST_TIMEOUT);
    }

    /** Con un client e un indirizzo scelti: per le prove con un server locale. */
    public AnthropicProvider(HttpClient client, URI endpoint, String model, Secret key, Duration timeout) {
        super(client, timeout);
        this.endpoint = endpoint;
        this.model = model;
        this.key = key;
    }

    @Override
    public String describe() {
        return "Anthropic " + model;
    }

    @Override
    URI endpoint() {
        return endpoint;
    }

    @Override
    Optional<URI> modelsEndpoint() {
        return Optional.of(endpoint.resolve("models"));
    }

    @Override
    Optional<URI> nextModelsPage(URI endpoint, JsonNode response) throws AiException {
        if (!response.path("has_more").asBoolean()) {
            return Optional.empty();
        }
        String lastId = response.path("last_id").asText("");
        if (lastId.isEmpty()) {
            throw new ExplainedAiException(Explanation.of(AiProblem.INCOMPLETE_REPLY));
        }
        return Optional.of(modelsPage(endpoint, "after_id", lastId));
    }

    @Override
    Secret key() {
        return key;
    }

    @Override
    void headers(HttpRequest.Builder request) {
        if (key == null || key.isEmpty()) {
            throw new IllegalStateException("manca la chiave API");
        }
        request.header("x-api-key", key.reveal());
        request.header("anthropic-version", API_VERSION);
    }

    @Override
    ObjectNode body(AiPrompt prompt) {
        ObjectNode body = JSON.createObjectNode();
        body.put("model", model);
        body.put("max_tokens", prompt.maxTokens());
        body.put("system", prompt.system());
        ArrayNode messages = body.putArray("messages");
        ObjectNode user = messages.addObject();
        user.put("role", "user");
        user.put("content", prompt.user());
        return body;
    }

    @Override
    String text(JsonNode response) {
        StringBuilder out = new StringBuilder();
        for (JsonNode block : response.path("content")) {
            if ("text".equals(block.path("type").asText())) {
                out.append(block.path("text").asText());
            }
        }
        return out.toString();
    }

    @Override
    String stopReason(JsonNode response) {
        return response.path("stop_reason").asText("");
    }

    @Override
    ObjectNode chatBody(ChatRequest request) {
        ObjectNode body = JSON.createObjectNode();
        body.put("model", model);
        body.put("max_tokens", request.maxTokens());
        body.put("stream", true);
        if (!request.system().isEmpty()) {
            body.put("system", request.system());
        }
        ArrayNode messages = body.putArray("messages");
        for (ChatMessage m : request.messages()) {
            ObjectNode msg = messages.addObject();
            msg.put("role", m.role() == ChatMessage.Role.USER ? "user" : "assistant");
            ArrayNode content = msg.putArray("content");
            for (ChatPart p : m.parts()) {
                switch (p) {
                    case ChatPart.Text t -> {
                        if (!t.text().isEmpty()) {
                            content.addObject().put("type", "text").put("text", t.text());
                        }
                    }
                    case ChatPart.Image i -> {
                        ObjectNode img = content.addObject().put("type", "image");
                        img.putObject("source").put("type", "base64").put("media_type", i.mediaType())
                                .put("data", i.base64());
                    }
                    case ChatPart.ToolCall c -> content.addObject().put("type", "tool_use").put("id", c.id())
                            .put("name", c.name()).set("input", object(c.inputJson()));
                    case ChatPart.ToolResult r -> content.addObject().put("type", "tool_result")
                            .put("tool_use_id", r.callId()).put("content", r.content()).put("is_error", r.error());
                }
            }
        }
        if (!request.tools().isEmpty()) {
            ArrayNode tools = body.putArray("tools");
            for (ToolSpec t : request.tools()) {
                tools.addObject().put("name", t.name()).put("description", t.description())
                        .set("input_schema", object(t.inputSchema()));
            }
        }
        return body;
    }

    @Override
    void decode(String event, String data, StreamState state) throws AiException {
        JsonNode json = parse(data);
        String type = json.path("type").asText(event);
        switch (type) {
            case "content_block_start" -> {
                JsonNode block = json.path("content_block");
                if ("tool_use".equals(block.path("type").asText())) {
                    ToolBuilder b = state.tool(json.path("index").asText("0"));
                    b.id = block.path("id").asText("");
                    b.name = block.path("name").asText("");
                } else if ("text".equals(block.path("type").asText())) {
                    state.text(block.path("text").asText(""));
                }
            }
            case "content_block_delta" -> {
                JsonNode delta = json.path("delta");
                switch (delta.path("type").asText()) {
                    case "text_delta" -> state.text(delta.path("text").asText(""));
                    case "input_json_delta" -> state.tool(json.path("index").asText("0")).args
                            .append(delta.path("partial_json").asText(""));
                    default -> {
                        // Pensieri e firme non si mostrano.
                    }
                }
            }
            case "message_delta" -> state.stop(json.path("delta").path("stop_reason").asText(""));
            case "message_stop" -> state.done();
            case "error" -> throw new ExplainedAiException(Explanation.of(AiProblem.STOPPED_BY_PROVIDER, detail(json)));
            default -> {
                // ping, message_start, content_block_stop.
            }
        }
    }

    @Override
    public String toString() {
        return "AnthropicProvider[" + model + "]";
    }
}
