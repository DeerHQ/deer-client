package deer.client.app.ai.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.AppContext;
import deer.client.core.Secret;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** L'avvio in sottofondo del server MCP. */
public final class McpServiceAvvio {
    private McpServiceAvvio() {}

    /** Mentre il token si fa aspettare, chiedere l'indirizzo e chiudere non aspettano; poi il server non si accende. */
    public static void chiudeSenzaAspettareIlToken(AppContext app, Duration limit) throws Exception {
        McpService service = McpService.of(app);
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger reads = new AtomicInteger();
        CompletableFuture<Void> start = service.restart(McpServiceAvvio::settings, () -> {
            reads.incrementAndGet();
            reading.countDown();
            try {
                release.await(limit.toSeconds(), TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return Secret.of("prova");
        });
        try {
            assertTrue(reading.await(limit.toSeconds(), TimeUnit.SECONDS));
            assertTimeoutPreemptively(limit, () -> {
                assertTrue(service.endpoint().isEmpty());
                McpService.stopAll(app);
            });
        } finally {
            release.countDown();
        }
        start.get(limit.toSeconds(), TimeUnit.SECONDS);
        service.settled().get(limit.toSeconds(), TimeUnit.SECONDS);
        assertTrue(service.endpoint().isEmpty(), "chiuso mentre si avviava");
        assertEquals(1, reads.get());
    }

    /** Il server si accende leggendo il token una volta, e chiudendo il file dell'endpoint se ne va. */
    public static void siAccendeConUnaLetturaDelToken(AppContext app, Duration limit) throws Exception {
        McpService service = McpService.of(app);
        Path endpoint = app.platform().directories().config().resolve(McpService.ENDPOINT_FILE);
        AtomicInteger reads = new AtomicInteger();
        service.restart(McpServiceAvvio::settings, () -> {
            reads.incrementAndGet();
            return Secret.of("prova");
        }).get(limit.toSeconds(), TimeUnit.SECONDS);
        try {
            assertTrue(service.endpoint().isPresent(), service.lastError());
            assertTrue(Files.exists(endpoint));
            assertEquals(1, reads.get());
        } finally {
            McpService.stopAll(app);
        }
        service.settled().get(limit.toSeconds(), TimeUnit.SECONDS);
        assertFalse(Files.exists(endpoint));
    }

    /** Se il file dell'endpoint non si scrive, il server non resta acceso di nascosto; tolto l'ostacolo si accende. */
    public static void senzaIlFileNonSiAccende(AppContext app, Duration limit) throws Exception {
        McpService service = McpService.of(app);
        Path endpoint = app.platform().directories().config().resolve(McpService.ENDPOINT_FILE);
        // Vuota: dopo il tentativo può restare senza il permesso di entrarci, ma si toglie lo stesso.
        Files.createDirectories(endpoint);
        int port;
        try (ServerSocket free = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = free.getLocalPort();
        }
        try {
            service.restart(() -> new McpSettings(true, port, null), () -> Secret.of("prova"))
                    .get(limit.toSeconds(), TimeUnit.SECONDS);
            assertTrue(service.endpoint().isEmpty(), "acceso senza il suo file");
            assertFalse(service.lastError().isBlank());
            // La porta è di nuovo libera.
            new ServerSocket(port, 1, InetAddress.getLoopbackAddress()).close();
            Files.deleteIfExists(endpoint);
            service.restart(McpServiceAvvio::settings, () -> Secret.of("prova"))
                    .get(limit.toSeconds(), TimeUnit.SECONDS);
            assertTrue(service.endpoint().isPresent(), service.lastError());
            assertEquals("", service.lastError());
        } finally {
            McpService.stopAll(app);
        }
        service.settled().get(limit.toSeconds(), TimeUnit.SECONDS);
    }

    /** Porta libera scelta dal sistema. */
    private static McpSettings settings() {
        return new McpSettings(true, 0, null);
    }
}
