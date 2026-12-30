package deer.client.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/**
 * Un servizio finto compatibile con OpenAI, su 127.0.0.1, per il modo «ai2»
 * di {@link UiSmoke}: elenca due modelli e risponde a pezzi (SSE). Nessuna
 * rete vera, nessuna chiave. Le risposte dipendono dal messaggio:
 * «STRUMENTI» chiede due strumenti, «LENTO» risponde piano (per «Stop»), il
 * resto riceve un blocco SQL.
 */
final class FakeAiProvider implements AutoCloseable {
    static final String SQL = "SELECT id, nome FROM clienti ORDER BY nome";
    private static final ObjectMapper JSON = new ObjectMapper();
    private final HttpServer server;
    /** La query della risposta in inglese, per il giro guidato. */
    static final String SQL_EN = "SELECT c.name, c.city,\n  SUM(o.amount) AS total\nFROM customers c\n"
            + "JOIN orders o\n  ON o.customer_id = c.id\nGROUP BY c.name, c.city\nORDER BY total DESC";
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final boolean english;

    FakeAiProvider() throws IOException {
        this(false);
    }

    /** Con {@code english} la risposta normale è in inglese, per il video del README. */
    FakeAiProvider(boolean english) throws IOException {
        this.english = english;
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "fake-ai");
            t.setDaemon(true);
            return t;
        }));
        server.createContext("/v1/models", this::models);
        server.createContext("/v1/chat/completions", this::chat);
        server.start();
    }

    /** L'indirizzo base da mettere nelle preferenze. */
    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    /** I corpi delle richieste di chat ricevute, in ordine. */
    List<String> requests() {
        return requests;
    }

    /** L'ultima richiesta ricevuta, o vuoto. */
    String last() {
        return requests.isEmpty() ? "" : requests.getLast();
    }

    private void models(HttpExchange ex) throws IOException {
        send(ex, 200, "application/json", "{\"data\":[{\"id\":\"fake-model\"},{\"id\":\"fake-vision\"}]}");
    }

    private void chat(HttpExchange ex) throws IOException {
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requests.add(body);
        JsonNode req = JSON.readTree(body);
        JsonNode messages = req.path("messages");
        JsonNode last = messages.isEmpty() ? JSON.createObjectNode() : messages.get(messages.size() - 1);
        String system = messages.size() > 0 && "system".equals(messages.get(0).path("role").asText())
                ? messages.get(0).path("content").asText() : "";
        String user = text(last);
        boolean stream = req.path("stream").asBoolean(false);
        List<String> chunks = new ArrayList<>();
        List<ObjectNode> tools = new ArrayList<>();
        long pause = 5;
        if ("tool".equals(last.path("role").asText())) {
            chunks.addAll(List.of("Con la struttura e le righe: ", "\n```sql\n", SQL, "\n```\n"));
        } else if (user.contains("STRUMENTI")) {
            tools.add(tool(0, "call_1", "describe_table", "{\"table\":\"clienti\"}"));
            tools.add(tool(1, "call_2", "sample_rows", "{\"table\":\"clienti\",\"limit\":2}"));
        } else if (user.contains("LENTO")) {
            for (int i = 0; i < 60; i++) {
                chunks.add("parola" + i + " ");
            }
            pause = 150;
        } else if (!english && user.contains("Estimated execution plan")) {
            // Una con altre colonne, una sbagliata, un indice e una buona, in quest'ordine.
            chunks.addAll(List.of("Legge tutta la tabella.\n\nSolo i nomi.\n```sql\nSELECT nome FROM clienti\n```\n",
                    "Un nome più corto.\n```sql\nSELECT id, nme FROM clienti\n```\n",
                    "Un indice sul nome.\n```sql\nCREATE INDEX i_nome ON clienti (nome);\n```\n",
                    "In ordine di nome.\n```sql\n", SQL, "\n```\n"));
        } else if (english && user.contains("nme")) {
            chunks.addAll(List.of("The column is called name:", "\n```sql\n",
                    "SELECT name, city, credit\nFROM customers\nORDER BY credit DESC", "\n```\n"));
            pause = 120;
        } else if (english) {
            pause = 170;
            chunks.addAll(List.of("Here is a query that sums the orders of each customer:", "\n```sql\n"));
            chunks.addAll(List.of(SQL_EN.splitWithDelimiters("\n", 0)));
            chunks.addAll(List.of("\n```\n", "I have not run it: check it, then insert it into the editor."));
        } else {
            chunks.addAll(List.of("Ecco la query:", "\n```sql\n", SQL, "\n```\n", "Non l'ho eseguita."));
        }
        if (!stream) {
            ObjectNode r = JSON.createObjectNode();
            ObjectNode msg = r.putArray("choices").addObject().putObject("message");
            msg.put("role", "assistant").put("content", String.join("", chunks));
            send(ex, 200, "application/json", r.toString());
            return;
        }
        ex.getResponseHeaders().set("Content-Type", "text/event-stream");
        ex.sendResponseHeaders(200, 0);
        try (OutputStream out = ex.getResponseBody()) {
            for (String c : chunks) {
                ObjectNode e = JSON.createObjectNode();
                e.putArray("choices").addObject().put("index", 0).putObject("delta").put("content", c);
                event(out, e.toString());
                sleep(pause);
            }
            for (ObjectNode t : tools) {
                ObjectNode e = JSON.createObjectNode();
                e.putArray("choices").addObject().put("index", 0).putObject("delta").putArray("tool_calls").add(t);
                event(out, e.toString());
            }
            ObjectNode end = JSON.createObjectNode();
            end.putArray("choices").addObject().put("index", 0).put("finish_reason", tools.isEmpty() ? "stop"
                    : "tool_calls").putObject("delta");
            event(out, end.toString());
            event(out, "[DONE]");
        } catch (IOException e) {
            // Il client ha fermato la risposta.
        }
    }

    private static ObjectNode tool(int index, String id, String name, String args) {
        ObjectNode t = JSON.createObjectNode();
        t.put("index", index).put("id", id).put("type", "function");
        t.putObject("function").put("name", name).put("arguments", args);
        return t;
    }

    private static String text(JsonNode message) {
        JsonNode c = message.path("content");
        if (c.isTextual()) {
            return c.asText();
        }
        StringBuilder s = new StringBuilder();
        if (c instanceof ArrayNode parts) {
            parts.forEach(p -> s.append(p.path("text").asText("")));
        }
        return s.toString();
    }

    private static void event(OutputStream out, String data) throws IOException {
        out.write(("data: " + data + "\n\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void send(HttpExchange ex, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
