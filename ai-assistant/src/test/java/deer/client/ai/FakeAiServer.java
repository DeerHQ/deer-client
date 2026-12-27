package deer.client.ai;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/** Un server HTTP finto su questo computer, che risponde con testi scelti: nessuna API vera. */
final class FakeAiServer implements AutoCloseable {
    record Recorded(String method, URI uri, Map<String, List<String>> headers, String body) {}

    private final HttpServer server;
    final List<Recorded> requests = new CopyOnWriteArrayList<>();
    volatile int status = 200;
    volatile String contentType = "text/event-stream";
    /** I pezzi della risposta, mandati uno alla volta con una pausa. */
    volatile List<String> chunks = List.of();
    volatile long pauseMillis;

    FakeAiServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(new Recorded(exchange.getRequestMethod(), exchange.getRequestURI(),
                    Map.copyOf(exchange.getRequestHeaders()), body));
            exchange.getResponseHeaders().add("content-type", contentType);
            exchange.sendResponseHeaders(status, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                for (String c : chunks) {
                    out.write(c.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    if (pauseMillis > 0) {
                        Thread.sleep(pauseMillis);
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                // Il client ha chiuso: una richiesta annullata.
            }
        });
        server.start();
    }

    String base() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    Recorded last() {
        return requests.getLast();
    }

    /** Un evento SSE con nome. */
    static String event(String name, String data) {
        return "event: " + name + "\ndata: " + data + "\n\n";
    }

    /** Un evento SSE senza nome. */
    static String data(String data) {
        return "data: " + data + "\n\n";
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
