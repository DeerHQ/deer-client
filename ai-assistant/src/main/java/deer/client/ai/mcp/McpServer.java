package deer.client.ai.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.ai.AiProblem;
import deer.client.ai.mcp.McpBackend.Confirmation;
import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CompletionException;

/**
 * Il protocollo MCP (Model Context Protocol), scritto qui su JSON-RPC 2.0
 * senza librerie: {@code initialize}, {@code ping}, {@code tools/list} e
 * {@code tools/call}. Gli strumenti elencano le connessioni (solo i nomi),
 * schemi e tabelle, descrivono una tabella ed eseguono una lettura.
 *
 * <p>Le regole di {@code run_query}: l'istruzione passa da
 * {@link ReadOnlySql} e chi non è una lettura è rifiutato; poi l'utente la
 * consente nell'applicazione, a meno che per quella connessione abbia
 * spuntato «consenti sempre», cosa che negli ambienti protetti non vale mai.
 * Ogni chiamata di strumento finisce nel log delle query.
 */
public final class McpServer {
    /** Le versioni del protocollo che il server parla; la prima è la preferita. */
    public static final List<String> PROTOCOL_VERSIONS = List.of("2025-06-18", "2025-03-26", "2024-11-05");
    /** Le righe al massimo di una lettura. */
    public static final int MAX_ROWS = 200;
    /** Le righe predefinite di una lettura. */
    public static final int DEFAULT_ROWS = 50;

    static final String LIST_CONNECTIONS = "list_connections";
    static final String LIST_SCHEMAS = "list_schemas";
    static final String LIST_TABLES = "list_tables";
    static final String DESCRIBE_TABLE = "describe_table";
    static final String RUN_QUERY = "run_query";
    /** Quanto si aspetta la conferma dell'utente: meno dei minuti in cui il server HTTP aspetta la risposta. */
    static final long CONFIRM_MINUTES = McpHttpServer.ANSWER_MINUTES - 1;

    private static final ObjectMapper JSON = new ObjectMapper();

    private final McpBackend backend;
    private final String version;

    /**
     * @param backend l'applicazione
     * @param version la versione del client, da dichiarare all'agente
     */
    public McpServer(McpBackend backend, String version) {
        this.backend = backend;
        this.version = version == null || version.isBlank() ? "dev" : version;
    }

    /**
     * Risponde a un messaggio JSON-RPC.
     *
     * @param message il testo del messaggio
     * @return la risposta, o vuota per una notifica o una risposta
     */
    public CompletableFuture<Optional<String>> handle(String message) {
        JsonNode request;
        try {
            request = JSON.readTree(message);
        } catch (IOException e) {
            return done(Optional.of(error(null, -32700, "JSON non valido")));
        }
        if (request == null || !request.isObject()) {
            return done(Optional.of(error(null, -32600, "Richiesta non valida")));
        }
        JsonNode id = request.get("id");
        String method = request.path("method").asText("");
        if (method.isEmpty()) {
            // Una risposta del client, o qualcosa che non è una richiesta.
            return done(id == null ? Optional.empty() : Optional.of(error(id, -32600, "Richiesta non valida")));
        }
        if (id == null || id.isNull()) {
            // Le notifiche (notifications/initialized, notifications/cancelled) non hanno risposta.
            return done(Optional.empty());
        }
        JsonNode params = request.path("params");
        return switch (method) {
            case "initialize" -> done(Optional.of(result(id, initialize(params))));
            case "ping" -> done(Optional.of(result(id, JSON.createObjectNode())));
            case "tools/list" -> done(Optional.of(result(id, toolsList())));
            case "tools/call" -> call(params).handle((r, e) -> Optional.of(result(id, e == null ? r
                    : toolError(message(e)))));
            default -> done(Optional.of(error(id, -32601, "Metodo sconosciuto: " + method)));
        };
    }

    private ObjectNode initialize(JsonNode params) {
        String asked = params.path("protocolVersion").asText("");
        ObjectNode r = JSON.createObjectNode();
        r.put("protocolVersion", PROTOCOL_VERSIONS.contains(asked) ? asked : PROTOCOL_VERSIONS.getFirst());
        r.putObject("capabilities").putObject("tools").put("listChanged", false);
        r.putObject("serverInfo").put("name", "deer-client").put("version", version);
        r.put("instructions", "Tools of Deer Client, a desktop database client. Connections are listed by name "
                + "only. run_query accepts only read-only statements (SELECT, WITH ... SELECT, EXPLAIN) and the "
                + "user must allow each query in the application unless they chose otherwise.");
        return r;
    }

