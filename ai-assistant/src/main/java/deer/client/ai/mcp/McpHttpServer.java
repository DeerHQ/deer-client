package deer.client.ai.mcp;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import deer.client.ai.AiProblem;
import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.core.Secret;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Il server MCP su HTTP, nel trasporto «Streamable HTTP» del protocollo:
 * {@code POST /mcp} con un messaggio JSON-RPC, risposta in JSON. Ascolta solo
 * su {@code 127.0.0.1}, vuole il token in {@code Authorization: Bearer},
 * rifiuta le richieste con un {@code Host} o un {@code Origin} che non sono
 * questo computer (contro il DNS rebinding) e i corpi oltre 1 MB.
 */
public final class McpHttpServer implements AutoCloseable {
    /** Il percorso dell'endpoint. */
    public static final String PATH = "/mcp";
    /** Il corpo più grande accettato. */
    static final int MAX_BODY = 1 << 20;
    /** Quanto si aspetta una risposta, conferma dell'utente compresa. */
    static final long ANSWER_MINUTES = 10;

    private final HttpServer server;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final McpServer mcp;
    private final byte[] token;

    private McpHttpServer(HttpServer server, McpServer mcp, byte[] token) {
        this.server = server;
        this.mcp = mcp;
        this.token = token;
    }

    /**
     * Avvia il server.
     *
     * @param port la porta, o 0 per una libera
     * @param token il token che i client devono mandare; si copia, chi lo passa lo può chiudere
     * @throws IOException se la porta non si apre
     */
    public static McpHttpServer start(McpServer mcp, int port, Secret token) throws IOException {
        if (token == null || token.isEmpty()) {
            throw new IllegalArgumentException("serve un token");
        }
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        McpHttpServer s = new McpHttpServer(server, mcp, token.reveal().getBytes(StandardCharsets.UTF_8));
        server.setExecutor(s.executor);
        server.createContext(PATH, s::exchange);
        // Il thread del server nasce da un thread demone, e lo è anche lui: non tiene aperta l'applicazione.
        Thread starter = Thread.ofPlatform().daemon().unstarted(server::start);
        starter.start();
        try {
            starter.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            server.stop(0);
            throw new ExplainedIOException(Explanation.of(AiProblem.MCP_START_INTERRUPTED), e);
        }
        return s;
    }

    /** La porta su cui ascolta. */
    public int port() {
        return server.getAddress().getPort();
    }

    /** L'indirizzo dell'endpoint. */
    public URI endpoint() {
        return URI.create("http://127.0.0.1:" + port() + PATH);
    }

    private void exchange(HttpExchange ex) throws IOException {
        try (ex) {
            if (!localHost(ex.getRequestHeaders().getFirst("Host")) || !localOrigin(ex.getRequestHeaders()
                    .getFirst("Origin"))) {
                send(ex, 403, "{\"error\":\"origine non ammessa\"}");
                return;
            }
            if (!authorized(ex.getRequestHeaders().getFirst("Authorization"))) {
                ex.getResponseHeaders().add("WWW-Authenticate", "Bearer");
                send(ex, 401, "{\"error\":\"token mancante o sbagliato\"}");
                return;
            }
            if (!ex.getRequestMethod().equals("POST")) {
                // Nessun flusso di messaggi dal server: GET non serve.
                ex.getResponseHeaders().add("Allow", "POST");
                send(ex, 405, "");
                return;
            }
            byte[] body = read(ex.getRequestBody());
            if (body == null) {
                send(ex, 413, "{\"error\":\"richiesta troppo grande\"}");
                return;
            }
            Optional<String> answer;
            try {
                answer = mcp.handle(new String(body, StandardCharsets.UTF_8)).get(ANSWER_MINUTES, TimeUnit.MINUTES);
            } catch (TimeoutException e) {
                send(ex, 504, "{\"error\":\"nessuna risposta in tempo\"}");
                return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                send(ex, 503, "");
                return;
            } catch (java.util.concurrent.ExecutionException e) {
                send(ex, 500, "{\"error\":\"errore interno\"}");
                return;
            }
            if (answer.isEmpty()) {
                send(ex, 202, "");
                return;
            }
            ex.getResponseHeaders().add("Content-Type", "application/json");
            send(ex, 200, answer.get());
        }
    }

    private boolean authorized(String header) {
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return false;
        }
        byte[] given = header.substring(7).strip().getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(given, token);
    }

    /** Vero se l'host della richiesta è questo computer. */
    static boolean localHost(String host) {
        if (host == null || host.isBlank()) {
            return false;
        }
        String h = host.strip().toLowerCase(Locale.ROOT);
        if (h.startsWith("[")) {
            int end = h.indexOf(']');
            h = end < 0 ? h : h.substring(0, end + 1);
        } else if (h.indexOf(':') >= 0) {
            h = h.substring(0, h.indexOf(':'));
        }
        return h.equals("127.0.0.1") || h.equals("localhost") || h.equals("[::1]");
    }

    /** Vero se non c'è un'origine (un client che non è un browser) o se è questo computer. */
    static boolean localOrigin(String origin) {
        if (origin == null || origin.isBlank()) {
            return true;
        }
        try {
            URI u = URI.create(origin.strip());
            return u.getHost() != null && localHost(u.getHost());
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static byte[] read(InputStream in) throws IOException {
        byte[] data = in.readNBytes(MAX_BODY + 1);
        return data.length > MAX_BODY ? null : data;
    }

    private static void send(HttpExchange ex, int status, String body) throws IOException {
        byte[] out = body.getBytes(StandardCharsets.UTF_8);
        if (status == 202 || status == 405 || out.length == 0) {
            ex.sendResponseHeaders(status, -1);
            return;
        }
        ex.sendResponseHeaders(status, out.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(out);
        }
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
        java.util.Arrays.fill(token, (byte) 0);
    }
}
