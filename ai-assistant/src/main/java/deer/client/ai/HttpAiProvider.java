package deer.client.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.core.Explanation;
import deer.client.core.Secret;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Flow;
import java.util.function.Consumer;

/**
 * Ciò che i provider HTTP hanno in comune: un POST JSON con un tempo
 * massimo, annullabile, la risposta a pezzi (Server-Sent Events), l'elenco
 * dei modelli e la lettura degli errori. La chiave viaggia solo in
 * un'intestazione, mai nell'indirizzo, e non compare in nessun messaggio.
 */
abstract class HttpAiProvider implements AiProvider {
    /** Il tempo massimo per aprire la connessione. */
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    /** Il tempo massimo predefinito per la risposta. */
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(90);
    static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient client;
    private final Duration timeout;

    HttpAiProvider(HttpClient client, Duration timeout) {
        this.client = client;
        this.timeout = timeout == null ? REQUEST_TIMEOUT : timeout;
    }

    /** Un client HTTP con il tempo massimo di connessione. */
    static HttpClient defaultClient() {
        return HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    /** L'indirizzo a cui si manda il prompt intero. */
    abstract URI endpoint();

    /** La chiave che viaggia nelle intestazioni, o {@code null}: serve a toglierla da ciò che il servizio rimanda. */
    Secret key() {
        return null;
    }

    /** Aggiunge le intestazioni del provider, chiave compresa. */
    abstract void headers(HttpRequest.Builder request);

    /** Il corpo JSON della richiesta intera. */
    abstract ObjectNode body(AiPrompt prompt);

    /** Il testo della risposta intera, dal JSON del provider. */
    abstract String text(JsonNode response) throws AiException;

    /** L'indirizzo della conversazione a pezzi. */
    URI streamEndpoint() {
        return endpoint();
    }

    /** Il corpo JSON della richiesta della conversazione, che chiede la risposta a pezzi. */
    abstract ObjectNode chatBody(ChatRequest request) throws AiException;

    /** Legge un evento del flusso e aggiorna la risposta in costruzione. */
    abstract void decode(String event, String data, StreamState state) throws AiException;

    /** L'indirizzo dell'elenco dei modelli, se il servizio lo offre. */
    Optional<URI> modelsEndpoint() {
        return Optional.empty();
    }

    /** I modelli, dal JSON dell'elenco. */
    List<String> modelIds(JsonNode response) {
        List<String> out = new ArrayList<>();
        for (JsonNode m : response.path("data")) {
            String id = m.path("id").asText("");
            if (!id.isEmpty()) {
                out.add(id);
            }
        }
        return out;
    }

    @Override
    public CompletableFuture<String> send(AiPrompt prompt) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(endpoint())
                .timeout(timeout)
                .header("content-type", "application/json")
                .header("accept", "application/json");
        try {
            addHeaders(builder);
            builder.POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body(prompt)),
                    StandardCharsets.UTF_8));
        } catch (AiException e) {
            return CompletableFuture.failedFuture(e);
        } catch (IOException | RuntimeException e) {
            return CompletableFuture.failedFuture(new ExplainedAiException(Explanation.of(AiProblem.NOT_PREPARED,
                    e.getMessage())));
        }
        return call(builder.build(), response -> {
            JsonNode json = checked(response.statusCode(), response.body());
            String text = text(json);
            if (text == null || text.isBlank()) {
                throw new ExplainedAiException(Explanation.of(AiProblem.EMPTY_REPLY));
            }
            return text;
        });
    }

    @Override
    public CompletableFuture<List<String>> models() {
        Optional<URI> uri = modelsEndpoint();
        if (uri.isEmpty()) {
            return AiProvider.super.models();
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri.get()).timeout(timeout)
                .header("accept", "application/json").GET();
        try {
            addHeaders(builder);
        } catch (AiException e) {
            return CompletableFuture.failedFuture(e);
        }
        return call(builder.build(), response -> modelIds(checked(response.statusCode(), response.body())));
    }

    @Override
    public CompletableFuture<ChatReply> chat(ChatRequest request, Consumer<String> onText) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(streamEndpoint())
                .timeout(timeout)
                .header("content-type", "application/json")
                .header("accept", "text/event-stream");
        try {
            addHeaders(builder);
            builder.POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(chatBody(request)),
                    StandardCharsets.UTF_8));
        } catch (AiException e) {
            return CompletableFuture.failedFuture(e);
        } catch (IOException | RuntimeException e) {
            return CompletableFuture.failedFuture(new ExplainedAiException(Explanation.of(AiProblem.NOT_PREPARED,
                    e.getMessage())));
        }
        StreamState state = new StreamState(onText);
        LineSubscriber lines = new LineSubscriber(new SseParser((event, data) -> {
            if (state.error != null || state.done) {
                return;
            }
            try {
                decode(event, data, state);
            } catch (AiException | RuntimeException e) {
                state.error = e instanceof AiException ai ? ai : new ExplainedAiException(
                        Explanation.of(AiProblem.INVALID_REPLY, e.getClass().getSimpleName()));
            }
        }));
        // Una risposta d'errore non è un flusso: si legge intera, per il messaggio.
        HttpResponse.BodyHandler<String> handler = info -> info.statusCode() / 100 == 2
                ? HttpResponse.BodySubscribers.fromLineSubscriber(lines, s -> "", StandardCharsets.UTF_8, null)
                : HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8);
        CompletableFuture<HttpResponse<String>> http = client.sendAsync(builder.build(), handler);
        CompletableFuture<ChatReply> out = new CompletableFuture<>();
        http.whenComplete((response, error) -> {
            if (error != null) {
                out.completeExceptionally(new ExplainedAiException(networkProblem(error), error));
                return;
            }
            try {
                if (response.statusCode() / 100 != 2) {
                    checked(response.statusCode(), response.body());
                }
                if (state.error != null) {
                    throw state.error;
                }
                ChatReply reply = state.reply();
                if (reply.text().isBlank() && reply.toolCalls().isEmpty()) {
                    throw new ExplainedAiException(Explanation.of(AiProblem.EMPTY_REPLY));
                }
                out.complete(reply);
            } catch (AiException | RuntimeException e) {
                out.completeExceptionally(e);
            }
        });
        out.whenComplete((r, e) -> {
            if (out.isCancelled()) {
                lines.cancel();
                http.cancel(true);
            }
        });
        return out;
    }

    /** Una chiamata con la risposta letta intera, annullabile. */
    private <T> CompletableFuture<T> call(HttpRequest request, Reader<T> reader) {
        CompletableFuture<HttpResponse<String>> http = client.sendAsync(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        // Un futuro proprio, non derivato da quello del client HTTP: così annullarlo funziona sempre.
        CompletableFuture<T> out = new CompletableFuture<>();
        http.whenComplete((response, error) -> {
            if (error != null) {
                out.completeExceptionally(new ExplainedAiException(networkProblem(error), error));
                return;
            }
            try {
                out.complete(reader.read(response));
            } catch (AiException | RuntimeException e) {
                out.completeExceptionally(e);
            }
        });
        // Annullare il risultato interrompe la richiesta in corso.
        out.whenComplete((r, e) -> {
            if (out.isCancelled()) {
                http.cancel(true);
            }
        });
        return out;
    }

    @FunctionalInterface
    private interface Reader<T> {
        T read(HttpResponse<String> response) throws AiException;
    }

    /** Il JSON di una risposta, o l'errore che il provider ha mandato. */
    JsonNode checked(int status, String body) throws AiException {
        JsonNode json;
        try {
            json = JSON.readTree(body == null || body.isBlank() ? "{}" : body);
        } catch (IOException e) {
            throw new ExplainedAiException(Explanation.of(AiProblem.INVALID_REPLY_STATUS, status));
        }
        if (status / 100 != 2) {
            String detail = detail(json);
            throw new ExplainedAiException(detail.isEmpty() ? Explanation.of(AiProblem.HTTP_STATUS, status)
                    : Explanation.of(AiProblem.HTTP_STATUS_BECAUSE, status, detail));
        }
        return json;
    }

    /**
     * Il messaggio d'errore del provider, accorciato e senza la chiave: un servizio che la ripete nel suo
     * errore non la fa arrivare né all'interfaccia né al log.
     */
    String detail(JsonNode json) {
        String text = errorDetail(json);
        Secret key = key();
        if (key != null && !key.isEmpty()) {
            String value = key.reveal().strip();
            if (value.length() >= 4) {
                text = text.replace(value, "***");
            }
        }
        return shorten(text);
    }

    private void addHeaders(HttpRequest.Builder builder) throws AiException {
        try {
            headers(builder);
        } catch (IllegalArgumentException e) {
            // Il messaggio del JDK riporta il valore intero dell'intestazione, cioè la chiave: non si ripete
            // e non si tiene come causa.
            throw new ExplainedAiException(Explanation.of(AiProblem.KEY_NOT_ALLOWED));
        } catch (IllegalStateException e) {
            throw new ExplainedAiException(Explanation.of(AiProblem.NO_KEY));
        }
    }

    /** Il messaggio d'errore dentro un JSON del provider, o vuoto. */
    static String errorDetail(JsonNode json) {
        JsonNode error = json.isArray() ? json.path(0).path("error") : json.path("error");
        String detail = error.isTextual() ? error.asText() : error.path("message").asText("");
        if (detail.isEmpty()) {
            detail = json.path("message").asText("");
        }
        return detail;
    }

    /** Il JSON di un evento del flusso. */
    static JsonNode parse(String data) throws AiException {
        try {
            return JSON.readTree(data);
        } catch (IOException e) {
            throw new ExplainedAiException(Explanation.of(AiProblem.INVALID_EVENT));
        }
    }

    /** Un oggetto JSON da un testo, per gli argomenti e gli schemi; vuoto se il testo non lo è. */
    static JsonNode object(String json) {
        try {
            JsonNode n = JSON.readTree(json == null || json.isBlank() ? "{}" : json);
            return n.isObject() ? n : JSON.createObjectNode();
        } catch (IOException e) {
            return JSON.createObjectNode();
        }
    }

    private static Explanation networkProblem(Throwable error) {
        Throwable t = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        if (t instanceof java.net.http.HttpTimeoutException) {
            return Explanation.of(AiProblem.TIMEOUT);
        }
        if (t instanceof java.net.ConnectException) {
            return Explanation.of(AiProblem.UNREACHABLE);
        }
        return Explanation.of(AiProblem.NETWORK_ERROR, t.getClass().getSimpleName());
    }

    static String shorten(String s) {
        String one = s.replaceAll("\\s+", " ").strip();
        return one.length() > 300 ? one.substring(0, 299) + "…" : one;
    }

    /** La risposta in costruzione mentre arrivano gli eventi. */
    static final class StreamState {
        private final Consumer<String> onText;
        private final StringBuilder text = new StringBuilder();
        private final Map<String, ToolBuilder> tools = new LinkedHashMap<>();
        private String stopReason = "";
        private AiException error;
        private boolean done;

        StreamState(Consumer<String> onText) {
            this.onText = onText == null ? t -> {} : onText;
        }

        void text(String delta) {
            if (delta != null && !delta.isEmpty()) {
                text.append(delta);
                onText.accept(delta);
            }
        }

        /** Una chiamata di strumento, per posizione nella risposta; si crea la prima volta. */
        ToolBuilder tool(String slot) {
            return tools.computeIfAbsent(slot, k -> new ToolBuilder());
        }

        /** Le chiamate di strumenti arrivate finora. */
        int toolCount() {
            return tools.size();
        }

        void stop(String reason) {
            if (reason != null && !reason.isEmpty() && !"null".equals(reason)) {
                stopReason = reason;
            }
        }

        void done() {
            done = true;
        }

        ChatReply reply() {
            List<ChatPart.ToolCall> calls = new ArrayList<>();
            int n = 0;
            for (ToolBuilder b : tools.values()) {
                n++;
                if (!b.name.isEmpty()) {
                    calls.add(new ChatPart.ToolCall(b.id.isEmpty() ? "call-" + n : b.id, b.name, b.args.toString()));
                }
            }
            return new ChatReply(text.toString(), calls, stopReason);
        }
    }

    /** Una chiamata di strumento che arriva a pezzi. */
    static final class ToolBuilder {
        String id = "";
        String name = "";
        final StringBuilder args = new StringBuilder();
    }

    /** Passa le righe del corpo al lettore degli eventi; si ferma se la richiesta si annulla. */
    private static final class LineSubscriber implements Flow.Subscriber<String> {
        private final SseParser parser;
        private volatile Flow.Subscription subscription;
        private volatile boolean cancelled;

        LineSubscriber(SseParser parser) {
            this.parser = parser;
        }

        @Override
        public void onSubscribe(Flow.Subscription s) {
            subscription = s;
            if (cancelled) {
                s.cancel();
            } else {
                s.request(Long.MAX_VALUE);
            }
        }

        @Override
        public void onNext(String item) {
            if (!cancelled) {
                parser.line(item);
            }
        }

        @Override
        public void onError(Throwable throwable) {
            // L'errore arriva anche al futuro della risposta.
        }

        @Override
        public void onComplete() {
            parser.end();
        }

        void cancel() {
            cancelled = true;
            Flow.Subscription s = subscription;
            if (s != null) {
                s.cancel();
            }
        }
    }
}