    /** Gli strumenti, con gli schemi degli argomenti. */
    static ObjectNode toolsList() {
        ObjectNode r = JSON.createObjectNode();
        ArrayNode tools = r.putArray("tools");
        tool(tools, LIST_CONNECTIONS, "List the database connections configured in Deer Client (names only).",
                "{}", List.of(), true);
        tool(tools, LIST_SCHEMAS, "List the schemas (or catalogs) of a connection that are not system schemas.",
                "{\"connection\":{\"type\":\"string\"}}", List.of("connection"), true);
        tool(tools, LIST_TABLES, "List tables and views of a schema. Omit schema for databases without schemas.",
                "{\"connection\":{\"type\":\"string\"},\"schema\":{\"type\":\"string\"}}", List.of("connection"),
                true);
        tool(tools, DESCRIBE_TABLE, "Describe a table or view: columns, types, nullability and keys.",
                "{\"connection\":{\"type\":\"string\"},\"schema\":{\"type\":\"string\"},"
                        + "\"table\":{\"type\":\"string\"}}", List.of("connection", "table"), true);
        tool(tools, RUN_QUERY, "Run one read-only SQL statement (SELECT, WITH ... SELECT or EXPLAIN without "
                + "ANALYZE) and return up to max_rows rows. Anything else is refused. The user must allow the "
                + "query in Deer Client and may refuse it.", "{\"connection\":{\"type\":\"string\"},"
                        + "\"sql\":{\"type\":\"string\"},\"max_rows\":{\"type\":\"integer\",\"minimum\":1,"
                        + "\"maximum\":" + MAX_ROWS + "}}", List.of("connection", "sql"), false);
        return r;
    }

    private static void tool(ArrayNode tools, String name, String description, String properties,
            List<String> required, boolean readOnlyHint) {
        ObjectNode t = tools.addObject();
        t.put("name", name);
        t.put("description", description);
        ObjectNode schema = t.putObject("inputSchema");
        schema.put("type", "object");
        try {
            schema.set("properties", JSON.readTree(properties));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        ArrayNode req = schema.putArray("required");
        required.forEach(req::add);
        t.putObject("annotations").put("readOnlyHint", true).put("destructiveHint", false)
                .put("openWorldHint", false).put("idempotentHint", readOnlyHint);
    }

    private CompletableFuture<ObjectNode> call(JsonNode params) {
        String name = params.path("name").asText("");
        JsonNode args = params.path("arguments");
        long start = System.nanoTime();
        String connection = args.path("connection").asText("");
        String described = name + " " + (args.isMissingNode() ? "{}" : args.toString());
        CompletableFuture<ObjectNode> result;
        try {
            result = switch (name) {
                case LIST_CONNECTIONS -> {
                    ArrayNode out = JSON.createArrayNode();
                    backend.connections().forEach(c -> out.add(c.name()));
                    yield done(text(out.toString()));
                }
                case LIST_SCHEMAS -> backend.schemas(known(connection)).thenApply(list -> {
                    ArrayNode out = JSON.createArrayNode();
                    list.forEach(out::add);
                    return text(out.toString());
                });
                case LIST_TABLES -> backend.tables(known(connection), optional(args, "schema")).thenApply(list -> {
                    ArrayNode out = JSON.createArrayNode();
                    list.forEach(t -> out.addObject().put("name", t.name()).put("kind", t.kind()));
                    return text(out.toString());
                });
                case DESCRIBE_TABLE -> backend.describeTable(known(connection), optional(args, "schema"),
                        required(args, "table")).thenApply(McpServer::text);
                case RUN_QUERY -> runQuery(connection, args);
                default -> throw new ExplainedArgumentException(Explanation.of(AiProblem.MCP_UNKNOWN_TOOL, name));
            };
        } catch (IllegalArgumentException e) {
            backend.log(connection, "-- MCP " + described, took(start), false, -1, Explanation.detail(e));
            return CompletableFuture.failedFuture(e);
        }
        if (name.equals(RUN_QUERY)) {
            // run_query scrive nel log la query con il suo esito, da sé.
            return result;
        }
        return result.whenComplete((r, e) -> backend.log(connection, "-- MCP " + described, took(start),
                e == null, -1, e == null ? "" : reason(e)));
    }

    private CompletableFuture<ObjectNode> runQuery(String connectionName, JsonNode args) {
        long start = System.nanoTime();
        McpBackend.Connection c = backend.connection(connectionName).orElseThrow(
                () -> new ExplainedArgumentException(Explanation.of(AiProblem.MCP_UNKNOWN_CONNECTION, connectionName)));
        String sql = required(args, "sql");
        int max = Math.max(1, Math.min(MAX_ROWS, args.path("max_rows").asInt(DEFAULT_ROWS)));
        Optional<Explanation> refusal = ReadOnlySql.refusal(sql, c.flavor());
        if (refusal.isPresent()) {
            Explanation why = Explanation.of(AiProblem.MCP_REFUSED, refusal.get());
            backend.log(c.name(), "-- MCP\n" + sql, took(start), false, -1, why);
            // All'agente, e al suo modello, il motivo resta in italiano.
            return done(toolError(why.message()));
        }
        // Negli ambienti protetti la conferma serve sempre, anche con «consenti sempre».
        boolean ask = c.protectedEnvironment() || !c.alwaysAllowed();
        // Una risposta che arriva quando il client non aspetta più vale come un no: la query
        // non gira per nessuno. Il futuro completato non cambia più, anche se poi si consente.
        CompletableFuture<Confirmation> confirmation = ask
                ? bounded(backend.confirm(c.name(), sql), CONFIRM_MINUTES, TimeUnit.MINUTES)
                : done(Confirmation.ALLOWED);
        return confirmation.thenCompose(decision -> {
            if (decision != Confirmation.ALLOWED) {
                boolean busy = decision == Confirmation.BUSY;
                Explanation why = Explanation.of(busy ? AiProblem.MCP_CONFIRMATION_BUSY : AiProblem.MCP_REFUSED_BY_USER);
                backend.log(c.name(), "-- MCP\n" + sql, took(start), false, -1, why);
                return done(toolError(busy ? why.message() : "L'utente non ha consentito la query"));
            }
            return backend.query(c.name(), sql, max).handle((rows, e) -> {
                if (e != null) {
                    backend.log(c.name(), "-- MCP\n" + sql, took(start), false, -1, reason(e));
                    return toolError(message(e));
                }
                backend.log(c.name(), "-- MCP\n" + sql, took(start), true, rows.rows().size(), "");
                return text(rowsJson(rows));
            });
        });
    }

    /** La conferma, che diventa un no se non arriva entro il tempo dato; dopo non cambia più. */
    static CompletableFuture<Confirmation> bounded(CompletableFuture<Confirmation> answer, long amount,
            TimeUnit unit) {
        return answer.exceptionally(e -> Confirmation.DENIED)
                .completeOnTimeout(Confirmation.DENIED, amount, unit);
    }

    /** Le righe come JSON: colonne, righe e se ce n'erano altre. */
    static String rowsJson(McpBackend.Rows rows) {
        ObjectNode out = JSON.createObjectNode();
        ArrayNode cols = out.putArray("columns");
        rows.columns().forEach(cols::add);
        ArrayNode data = out.putArray("rows");
        for (List<String> r : rows.rows()) {
            ArrayNode row = data.addArray();
            r.forEach(row::add);
        }
        out.put("truncated", rows.truncated());
        return out.toString();
    }

    private String known(String connection) {
        if (backend.connection(connection).isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(AiProblem.MCP_UNKNOWN_CONNECTION, connection));
        }
        return connection;
    }

