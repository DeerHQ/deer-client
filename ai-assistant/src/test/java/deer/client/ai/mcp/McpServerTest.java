package deer.client.ai.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.ai.mcp.McpBackend.Confirmation;
import deer.client.core.Secret;
import deer.client.sql.SqlFlavor;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Il server MCP con un'applicazione finta: regole, conferme, log e trasporti. */
class McpServerTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Un'applicazione finta: due connessioni, una protetta. */
    static final class FakeBackend implements McpBackend {
        final List<String> log = new CopyOnWriteArrayList<>();
        Object why;
        RuntimeException queryFailure;
        final List<String> asked = new CopyOnWriteArrayList<>();
        final List<String> ran = new CopyOnWriteArrayList<>();
        volatile Confirmation answer = Confirmation.ALLOWED;
        volatile boolean alwaysDev;

        @Override
        public List<Connection> connections() {
            return List.of(new Connection("dev", false, alwaysDev, SqlFlavor.STANDARD),
                    new Connection("prod", true, true, SqlFlavor.STANDARD));
        }

        @Override
        public CompletableFuture<List<String>> schemas(String connection) {
            return CompletableFuture.completedFuture(List.of("vendite"));
        }

        @Override
        public CompletableFuture<List<TableEntry>> tables(String connection, String schema) {
            return CompletableFuture.completedFuture(List.of(new TableEntry("clienti", "TABLE")));
        }

        @Override
        public CompletableFuture<String> describeTable(String connection, String schema, String table) {
            return CompletableFuture.completedFuture("TABLE " + schema + "." + table + " (id integer)");
        }

        @Override
        public CompletableFuture<Confirmation> confirm(String connection, String sql) {
            asked.add(connection + ": " + sql);
            return CompletableFuture.completedFuture(answer);
        }

        @Override
        public CompletableFuture<Rows> query(String connection, String sql, int maxRows) {
            ran.add(sql + " #" + maxRows);
            if (queryFailure != null) {
                return CompletableFuture.supplyAsync(() -> {
                    throw queryFailure;
                });
            }
            return CompletableFuture.completedFuture(new Rows(List.of("n"), List.of(java.util.Arrays.asList("1",
                    null)), false));
        }

        @Override
        public void log(String connection, String text, Duration took, boolean ok, long rows, Object error) {
            why = error;
            log.add(connection + "|" + ok + "|" + text + "|"
                    + (error instanceof deer.client.core.Explanation why ? why.message() : error));
        }
    }

    private final FakeBackend backend = new FakeBackend();
    private final McpServer server = new McpServer(backend, "1.2.3");

    private JsonNode call(String json) throws Exception {
        Optional<String> r = server.handle(json).get(5, TimeUnit.SECONDS);
        return r.isEmpty() ? null : JSON.readTree(r.get());
    }

    private JsonNode tool(String name, String args) throws Exception {
        return call("{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\",\"params\":{\"name\":\"" + name
                + "\",\"arguments\":" + args + "}}").path("result");
    }

    @Test
    void initializeEToolsListSeguonoIlProtocollo() throws Exception {
        JsonNode init = call("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":"
                + "{\"protocolVersion\":\"2025-03-26\",\"capabilities\":{},\"clientInfo\":{\"name\":\"t\"}}}");
        assertEquals("2.0", init.path("jsonrpc").asText());
        assertEquals(1, init.path("id").asInt());
        assertEquals("2025-03-26", init.path("result").path("protocolVersion").asText());
        assertEquals("deer-client", init.path("result").path("serverInfo").path("name").asText());
        assertEquals("1.2.3", init.path("result").path("serverInfo").path("version").asText());
        assertEquals(McpServer.PROTOCOL_VERSIONS.getFirst(), call("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":"
                + "\"initialize\",\"params\":{\"protocolVersion\":\"1999-01-01\"}}").path("result")
                .path("protocolVersion").asText());
        assertEquals(null, call("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}"));
        JsonNode tools = call("{\"jsonrpc\":\"2.0\",\"id\":\"x\",\"method\":\"tools/list\"}").path("result")
                .path("tools");
        assertEquals(List.of("list_connections", "list_schemas", "list_tables", "describe_table", "run_query"),
                java.util.stream.StreamSupport.stream(tools.spliterator(), false).map(t -> t.path("name").asText())
                        .toList());
        assertEquals(-32601, call("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"resources/list\"}").path("error")
                .path("code").asInt());
        assertEquals(-32700, call("{nope").path("error").path("code").asInt());
        assertEquals("{}", call("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"ping\"}").path("result").toString());
    }

    @Test
    void gliStrumentiDelCatalogoRispondonoESiScrivonoNelLog() throws Exception {
        assertEquals("[\"dev\",\"prod\"]", tool("list_connections", "{}").path("content").path(0).path("text")
                .asText());
        assertEquals("[\"vendite\"]", tool("list_schemas", "{\"connection\":\"dev\"}").path("content").path(0)
                .path("text").asText());
        assertTrue(tool("list_tables", "{\"connection\":\"dev\",\"schema\":\"vendite\"}").path("content").path(0)
                .path("text").asText().contains("clienti"));
        assertEquals("TABLE vendite.clienti (id integer)", tool("describe_table",
                "{\"connection\":\"dev\",\"schema\":\"vendite\",\"table\":\"clienti\"}").path("content").path(0)
                .path("text").asText());
        JsonNode unknown = tool("list_schemas", "{\"connection\":\"altra\"}");
        assertTrue(unknown.path("isError").asBoolean());
        assertTrue(unknown.path("content").path(0).path("text").asText().contains("sconosciuta"));
        assertEquals(5, backend.log.size(), "ogni richiesta finisce nel log: " + backend.log);
        assertTrue(backend.log.getLast().startsWith("altra|false|-- MCP list_schemas"));
    }

    @Test
    void runQueryRifiutaCioCheNonELetturaSenzaChiedere() throws Exception {
        for (String sql : List.of("delete from clienti", "select 1; drop table clienti", "update t set a = 1 where b",
                "explain analyze delete from t", "select * into copia from clienti", "with x as (delete from t "
                        + "returning *) select * from x", "select * from t for update", "call p()")) {
            JsonNode r = tool("run_query", "{\"connection\":\"dev\",\"sql\":" + JSON.writeValueAsString(sql) + "}");
            assertTrue(r.path("isError").asBoolean(), sql);
            assertTrue(r.path("content").path(0).path("text").asText().startsWith("Rifiutata"), sql);
        }
        assertTrue(backend.asked.isEmpty(), "un'istruzione rifiutata non arriva alla conferma");
        assertTrue(backend.ran.isEmpty());
        assertEquals(8, backend.log.size());
        assertTrue(backend.log.getFirst().contains("delete from clienti"));
    }

    @Test
    void unaQueryFallitaSiScriveNellaCronologiaSenzaIlNomeDellaClasse() throws Exception {
        backend.queryFailure = new IllegalStateException("tabella che non c'è");
        tool("run_query", "{\"connection\":\"dev\",\"sql\":\"select 1\"}");
        assertEquals("tabella che non c'è", backend.why);
    }

    @Test
    void runQueryChiedeConfermaEScriveNelLog() throws Exception {
        JsonNode ok = tool("run_query", "{\"connection\":\"dev\",\"sql\":\"select count(*) from clienti\","
                + "\"max_rows\":5000}");
        assertFalse(ok.path("isError").asBoolean());
        JsonNode rows = JSON.readTree(ok.path("content").path(0).path("text").asText());
        assertEquals("n", rows.path("columns").path(0).asText());
        assertTrue(rows.path("rows").path(0).path(1).isNull());
        assertEquals(List.of("dev: select count(*) from clienti"), backend.asked);
        assertEquals(List.of("select count(*) from clienti #" + McpServer.MAX_ROWS), backend.ran);
        assertTrue(backend.log.getLast().startsWith("dev|true|-- MCP\nselect count(*)"));

        backend.answer = Confirmation.DENIED;
        JsonNode no = tool("run_query", "{\"connection\":\"dev\",\"sql\":\"select 1\"}");
        assertTrue(no.path("isError").asBoolean());
        assertEquals(1, backend.ran.size(), "senza consenso non si esegue");
        assertTrue(backend.log.getLast().contains("Rifiutata dall'utente"));
        assertEquals("ai.MCP_REFUSED_BY_USER", ((deer.client.core.Explanation) backend.why).key());
    }

    @Test
    void consentiSempreNonValeNegliAmbientiProtetti() throws Exception {
        backend.alwaysDev = true;
        tool("run_query", "{\"connection\":\"dev\",\"sql\":\"select 1\"}");
        assertTrue(backend.asked.isEmpty(), "con «consenti sempre» non si chiede");
        tool("run_query", "{\"connection\":\"prod\",\"sql\":\"select 1\"}");
        assertEquals(List.of("prod: select 1"), backend.asked, "in PROD si chiede sempre");
        assertEquals(2, backend.ran.size());
    }

    @Test
    void readOnlySqlAccettaSoloLetture() {
        for (String sql : List.of("select 1", "SELECT a FROM t WHERE b = 'update'", "with c as (select 1) select * "
                + "from c", "explain select * from t", "select \"into\" from t;", "  -- commento\nselect 1")) {
            assertTrue(ReadOnlySql.refusal(sql, SqlFlavor.STANDARD).isEmpty(), sql);
        }
        for (String sql : List.of("", "insert into t values (1)", "vacuum", "set role admin", "select 1; select 2",
                "pragma writable_schema = 1")) {
            assertTrue(ReadOnlySql.refusal(sql, SqlFlavor.STANDARD).isPresent(), sql);
        }
    }

    /** Testi che il lexer legge come una lettura e il motore no. */
    @Test
    void readOnlySqlRifiutaCioCheIlLexerLeggeDiversamenteDalMotore() {
        assertTrue(ReadOnlySql.refusal("SELECT E'\\'' AS a; DELETE FROM t; SELECT 'x'", SqlFlavor.POSTGRESQL)
                .isPresent());
        assertTrue(ReadOnlySql.refusal("SELECT '\\'' , 1 INTO OUTFILE '/tmp/x' -- '", SqlFlavor.MYSQL).isPresent());
        assertTrue(ReadOnlySql.refusal("SELECT 1 /*! INTO OUTFILE '/tmp/x' */", SqlFlavor.MYSQL).isPresent());
        assertTrue(ReadOnlySql.refusal("SELECT 1 --1 INTO OUTFILE '/tmp/x'", SqlFlavor.MYSQL).isPresent());
        // Un commento vero, con lo spazio, e una riga di trattini restano accettati.
        assertTrue(ReadOnlySql.refusal("SELECT 1 -- nota\n-----\nFROM t", SqlFlavor.MYSQL).isEmpty());
    }

    @Test
    void ilServerHttpVuoleTokenEHostLocale() throws Exception {
        String token = "token-finto-" + UUID.randomUUID();
        try (McpHttpServer http = McpHttpServer.start(server, 0, Secret.of(token))) {
            HttpClient client = HttpClient.newHttpClient();
            String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}";
            assertEquals(401, post(client, http.endpoint(), body, null, null).statusCode());
            assertEquals(401, post(client, http.endpoint(), body, "Bearer sbagliato", null).statusCode());
            assertEquals(403, post(client, http.endpoint(), body, "Bearer " + token, "http://esempio.invalid")
                    .statusCode());
            HttpResponse<String> ok = post(client, http.endpoint(), body, "Bearer " + token, null);
            assertEquals(200, ok.statusCode());
            assertTrue(ok.body().contains("run_query"));
            assertEquals(202, post(client, http.endpoint(), "{\"jsonrpc\":\"2.0\",\"method\":"
                    + "\"notifications/initialized\"}", "Bearer " + token, "http://localhost:3000").statusCode());
            assertEquals(405, client.send(HttpRequest.newBuilder(http.endpoint()).header("authorization",
                    "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofString()).statusCode());
            assertTrue(http.endpoint().getHost().equals("127.0.0.1"));
        }
        assertTrue(McpHttpServer.localHost("127.0.0.1:4000"));
        assertTrue(McpHttpServer.localHost("[::1]:4000"));
        assertFalse(McpHttpServer.localHost("attaccante.example:4000"));
        assertFalse(McpHttpServer.localOrigin("https://attaccante.example"));
    }

    @Test
    void ilPonteStdioPassaIMessaggiAlServerHttp() throws Exception {
        String token = "token-finto-" + UUID.randomUUID();
        try (McpHttpServer http = McpHttpServer.start(server, 0, Secret.of(token));
                Secret t = Secret.of(token)) {
            String in = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}\n"
                    + "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}\n\n"
                    + "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":"
                    + "\"list_connections\",\"arguments\":{}}}\n";
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            new McpStdioBridge(null, http.endpoint(), t).run(new ByteArrayInputStream(in.getBytes(
                    StandardCharsets.UTF_8)), new PrintStream(out, true, StandardCharsets.UTF_8),
                    new PrintStream(err, true, StandardCharsets.UTF_8));
            String[] lines = out.toString(StandardCharsets.UTF_8).strip().split("\n");
            assertEquals(2, lines.length, out.toString(StandardCharsets.UTF_8));
            assertEquals(1, JSON.readTree(lines[0]).path("id").asInt());
            assertTrue(lines[1].contains("dev"));
            assertFalse(err.toString(StandardCharsets.UTF_8).contains(token));
        }
        // Applicazione chiusa: l'agente riceve un errore JSON-RPC, non un silenzio.
        try (Secret t = Secret.of("x")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            new McpStdioBridge(null, URI.create("http://127.0.0.1:1/mcp"), t).run(new ByteArrayInputStream(
                    "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"ping\"}\n".getBytes(StandardCharsets.UTF_8)),
                    new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(new ByteArrayOutputStream(),
                            true, StandardCharsets.UTF_8));
            JsonNode e = JSON.readTree(out.toString(StandardCharsets.UTF_8));
            assertEquals(9, e.path("id").asInt());
            assertEquals(-32000, e.path("error").path("code").asInt());
        }
    }

    private static HttpResponse<String> post(HttpClient client, URI uri, String body, String auth, String origin)
            throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri).header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (auth != null) {
            b.header("authorization", auth);
        }
        if (origin != null) {
            b.header("origin", origin);
        }
        return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** Le funzioni con effetti dentro un SELECT. */
    @Test
    void readOnlySqlRifiutaLeFunzioniConEffetti() {
        for (String sql : List.of("SELECT pg_terminate_backend(pid) FROM pg_stat_activity", "select nextval('s')",
                "SELECT dblink_exec('c', 'drop table t')", "SELECT pg_read_file('/etc/passwd')",
                "SELECT lo_unlink(1)", "SELECT pg_advisory_lock(1)", "SELECT * FROM OPENQUERY(srv, 'x')",
                "SELECT public.setval('s', 1)")) {
            assertTrue(ReadOnlySql.refusal(sql, SqlFlavor.POSTGRESQL).isPresent(), sql);
        }
        // Un nome di colonna uguale, senza parentesi, resta una lettura.
        assertTrue(ReadOnlySql.refusal("SELECT nextval, lo_x FROM t", SqlFlavor.POSTGRESQL).isEmpty());
    }

    /** Un sì che arriva dopo il tempo non fa girare la query. */
    @Test
    void unaConfermaArrivataTardiValeComeUnNo() throws Exception {
        var answer = new CompletableFuture<Confirmation>();
        var bounded = McpServer.bounded(answer, 50, TimeUnit.MILLISECONDS);
        assertEquals(Confirmation.DENIED, bounded.get(5, TimeUnit.SECONDS));
        answer.complete(Confirmation.ALLOWED);
        assertEquals(Confirmation.DENIED, bounded.join());
        var inTime = new CompletableFuture<Confirmation>();
        var ok = McpServer.bounded(inTime, 5, TimeUnit.SECONDS);
        inTime.complete(Confirmation.ALLOWED);
        assertEquals(Confirmation.ALLOWED, ok.join());
    }
}
