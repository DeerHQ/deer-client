package deer.client.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.core.Secret;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** La conversazione a pezzi, le immagini, gli strumenti e l'elenco dei modelli, contro un server finto. */
class StreamingProviderTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    /** Una chiave finta, nuova a ogni prova: non è una credenziale. */
    private final String fakeKey = "chiave-finta-" + UUID.randomUUID();
    private FakeAiServer server;

    @BeforeEach
    void avvia() throws Exception {
        server = new FakeAiServer();
    }

    @AfterEach
    void ferma() {
        server.close();
    }

    private AiProvider provider(ProviderPreset preset, String base, String model) throws AiException {
        AiConfig c = new AiConfig(preset.kind(), model, base, preset.id(), "", null, null);
        return AiProviders.create(c, Secret.of(fakeKey), HttpClient.newHttpClient(), Duration.ofSeconds(10));
    }

    private static ChatRequest richiesta(List<ToolSpec> tools) {
        ChatMessage user = new ChatMessage(ChatMessage.Role.USER, List.of(new ChatPart.Text("conta i clienti"),
                new ChatPart.Image("image/png", Base64.getEncoder().encodeToString(new byte[] {1, 2, 3}), "a.png")));
        return new ChatRequest("istruzioni", List.of(user), tools, 100);
    }

    @Test
    void anthropicArrivaAPezziEDescriveUnoStrumento() throws Exception {
        server.chunks = List.of(
                FakeAiServer.event("message_start", "{\"type\":\"message_start\"}"),
                FakeAiServer.event("content_block_start", "{\"type\":\"content_block_start\",\"index\":0,"
                        + "\"content_block\":{\"type\":\"text\",\"text\":\"\"}}"),
                FakeAiServer.event("content_block_delta", "{\"type\":\"content_block_delta\",\"index\":0,"
                        + "\"delta\":{\"type\":\"text_delta\",\"text\":\"Leggo \"}}"),
                FakeAiServer.event("content_block_delta", "{\"type\":\"content_block_delta\",\"index\":0,"
                        + "\"delta\":{\"type\":\"text_delta\",\"text\":\"la tabella.\"}}"),
                FakeAiServer.event("content_block_start", "{\"type\":\"content_block_start\",\"index\":1,"
                        + "\"content_block\":{\"type\":\"tool_use\",\"id\":\"tu_1\",\"name\":\"describe_table\","
                        + "\"input\":{}}}"),
                FakeAiServer.event("content_block_delta", "{\"type\":\"content_block_delta\",\"index\":1,"
                        + "\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"table\\\":\"}}"),
                FakeAiServer.event("content_block_delta", "{\"type\":\"content_block_delta\",\"index\":1,"
                        + "\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"\\\"clienti\\\"}\"}}"),
                FakeAiServer.event("message_delta", "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":"
                        + "\"tool_use\"}}"),
                FakeAiServer.event("message_stop", "{\"type\":\"message_stop\"}"));
        List<String> pieces = new CopyOnWriteArrayList<>();
        ChatReply reply = provider(ProviderPreset.ANTHROPIC, server.base() + "/v1", "claude-sonnet-5-5")
                .chat(richiesta(AgentTools.specs()), pieces::add).get(10, TimeUnit.SECONDS);
        assertEquals(List.of("Leggo ", "la tabella."), pieces);
        assertEquals("Leggo la tabella.", reply.text());
        assertEquals("tool_use", reply.stopReason());
        assertEquals(1, reply.toolCalls().size());
        assertEquals("tu_1", reply.toolCalls().getFirst().id());
        assertEquals("clienti", JSON.readTree(reply.toolCalls().getFirst().inputJson()).path("table").asText());

        FakeAiServer.Recorded r = server.last();
        assertEquals("/v1/messages", r.uri().getPath());
        assertEquals(List.of(fakeKey), r.headers().get("X-api-key"));
        assertFalse(r.body().contains(fakeKey));
        JsonNode body = JSON.readTree(r.body());
        assertTrue(body.path("stream").asBoolean());
        assertEquals("istruzioni", body.path("system").asText());
        JsonNode content = body.path("messages").path(0).path("content");
        assertEquals("image", content.path(1).path("type").asText());
        assertEquals("image/png", content.path(1).path("source").path("media_type").asText());
        assertEquals(3, body.path("tools").size());
        assertEquals("object", body.path("tools").path(0).path("input_schema").path("type").asText());
    }

    @Test
    void openAiArrivaAPezziConGliStrumentiEDone() throws Exception {
        server.chunks = List.of(
                FakeAiServer.data("{\"choices\":[{\"delta\":{\"role\":\"assistant\",\"content\":\"Ciao\"}}]}"),
                FakeAiServer.data("{\"choices\":[{\"delta\":{\"content\":\" mondo\"}}]}"),
                FakeAiServer.data("{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c1\","
                        + "\"type\":\"function\",\"function\":{\"name\":\"propose_query\",\"arguments\":\"\"}}]}}]}"),
                FakeAiServer.data("{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":"
                        + "{\"arguments\":\"{\\\"sql\\\":\\\"select 1\\\"}\"}}]}}]}"),
                FakeAiServer.data("{\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}"),
                FakeAiServer.data("[DONE]"));
        List<String> pieces = new CopyOnWriteArrayList<>();
        ChatReply reply = provider(ProviderPreset.OPENROUTER, server.base() + "/api/v1", "m")
                .chat(richiesta(AgentTools.specs()), pieces::add).get(10, TimeUnit.SECONDS);
        assertEquals("Ciao mondo", reply.text());
        assertEquals(List.of("Ciao", " mondo"), pieces);
        assertEquals("propose_query", reply.toolCalls().getFirst().name());
        assertEquals("c1", reply.toolCalls().getFirst().id());
        assertEquals("select 1", JSON.readTree(reply.toolCalls().getFirst().inputJson()).path("sql").asText());

        FakeAiServer.Recorded r = server.last();
        assertEquals("/api/v1/chat/completions", r.uri().getPath());
        assertEquals(List.of("Bearer " + fakeKey), r.headers().get("Authorization"));
        JsonNode body = JSON.readTree(r.body());
        assertEquals("system", body.path("messages").path(0).path("role").asText());
        JsonNode user = body.path("messages").path(1).path("content");
        assertEquals("image_url", user.path(1).path("type").asText());
        assertTrue(user.path(1).path("image_url").path("url").asText().startsWith("data:image/png;base64,"));
        assertEquals("function", body.path("tools").path(0).path("type").asText());
    }

    @Test
    void gliEsitiDegliStrumentiTornanoNelFormatoDelProvider() throws Exception {
        server.chunks = List.of(FakeAiServer.data("{\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}"),
                FakeAiServer.data("[DONE]"));
        ChatMessage call = new ChatMessage(ChatMessage.Role.ASSISTANT, List.of(new ChatPart.ToolCall("c1",
                "describe_table", "{\"table\":\"clienti\"}")));
        ChatMessage result = new ChatMessage(ChatMessage.Role.USER, List.of(new ChatPart.ToolResult("c1",
                "describe_table", "TABLE clienti (id integer)", false)));
        ChatRequest req = new ChatRequest("s", List.of(ChatMessage.user("descrivi"), call, result),
                AgentTools.specs(), 100);
        provider(ProviderPreset.OPENAI, server.base() + "/v1", "m").chat(req, t -> {}).get(10, TimeUnit.SECONDS);
        JsonNode messages = JSON.readTree(server.last().body()).path("messages");
        assertEquals("c1", messages.path(2).path("tool_calls").path(0).path("id").asText());
        assertEquals("tool", messages.path(3).path("role").asText());
        assertEquals("c1", messages.path(3).path("tool_call_id").asText());

        server.chunks = List.of(FakeAiServer.event("content_block_delta", "{\"type\":\"content_block_delta\","
                + "\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"ok\"}}"),
                FakeAiServer.event("message_stop", "{\"type\":\"message_stop\"}"));
        provider(ProviderPreset.ANTHROPIC, server.base() + "/v1", "m").chat(req, t -> {}).get(10, TimeUnit.SECONDS);
        JsonNode anthropic = JSON.readTree(server.last().body()).path("messages");
        assertEquals("tool_use", anthropic.path(1).path("content").path(0).path("type").asText());
        assertEquals("clienti", anthropic.path(1).path("content").path(0).path("input").path("table").asText());
        assertEquals("tool_result", anthropic.path(2).path("content").path(0).path("type").asText());
        assertEquals("c1", anthropic.path(2).path("content").path(0).path("tool_use_id").asText());
    }

    @Test
    void geminiUsaLApiNativaELaChiaveNellIntestazione() throws Exception {
        server.chunks = List.of(
                FakeAiServer.data("{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":\"Ec\"}]}}]}"),
                FakeAiServer.data("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"co\"},{\"functionCall\":"
                        + "{\"name\":\"describe_table\",\"args\":{\"table\":\"ordini\"}}}]},\"finishReason\":\"STOP\"}]}"));
        ChatReply reply = provider(ProviderPreset.GEMINI, server.base() + "/v1beta", "gemini-x")
                .chat(richiesta(AgentTools.specs()), t -> {}).get(10, TimeUnit.SECONDS);
        assertEquals("Ecco", reply.text());
        assertEquals("describe_table", reply.toolCalls().getFirst().name());
        assertEquals("STOP", reply.stopReason());
        FakeAiServer.Recorded r = server.last();
        assertEquals("/v1beta/models/gemini-x:streamGenerateContent", r.uri().getPath());
        assertEquals("alt=sse", r.uri().getQuery());
        assertFalse(r.uri().toString().contains(fakeKey));
        assertEquals(List.of(fakeKey), r.headers().get("X-goog-api-key"));
        JsonNode body = JSON.readTree(r.body());
        assertEquals("istruzioni", body.path("systemInstruction").path("parts").path(0).path("text").asText());
        assertEquals("image/png", body.path("contents").path(0).path("parts").path(1).path("inlineData")
                .path("mimeType").asText());
        assertEquals("describe_table", body.path("tools").path(0).path("functionDeclarations").path(0)
                .path("name").asText());
        assertThrows(AiException.class, () -> provider(ProviderPreset.GEMINI, server.base(), "../x"));
    }

    @Test
    void azureMandaApiKeyEApiVersion() throws Exception {
        server.chunks = List.of(FakeAiServer.data("{\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}"),
                FakeAiServer.data("[DONE]"));
        AiConfig c = new AiConfig(AiProviderKind.OPENAI_COMPATIBLE, "gpt", server.base()
                + "/openai/deployments/mio", ProviderPreset.AZURE_OPENAI.id(), "2025-01-01", null, null);
        AiProviders.create(c, Secret.of(fakeKey), HttpClient.newHttpClient(), null)
                .chat(richiesta(List.of()), t -> {}).get(10, TimeUnit.SECONDS);
        FakeAiServer.Recorded r = server.last();
        assertEquals("/openai/deployments/mio/chat/completions", r.uri().getPath());
        assertEquals("api-version=2025-01-01", r.uri().getQuery());
        assertEquals(List.of(fakeKey), r.headers().get("Api-key"));
        assertNull(r.headers().get("Authorization"));
        assertThrows(ExecutionException.class, () -> AiProviders.create(c, Secret.of(fakeKey)).models().get());
    }

    @Test
    void lElencoDeiModelliArrivaDalServizio() throws Exception {
        server.contentType = "application/json";
        server.chunks = List.of("{\"data\":[{\"id\":\"zeta\"},{\"id\":\"alfa\"}]}");
        assertEquals(List.of("alfa", "zeta"), provider(ProviderPreset.OLLAMA, server.base() + "/v1", "m").models()
                .get(10, TimeUnit.SECONDS));
        assertEquals("/v1/models", server.last().uri().getPath());
        assertEquals("GET", server.last().method());

        server.chunks = List.of("{\"data\":[{\"id\":\"claude-a\"}]}");
        assertEquals(List.of("claude-a"), provider(ProviderPreset.ANTHROPIC, server.base() + "/v1", "m").models()
                .get(10, TimeUnit.SECONDS));
        assertEquals("/v1/models", server.last().uri().getPath());

        server.chunks = List.of("{\"models\":[{\"name\":\"models/gemini-a\",\"supportedGenerationMethods\":"
                + "[\"generateContent\"]},{\"name\":\"models/embed\",\"supportedGenerationMethods\":"
                + "[\"embedContent\"]}]}");
        assertEquals(List.of("gemini-a"), provider(ProviderPreset.GEMINI, server.base() + "/v1beta", "m").models()
                .get(10, TimeUnit.SECONDS));
    }

    @Test
    void unErroreDentroIlFlussoFermaLaRisposta() throws Exception {
        server.chunks = List.of(FakeAiServer.event("content_block_delta", "{\"type\":\"content_block_delta\","
                + "\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"a\"}}"),
                FakeAiServer.event("error", "{\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\","
                        + "\"message\":\"Overloaded\"}}"));
        ExecutionException e = assertThrows(ExecutionException.class, () -> provider(ProviderPreset.ANTHROPIC,
                server.base() + "/v1", "m").chat(richiesta(List.of()), t -> {}).get(10, TimeUnit.SECONDS));
        assertTrue(assertInstanceOf(AiException.class, e.getCause()).getMessage().contains("Overloaded"));
    }

    @Test
    void unaRispostaInteraFermataAlLimiteDiTokenNonSiAccetta() throws Exception {
        server.contentType = "application/json";
        for (var reply : List.of(
                Map.entry(ProviderPreset.OPENAI, "{\"choices\":[{\"message\":{\"content\":\"SELECT * FROM ordini\"},"
                        + "\"finish_reason\":\"length\"}]}"),
                Map.entry(ProviderPreset.ANTHROPIC, "{\"content\":[{\"type\":\"text\",\"text\":\"SELECT 1\"}],"
                        + "\"stop_reason\":\"max_tokens\"}"),
                Map.entry(ProviderPreset.GEMINI, "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"SELECT 1\"}]},"
                        + "\"finishReason\":\"MAX_TOKENS\"}]}"))) {
            server.chunks = List.of(reply.getValue());
            ExecutionException e = assertThrows(ExecutionException.class, () -> provider(reply.getKey(),
                    server.base() + "/v1", "m").send(new AiPrompt("s", "u", 10)).get(10, TimeUnit.SECONDS));
            assertEquals(AiProblem.TOKEN_LIMIT, assertInstanceOf(ExplainedAiException.class, e.getCause())
                    .explanation().code());
        }
    }

    @Test
    void laConversazioneTieneIlTestoFermatoAlLimiteELoDice() throws Exception {
        server.chunks = List.of(FakeAiServer.data("{\"choices\":[{\"delta\":{\"content\":\"Uno, \"},"
                + "\"finish_reason\":\"length\"}]}"), FakeAiServer.data("[DONE]"));
        ChatReply reply = provider(ProviderPreset.OPENAI, server.base() + "/v1", "m")
                .chat(richiesta(List.of()), t -> {}).get(10, TimeUnit.SECONDS);
        assertEquals("Uno, ", reply.text());
        assertTrue(reply.truncated());
        assertFalse(new ChatReply("x", List.of(), "stop").truncated());
    }

    @Test
    void unFlussoChiusoSenzaDireCheEFinitoNonEUnaRispostaIntera() throws Exception {
        for (var piece : List.of(
                Map.entry(ProviderPreset.OPENAI, FakeAiServer.data(
                        "{\"choices\":[{\"delta\":{\"content\":\"Uno, \"},\"finish_reason\":null}]}")),
                Map.entry(ProviderPreset.ANTHROPIC, FakeAiServer.event("content_block_delta", "{\"type\":"
                        + "\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"Uno, \"}}")),
                Map.entry(ProviderPreset.GEMINI, FakeAiServer.data(
                        "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Uno, \"}]}}]}")))) {
            server.chunks = List.of(piece.getValue());
            ExecutionException e = assertThrows(ExecutionException.class, () -> provider(piece.getKey(),
                    server.base() + "/v1", "m").chat(richiesta(List.of()), t -> {}).get(10, TimeUnit.SECONDS));
            assertEquals(AiProblem.INCOMPLETE_REPLY, assertInstanceOf(ExplainedAiException.class, e.getCause())
                    .explanation().code());
        }
    }

    @Test
    void unServizioCheSiFermaAMetaScadeColTempoMassimo() throws Exception {
        String piece = FakeAiServer.data("{\"choices\":[{\"delta\":{\"content\":\"Uno\"}}]}");
        server.chunks = List.of(piece);
        server.pauseMillis = 5_000;
        var provider = new OpenAiCompatibleProvider(HttpClient.newHttpClient(), ProviderPreset.OPENAI,
                server.base() + "/v1", "", "m", null, Duration.ofMillis(700));
        for (var call : List.of(provider.chat(richiesta(List.of()), t -> {}), provider.send(new AiPrompt("s", "u", 10)),
                provider.models())) {
            ExecutionException e = assertThrows(ExecutionException.class, () -> call.get(3, TimeUnit.SECONDS));
            assertEquals(AiProblem.TIMEOUT, assertInstanceOf(ExplainedAiException.class, e.getCause())
                    .explanation().code());
        }
    }

    @Test
    void unaRispostaLungaCheContinuaAdArrivareNonScade() throws Exception {
        String piece = FakeAiServer.data("{\"choices\":[{\"delta\":{\"content\":\"a\"}}]}");
        server.chunks = List.of(piece, piece, piece, piece, piece, piece, FakeAiServer.data("[DONE]"));
        server.pauseMillis = 300;
        var provider = new OpenAiCompatibleProvider(HttpClient.newHttpClient(), ProviderPreset.OPENAI,
                server.base() + "/v1", "", "m", null, Duration.ofSeconds(1));
        assertEquals("aaaaaa", provider.chat(richiesta(List.of()), t -> {}).get(10, TimeUnit.SECONDS).text());
    }

    @Test
    void unErroreHttpDelFlussoSiLeggeIntero() throws Exception {
        server.status = 429;
        server.contentType = "application/json";
        server.chunks = List.of("{\"error\":{\"message\":\"rate limit\"}}");
        ExecutionException e = assertThrows(ExecutionException.class, () -> provider(ProviderPreset.GROQ,
                server.base() + "/v1", "m").chat(richiesta(List.of()), t -> {}).get(10, TimeUnit.SECONDS));
        AiException ai = assertInstanceOf(AiException.class, e.getCause());
        assertTrue(ai.getMessage().contains("429"));
        assertTrue(ai.getMessage().contains("rate limit"));
        assertFalse(ai.getMessage().contains(fakeKey));
    }

    @Test
    void ilFlussoSiFermaColPulsanteStop() throws Exception {
        server.pauseMillis = 300;
        server.chunks = java.util.Collections.nCopies(30,
                FakeAiServer.data("{\"choices\":[{\"delta\":{\"content\":\"x\"}}]}"));
        List<String> pieces = new CopyOnWriteArrayList<>();
        CompletableFuture<ChatReply> f = provider(ProviderPreset.OPENAI, server.base() + "/v1", "m")
                .chat(richiesta(List.of()), pieces::add);
        for (int i = 0; i < 100 && pieces.isEmpty(); i++) {
            Thread.sleep(20);
        }
        assertFalse(pieces.isEmpty(), "il primo pezzo deve arrivare prima della fine");
        assertTrue(f.cancel(true));
        int seen = pieces.size();
        Thread.sleep(800);
        assertTrue(pieces.size() <= seen + 1, "dopo lo stop non arrivano altri pezzi: " + pieces.size());
    }
}