    private static String required(JsonNode args, String name) {
        String v = args.path(name).asText("");
        if (v.isBlank()) {
            throw new ExplainedArgumentException(Explanation.of(AiProblem.MCP_MISSING_ARGUMENT, name));
        }
        return v;
    }

    private static String optional(JsonNode args, String name) {
        String v = args.path(name).asText("");
        return v.isBlank() ? null : v;
    }

    private static ObjectNode text(String text) {
        ObjectNode r = JSON.createObjectNode();
        r.putArray("content").addObject().put("type", "text").put("text", text);
        r.put("isError", false);
        return r;
    }

    private static ObjectNode toolError(String message) {
        ObjectNode r = text(message);
        r.put("isError", true);
        return r;
    }

    private static String result(JsonNode id, JsonNode result) {
        ObjectNode r = JSON.createObjectNode();
        r.put("jsonrpc", "2.0");
        r.set("id", id);
        r.set("result", result);
        return r.toString();
    }

    private static String error(JsonNode id, int code, String message) {
        ObjectNode r = JSON.createObjectNode();
        r.put("jsonrpc", "2.0");
        if (id == null) {
            r.putNull("id");
        } else {
            r.set("id", id);
        }
        r.putObject("error").put("code", code).put("message", message);
        return r.toString();
    }

    private static Duration took(long start) {
        return Duration.ofNanos(System.nanoTime() - start);
    }

    /** Per la cronologia: il motivo, se l'errore ne porta uno, se no il suo testo senza gli involucri. */
    private static Object reason(Throwable e) {
        return Explanation.detail(e) instanceof Explanation why ? why : message(e);
    }

    private static String message(Throwable e) {
        Throwable t = e;
        while ((t instanceof CompletionException || t instanceof java.util.concurrent.ExecutionException)
                && t.getCause() != null) {
            t = t.getCause();
        }
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }

    private static <T> CompletableFuture<T> done(T value) {
        return CompletableFuture.completedFuture(value);
    }
}
