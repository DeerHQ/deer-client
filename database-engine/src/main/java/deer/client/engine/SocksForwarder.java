package deer.client.engine;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Un inoltro locale che attraversa un proxy (SOCKS 5 o HTTP {@code CONNECT},
 * con o senza password, vedi {@link ProxyConnector}): ascolta su
 * {@code 127.0.0.1} su una porta libera e, per ogni connessione accettata,
 * apre una connessione al server di destinazione passando dal proxy, poi
 * copia i byte nei due sensi. Serve ai driver che non sanno usare un proxy
 * da soli, e al tunnel SSH che deve attraversarne uno. Il nome della
 * destinazione lo risolve il proxy. La password del proxy resta in memoria
 * finché l'inoltro è aperto, e {@link #close()} la cancella.
 */
final class SocksForwarder implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(SocksForwarder.class);

    private final ServerSocket server;
    private final deer.client.core.ProxySettings proxy;
    private final char[] password;
    private final String targetHost;
    private final int targetPort;
    private final int connectTimeoutMs;
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    /**
     * @param connectTimeout quanto aspettare il proxy e la destinazione a ogni connessione
     */
    SocksForwarder(deer.client.core.ProxySettings proxy, char[] password, String targetHost, int targetPort,
            java.time.Duration connectTimeout) throws IOException {
        this.proxy = proxy;
        this.password = password == null ? new char[0] : password.clone();
        this.targetHost = targetHost;
        this.targetPort = targetPort;
        this.connectTimeoutMs = (int) Math.min(Integer.MAX_VALUE, Math.max(1, connectTimeout.toMillis()));
        this.server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        Thread.ofVirtual().name("socks-accept").start(this::acceptLoop);
    }

    /** La porta locale a cui collegarsi. */
    int localPort() {
        return server.getLocalPort();
    }

    boolean isOpen() {
        return !closed;
    }

    private void acceptLoop() {
        while (!closed) {
            Socket client;
            try {
                client = server.accept();
            } catch (IOException e) {
                if (!closed) {
                    LOG.warn("Inoltro attraverso il proxy interrotto: {}", e.getMessage());
                }
                return;
            }
            Thread.ofVirtual().name("socks-connect").start(() -> connect(client));
        }
    }

    private void connect(Socket client) {
        sockets.add(client);
        Socket upstream;
        try {
            upstream = ProxyConnector.connect(proxy, password, targetHost, targetPort, connectTimeoutMs);
        } catch (IOException e) {
            LOG.warn("Il proxy {}:{} non raggiunge {}:{}: {}", proxy.host(), proxy.effectivePort(), targetHost,
                    targetPort, e.getMessage());
            closeQuietly(client);
            return;
        }
        sockets.add(upstream);
        if (closed) {
            closeQuietly(upstream);
            closeQuietly(client);
            return;
        }
        Thread.ofVirtual().name("socks-up").start(() -> pipe(client, upstream));
        pipe(upstream, client);
    }

    private void pipe(Socket from, Socket to) {
        try (InputStream in = from.getInputStream(); OutputStream out = to.getOutputStream()) {
            byte[] buffer = new byte[16 * 1024];
            int n;
            while ((n = in.read(buffer)) >= 0) {
                out.write(buffer, 0, n);
                out.flush();
            }
        } catch (IOException e) {
            // Una delle due parti ha chiuso: si chiude anche l'altra.
        } finally {
            closeQuietly(from);
            closeQuietly(to);
        }
    }

    private void closeQuietly(Socket s) {
        sockets.remove(s);
        try {
            s.close();
        } catch (IOException ignored) {
            // Già chiuso.
        }
    }

    @Override
    public void close() {
        closed = true;
        java.util.Arrays.fill(password, '\0');
        try {
            server.close();
        } catch (IOException ignored) {
            // Già chiuso.
        }
        for (Socket s : Set.copyOf(sockets)) {
            closeQuietly(s);
        }
    }
}
