package deer.client.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.core.Explanation;
import deer.client.core.Secret;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Un servizio con l'API «chat completions» compatibile con OpenAI, a un
 * indirizzo scelto dall'utente: {@code POST <indirizzo>/chat/completions}.
 * Copre OpenAI, Ollama, LM Studio, OpenRouter, Azure OpenAI, Mistral, Groq e
 * i server locali, che di solito non vogliono una chiave. La conversazione
 * arriva a pezzi ({@code "stream": true}), con immagini e strumenti.
 */
public final class OpenAiCompatibleProvider extends HttpAiProvider {
    private final URI base;
    private final URI endpoint;
    private final String model;
    private final Secret key;
    private final ProviderPreset preset;

    /**
     * @param baseUrl l'indirizzo del servizio, per esempio quello che finisce con {@code /v1}
     * @param key la chiave API, o {@code null} se il servizio non la vuole
     * @throws AiException se l'indirizzo non va bene, o se manderebbe la chiave in chiaro
     */
    public OpenAiCompatibleProvider(String baseUrl, String model, Secret key) throws AiException {
        this(defaultClient(), baseUrl, model, key, REQUEST_TIMEOUT);
    }

    /** Con un client scelto: per le prove con un server locale. */
    public OpenAiCompatibleProvider(HttpClient client, String baseUrl, String model, Secret key, Duration timeout)
            throws AiException {
        this(client, ProviderPreset.CUSTOM, baseUrl, "", model, key, timeout);
    }

    /**
     * Con un preset: decide l'intestazione della chiave e, per Azure OpenAI,
     * il parametro {@code api-version}.
     *
     * @param apiVersion la versione dell'API di Azure; ignorata per gli altri
     */
    public OpenAiCompatibleProvider(HttpClient client, ProviderPreset preset, String baseUrl, String apiVersion,
            String model, Secret key, Duration timeout) throws AiException {
        super(client, timeout);
        boolean withKey = key != null && !key.isEmpty();
        this.base = AiConfig.checkBaseUrl(baseUrl, withKey);
        this.preset = preset == null ? ProviderPreset.CUSTOM : preset;
        String query = "";
        if (this.preset == ProviderPreset.AZURE_OPENAI) {
            String v = apiVersion == null || apiVersion.isBlank() ? ProviderPreset.DEFAULT_AZURE_API_VERSION
                    : apiVersion.strip();
            query = "?api-version=" + URLEncoder.encode(v, StandardCharsets.UTF_8);
        }
        this.endpoint = URI.create(base + "/chat/completions" + query);
        this.model = model;
        this.key = withKey ? key : null;
    }

    @Override
    public String describe() {
        String name = preset.displayName().isEmpty() ? endpoint.getHost() : preset.displayName();
        return model + " (" + name + ")";
    }

    @Override
    URI endpoint() {
        return endpoint;
    }

    @Override
    Optional<URI> modelsEndpoint() {
        return preset.listsModels() ? Optional.of(URI.create(base + "/models")) : Optional.empty();
    }

    @Override
    List<String> modelIds(JsonNode response) {
        List<String> ids = new ArrayList<>(super.modelIds(response));
        // Ollama, con la sua API nativa, chiama l'elenco «models» e il nome «name».
        if (ids.isEmpty()) {
            for (JsonNode m : response.path("models")) {
                String id = m.path("id").asText(m.path("name").asText(""));
                if (!id.isEmpty()) {
                    ids.add(id);
                }
            }
        }
        ids.sort(String.CASE_INSENSITIVE_ORDER);
        return ids;
    }

    @Override
    Secret key() {
        return key;
    }

    @Override
    void headers(HttpRequest.Builder request) {
        if (key == null) {
            return;
        }
        if (preset.auth() == ProviderPreset.Auth.API_KEY_HEADER) {
            request.header("api-key", key.reveal());
        } else {
            request.header("authorization", "Bearer " + key.reveal());
        }
    }

    @Override
    ObjectNode body(AiPrompt prompt) {
        ObjectNode body = JSON.createObjectNode();
        body.put("model", model);
        body.put("max_tokens", prompt.maxTokens());
        body.put("stream", false);
        ArrayNode messages = body.putArray("messages");
        ObjectNode system = messages.addObject();
        system.put("role", "system");
        system.put("content", prompt.system());
        ObjectNode user = messages.addObject();
        user.put("role", "user");
        user.put("content", prompt.user());
        if (prompt.jsonSchema() != null) {
            ObjectNode format = body.putObject("response_format").put("type", "json_schema");
            format.putObject("json_schema").put("name", "reply").put("strict", true)
                    .set("schema", object(prompt.jsonSchema()));
        }
        return body;
    }

