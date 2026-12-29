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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * L'API nativa di Google Gemini: {@code POST <indirizzo>/models/<modello>:generateContent}
 * e, per la conversazione a pezzi, {@code :streamGenerateContent?alt=sse}. La
 * chiave va nell'intestazione {@code x-goog-api-key}, mai nell'indirizzo.
 */
public final class GeminiProvider extends HttpAiProvider {
    private static final Pattern MODEL = Pattern.compile("[A-Za-z0-9._-]+");

    private final URI base;
    private final String model;
    private final Secret key;

    /**
     * @param baseUrl l'indirizzo dell'API, di solito {@link ProviderPreset#GEMINI}
     * @throws AiException se l'indirizzo o il nome del modello non vanno bene
     */
    public GeminiProvider(HttpClient client, String baseUrl, String model, Secret key, Duration timeout)
            throws AiException {
        super(client == null ? defaultClient() : client, timeout);
        boolean withKey = key != null && !key.isEmpty();
        this.base = AiConfig.checkBaseUrl(baseUrl, withKey);
        String m = model == null ? "" : model.strip();
        if (m.startsWith("models/")) {
            m = m.substring("models/".length());
        }
        if (!MODEL.matcher(m).matches()) {
            throw new ExplainedAiException(Explanation.of(AiProblem.INVALID_MODEL_NAME, m));
        }
        this.model = m;
        this.key = withKey ? key : null;
    }

    @Override
    public String describe() {
        return "Gemini " + model;
    }

    @Override
    URI endpoint() {
        return URI.create(base + "/models/" + model + ":generateContent");
    }

    @Override
    URI streamEndpoint() {
        return URI.create(base + "/models/" + model + ":streamGenerateContent?alt=sse");
    }

    @Override
    Optional<URI> modelsEndpoint() {
        return Optional.of(URI.create(base + "/models"));
    }

    @Override
    Optional<URI> nextModelsPage(URI endpoint, JsonNode response) {
        String token = response.path("nextPageToken").asText("");
        return token.isEmpty() ? Optional.empty() : Optional.of(modelsPage(endpoint, "pageToken", token));
    }

    @Override
    List<String> modelIds(JsonNode response) {
        List<String> out = new ArrayList<>();
        for (JsonNode m : response.path("models")) {
            String name = m.path("name").asText("");
            boolean generates = !m.has("supportedGenerationMethods");
            for (JsonNode method : m.path("supportedGenerationMethods")) {
                generates |= "generateContent".equals(method.asText());
            }
            if (!name.isEmpty() && generates) {
                out.add(name.startsWith("models/") ? name.substring("models/".length()) : name);
            }
        }
        return out;
    }

    @Override
    Secret key() {
        return key;
    }

    @Override
    void headers(HttpRequest.Builder request) {
        if (key == null) {
            throw new IllegalStateException("manca la chiave API");
        }
        request.header("x-goog-api-key", key.reveal());
    }

    @Override
    ObjectNode body(AiPrompt prompt) {
        return chatBody(ChatRequest.of(prompt));
    }

    @Override
    String text(JsonNode response) {
        StringBuilder out = new StringBuilder();
        for (JsonNode part : response.path("candidates").path(0).path("content").path("parts")) {
            out.append(part.path("text").asText(""));
        }
        return out.toString();
    }

    @Override
    String stopReason(JsonNode response) {
        return response.path("candidates").path(0).path("finishReason").asText("");
    }

    @Override
    ObjectNode chatBody(ChatRequest request) {
        ObjectNode body = JSON.createObjectNode();
        if (!request.system().isEmpty()) {
            body.putObject("systemInstruction").putArray("parts").addObject().put("text", request.system());
        }
        ArrayNode contents = body.putArray("contents");
        for (ChatMessage m : request.messages()) {
            ObjectNode msg = contents.addObject().put("role", m.role() == ChatMessage.Role.USER ? "user" : "model");
            ArrayNode parts = msg.putArray("parts");
            for (ChatPart p : m.parts()) {
                switch (p) {
                    case ChatPart.Text t -> {
                        if (!t.text().isEmpty()) {
                            parts.addObject().put("text", t.text());
                        }
                    }
                    case ChatPart.Image i -> parts.addObject().putObject("inlineData").put("mimeType", i.mediaType())
                            .put("data", i.base64());
                    case ChatPart.ToolCall c -> parts.addObject().putObject("functionCall").put("name", c.name())
                            .set("args", object(c.inputJson()));
                    case ChatPart.ToolResult r -> {
                        ObjectNode response = parts.addObject().putObject("functionResponse").put("name", r.name())
                                .putObject("response");
                        response.put(r.error() ? "error" : "content", r.content());
                    }
                }
            }
        }
        if (!request.tools().isEmpty()) {
            ArrayNode decls = body.putArray("tools").addObject().putArray("functionDeclarations");
            for (ToolSpec t : request.tools()) {
                decls.addObject().put("name", t.name()).put("description", t.description())
                        .set("parameters", object(t.inputSchema()));
            }
        }
        body.putObject("generationConfig").put("maxOutputTokens", request.maxTokens());
        return body;
    }

    @Override
    void decode(String event, String data, StreamState state) throws AiException {
        JsonNode json = parse(data);
        if (json.has("error")) {
            throw new ExplainedAiException(Explanation.of(AiProblem.STOPPED_BY_PROVIDER, detail(json)));
        }
        JsonNode candidate = json.path("candidates").path(0);
        for (JsonNode part : candidate.path("content").path("parts")) {
            if (part.has("text")) {
                state.text(part.path("text").asText(""));
            }
            if (part.has("functionCall")) {
                // Gemini non numera le chiamate: ognuna ha il suo posto.
                ToolBuilder b = state.tool("g" + state.toolCount());
                JsonNode fn = part.path("functionCall");
                b.name = fn.path("name").asText("");
                b.id = fn.path("id").asText("");
                b.args.append(fn.path("args").isMissingNode() ? "{}" : fn.path("args").toString());
            }
        }
        if (candidate.path("finishReason").isTextual()) {
            state.stop(candidate.path("finishReason").asText());
        }
    }

    @Override
    public String toString() {
        return "GeminiProvider[" + model + "]";
    }
}
