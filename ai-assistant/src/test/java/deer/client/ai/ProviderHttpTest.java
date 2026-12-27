package deer.client.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import deer.client.core.Secret;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** I provider contro un server HTTP finto su questo computer: nessuna API vera. */
class ProviderHttpTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private HttpServer server;
    private final AtomicReference<Recorded> last = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String reply = "{}";
    private volatile long delayMillis;
    private final AtomicInteger calls = new AtomicInteger();
    /** Una chiave finta, nuova a ogni prova: non è una credenziale. */
    private final String fakeKey = "chiave-finta-" + UUID.randomUUID();

    private record Recorded(String method, URI uri, Map<String, List<String>> headers, String body) {}

    @BeforeEach
    void avvia() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            last.set(new Recorded(exchange.getRequestMethod(), exchange.getRequestURI(),
                    Map.copyOf(exchange.getRequestHeaders()), body));
            if (delayMillis > 0) {
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] out = reply.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("content-type", "application/json");
            exchange.sendResponseHeaders(status, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void ferma() {
        server.stop(0);
    }

    private String base() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static SchemaContext contesto() {
        // Le righe ci sono ma senza consenso: non devono partire.
        return new SchemaContext("DialettoX", List.of(PromptBuilderTest.CLIENTI), PromptBuilderTest.ESEMPI, false);
    }

    private AnthropicProvider anthropic(Duration timeout) {
        return new AnthropicProvider(HttpClient.newHttpClient(), URI.create(base() + "/v1/messages"),
                "claude-sonnet-5-5", Secret.of(fakeKey), timeout);
    }

    @Test
    void anthropicMandaLaChiaveSoloNellIntestazioneEIMetadatiScelti() throws Exception {
        reply = "{\"content\":[{\"type\":\"text\",\"text\":\"```sql\\nselect 1\\n```\"}]}";
        AiPrompt prompt = new PromptBuilder("Italian").generate(contesto(), "conta i clienti");
        String text = anthropic(null).send(prompt).get(10, TimeUnit.SECONDS);
        assertEquals("select 1", ReplyParser.extractSql(text));

        Recorded r = last.get();
        assertEquals("POST", r.method());
        assertEquals("/v1/messages", r.uri().getPath());
        assertNull(r.uri().getQuery());
        assertEquals(List.of(fakeKey), r.headers().get("X-api-key"));
        assertEquals(List.of("2023-06-01"), r.headers().get("Anthropic-version"));
        assertFalse(r.body().contains(fakeKey));
        assertFalse(r.uri().toString().contains(fakeKey));

        JsonNode body = JSON.readTree(r.body());
        assertEquals("claude-sonnet-5-5", body.path("model").asText());
        assertEquals(prompt.system(), body.path("system").asText());
        assertEquals(1, body.path("messages").size());
        assertEquals("user", body.path("messages").path(0).path("role").asText());
        String sent = body.path("messages").path(0).path("content").asText();
        assertEquals(prompt.user(), sent);
        assertTrue(sent.contains("vendite.clienti"));
        assertFalse(sent.contains("Rossi Mario"), "le righe partono solo col consenso");
        assertFalse(sent.contains("ordini"));
    }

    @Test
    void openAiCompatibileUsaLIndirizzoSceltoEIlBearer() throws Exception {
        reply = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"La query legge tutto.\"}}]}";
        OpenAiCompatibleProvider p = new OpenAiCompatibleProvider(HttpClient.newHttpClient(), base() + "/v1/",
                "modello-locale", Secret.of(fakeKey), null);
        AiPrompt prompt = new PromptBuilder("Italian").explain(contesto(), "select * from clienti");
        assertEquals("La query legge tutto.", p.send(prompt).get(10, TimeUnit.SECONDS));

        Recorded r = last.get();
        assertEquals("/v1/chat/completions", r.uri().getPath());
        assertEquals(List.of("Bearer " + fakeKey), r.headers().get("Authorization"));
        assertFalse(r.body().contains(fakeKey));
        JsonNode body = JSON.readTree(r.body());
        assertEquals("modello-locale", body.path("model").asText());
        assertEquals("system", body.path("messages").path(0).path("role").asText());
        assertEquals(prompt.user(), body.path("messages").path(1).path("content").asText());
        assertFalse(r.body().contains("Rossi Mario"));
    }

    @Test
    void loSchemaDellaRispostaParteSoloSeCe() throws Exception {
        reply = "{\"choices\":[{\"message\":{\"content\":\"{}\"}}]}";
        OpenAiCompatibleProvider p = new OpenAiCompatibleProvider(HttpClient.newHttpClient(), base() + "/v1", "m",
                null, null);
        p.send(new AiPrompt("s", "u", 10, "{\"type\":\"object\"}")).get(10, TimeUnit.SECONDS);
        JsonNode format = JSON.readTree(last.get().body()).path("response_format");
        assertEquals("json_schema", format.path("type").asText());
        assertEquals("object", format.path("json_schema").path("schema").path("type").asText());
        p.send(new AiPrompt("s", "u", 10)).get(10, TimeUnit.SECONDS);
        assertFalse(last.get().body().contains("response_format"));
    }

    @Test
    void unServerLocaleSenzaChiaveNonRiceveAuthorization() throws Exception {
        reply = "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}";
        new OpenAiCompatibleProvider(HttpClient.newHttpClient(), base() + "/v1", "m", null, null)
                .send(new AiPrompt("s", "u", 10)).get(10, TimeUnit.SECONDS);
        assertNull(last.get().headers().get("Authorization"));
    }

    @Test
    void laChiaveNonViaggiaInChiaroVersoUnServerRemoto() {
        AiException e = assertThrows(AiException.class, () -> new OpenAiCompatibleProvider(
                HttpClient.newHttpClient(), "http://esempio.invalid/v1", "m", Secret.of(fakeKey), null));
        assertFalse(e.getMessage().contains(fakeKey));
        assertThrows(AiException.class, () -> AiConfig.checkBaseUrl("ftp://host/v1", false));
        assertThrows(AiException.class, () -> AiConfig.checkBaseUrl("https://utente:pw@host/v1", false));
    }

    @Test
    void unErroreHttpDiventaUnMessaggioSenzaChiave() {
        status = 401;
        reply = "{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\",\"message\":\"invalid x-api-key\"}}";
        ExecutionException e = assertThrows(ExecutionException.class,
                () -> anthropic(null).send(new AiPrompt("s", "u", 10)).get(10, TimeUnit.SECONDS));
        AiException ai = assertInstanceOf(AiException.class, e.getCause());
        assertTrue(ai.getMessage().contains("401"));
        assertTrue(ai.getMessage().contains("invalid x-api-key"));
        assertFalse(ai.getMessage().contains(fakeKey));
    }

    @Test
    void unaChiaveCheIlServizioRipeteNonArrivaNelMessaggio() {
        status = 401;
        reply = "{\"error\":{\"message\":\"chiave non valida: " + fakeKey + "\"}}";
        ExecutionException e = assertThrows(ExecutionException.class,
                () -> anthropic(null).send(new AiPrompt("s", "u", 10)).get(10, TimeUnit.SECONDS));
        AiException ai = assertInstanceOf(AiException.class, e.getCause());
        assertEquals("Il provider ha risposto HTTP 401: chiave non valida: ***", ai.getMessage());
        assertFalse(assertInstanceOf(ExplainedAiException.class, ai).explanation().args().toString()
                .contains(fakeKey));
    }

    @Test
    void unaChiaveNonValidaPerUnIntestazioneNonSiRipete() {
        // Il JDK, per un valore non ammesso, nomina l'intestazione intera.
        String broken = fakeKey + "\n";
        AnthropicProvider provider = new AnthropicProvider(HttpClient.newHttpClient(), URI.create(base() + "/v1"),
                "m", Secret.of(broken), null);
        ExecutionException e = assertThrows(ExecutionException.class,
                () -> provider.send(new AiPrompt("s", "u", 10)).get(10, TimeUnit.SECONDS));
        for (Throwable t = e.getCause(); t != null; t = t.getCause()) {
            assertFalse(t.getMessage().contains(fakeKey), t.getMessage());
        }
        assertEquals(0, calls.get(), "non parte nessuna richiesta");
    }

    @Test
    void unIndirizzoScrittoMaleNonRipeteLaPassword() {
        AiException e = assertThrows(AiException.class,
                () -> AiConfig.checkBaseUrl("https://utente:finta password@host/v1", false));
        assertFalse(e.getMessage().contains("finta"), e.getMessage());
        assertNull(e.getCause());
    }

    @Test
    void unaRispostaLentaScadeColTempoMassimo() {
        delayMillis = 3_000;
        ExecutionException e = assertThrows(ExecutionException.class, () -> anthropic(Duration.ofMillis(200))
                .send(new AiPrompt("s", "u", 10)).get(10, TimeUnit.SECONDS));
        AiException ai = assertInstanceOf(AiException.class, e.getCause());
        assertTrue(ai.getMessage().contains("in tempo"));
    }

    @Test
    void unaRichiestaSiAnnulla() throws Exception {
        delayMillis = 3_000;
        CompletableFuture<String> f = anthropic(null).send(new AiPrompt("s", "u", 10));
        CountDownLatch arrived = new CountDownLatch(1);
        for (int i = 0; i < 100 && calls.get() == 0; i++) {
            arrived.await(20, TimeUnit.MILLISECONDS);
        }
        assertFalse(f.isDone(), () -> "già finita: " + f.handle((r, e) -> r + " / " + e).join());
        assertTrue(f.cancel(true));
        assertTrue(f.isCancelled());
    }

    @Test
    void lElencoDeiModelliNonChiedeUnModelloScritto() throws Exception {
        for (ProviderPreset p : List.of(ProviderPreset.OLLAMA, ProviderPreset.CUSTOM)) {
            AiProviders.forCatalog(AiConfig.of(p, "", "http://localhost:1/v1"), null);
        }
        assertThrows(AiException.class, () -> AiProviders.forCatalog(AiConfig.none(), null));
    }

    @Test
    void senzaProviderOSenzaChiaveNonSiParte() {
        assertThrows(AiException.class, () -> AiProviders.create(AiConfig.none(), null));
        assertThrows(AiException.class, () -> AiProviders.create(
                new AiConfig(AiProviderKind.ANTHROPIC, "", ""), null));
        assertEquals("claude-sonnet-5-5", new AiConfig(AiProviderKind.ANTHROPIC, null, null).normalized().model());
    }
}