    @Override
    String text(JsonNode response) {
        JsonNode choice = response.path("choices").path(0);
        return choice.path("message").path("content").asText("");
    }

    @Override
    String stopReason(JsonNode response) {
        return response.path("choices").path(0).path("finish_reason").asText("");
    }

    @Override
    ObjectNode chatBody(ChatRequest request) {
        ObjectNode body = JSON.createObjectNode();
        body.put("model", model);
        body.put("max_tokens", request.maxTokens());
        body.put("stream", true);
        ArrayNode messages = body.putArray("messages");
        if (!request.system().isEmpty()) {
            messages.addObject().put("role", "system").put("content", request.system());
        }
        for (ChatMessage m : request.messages()) {
            if (m.role() == ChatMessage.Role.ASSISTANT) {
                ObjectNode msg = messages.addObject().put("role", "assistant");
                String text = m.text();
                if (text.isEmpty()) {
                    msg.putNull("content");
                } else {
                    msg.put("content", text);
                }
                List<ChatPart.ToolCall> calls = m.toolCalls();
                if (!calls.isEmpty()) {
                    ArrayNode tc = msg.putArray("tool_calls");
                    for (ChatPart.ToolCall c : calls) {
                        ObjectNode call = tc.addObject().put("id", c.id()).put("type", "function");
                        call.putObject("function").put("name", c.name()).put("arguments", c.inputJson());
                    }
                }
                continue;
            }
            // Gli esiti degli strumenti sono messaggi «tool», subito dopo la risposta che li ha chiesti.
            for (ChatPart p : m.parts()) {
                if (p instanceof ChatPart.ToolResult r) {
                    messages.addObject().put("role", "tool").put("tool_call_id", r.callId())
                            .put("content", (r.error() ? "ERROR: " : "") + r.content());
                }
            }
            boolean images = m.parts().stream().anyMatch(ChatPart.Image.class::isInstance);
            String text = m.text();
            if (!images && text.isEmpty()) {
                continue;
            }
            ObjectNode msg = messages.addObject().put("role", "user");
            if (!images) {
                msg.put("content", text);
                continue;
            }
            ArrayNode content = msg.putArray("content");
            for (ChatPart p : m.parts()) {
                if (p instanceof ChatPart.Text t && !t.text().isEmpty()) {
                    content.addObject().put("type", "text").put("text", t.text());
                } else if (p instanceof ChatPart.Image i) {
                    content.addObject().put("type", "image_url").putObject("image_url")
                            .put("url", "data:" + i.mediaType() + ";base64," + i.base64());
                }
            }
        }
        if (!request.tools().isEmpty()) {
            ArrayNode tools = body.putArray("tools");
            for (ToolSpec t : request.tools()) {
                ObjectNode fn = tools.addObject().put("type", "function").putObject("function");
                fn.put("name", t.name()).put("description", t.description())
                        .set("parameters", object(t.inputSchema()));
            }
        }
        return body;
    }

    @Override
    void decode(String event, String data, StreamState state) throws AiException {
        if (data.strip().equals("[DONE]")) {
            state.done();
            return;
        }
        JsonNode json = parse(data);
        if (json.has("error")) {
            throw new ExplainedAiException(Explanation.of(AiProblem.STOPPED_BY_PROVIDER, detail(json)));
        }
        JsonNode choice = json.path("choices").path(0);
        JsonNode delta = choice.path("delta");
        if (delta.path("content").isTextual()) {
            state.text(delta.path("content").asText());
        }
        for (JsonNode tc : delta.path("tool_calls")) {
            ToolBuilder b = state.tool(tc.path("index").asText(tc.path("id").asText("0")));
            if (tc.path("id").isTextual() && !tc.path("id").asText().isEmpty()) {
                b.id = tc.path("id").asText();
            }
            JsonNode fn = tc.path("function");
            if (fn.path("name").isTextual() && !fn.path("name").asText().isEmpty()) {
                b.name = fn.path("name").asText();
            }
            if (fn.path("arguments").isTextual()) {
                b.args.append(fn.path("arguments").asText());
            }
        }
        if (choice.path("finish_reason").isTextual()) {
            state.stop(choice.path("finish_reason").asText());
        }
    }

    @Override
    public String toString() {
        return "OpenAiCompatibleProvider[" + model + "]";
    }
}
