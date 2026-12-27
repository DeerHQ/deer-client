package deer.client.driver.live;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

/**
 * Un proxy TCP nella JVM delle prove che aggiunge un ritardo fisso, come
 * {@code scripts/latency-proxy.py}, e in più conta i viaggi.
 *
 * <p>Ogni byte arriva {@code rtt/2} dopo in ogni verso, quindi un viaggio di
 * andata e ritorno costa {@code rtt} in più. Un <em>viaggio</em> è una
 * richiesta del client che arriva dopo una risposta del server sulla stessa
 * connessione: i pezzi che il client manda di fila, senza aspettare, contano
 * uno. Il conteggio non sa niente del protocollo, e per questo vale per ogni
 * motore. Conta anche i byte che il server manda al client: dicono se il
 * driver ha letto una pagina o tutto il risultato.
 */
final class CountingLatencyProxy implements AutoCloseable {
    private final ServerSocket server;
    private final String targetHost;
    private final int targetPort;
    private final long halfDelayNanos;
    private final AtomicLong trips = new AtomicLong();
    private final AtomicLong bytesDown = new AtomicLong();
    private final AtomicLong bytesUp = new AtomicLong();
    private volatile boolean closed;

    CountingLatencyProxy(String targetHost, int targetPort, int rttMs) throws IOException {
        this.targetHost = targetHost;
        this.targetPort = targetPort;
        this.halfDelayNanos = rttMs * 1_000_000L / 2;
        this.server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        Thread.ofVirtual().name("proxy-accetta").start(this::acceptLoop);
    }

    int port() {
        return server.getLocalPort();
    }

    /** I viaggi, i byte verso il client e verso il server contati fin qui, da tutte le connessioni. */
    record Counters(long trips, long bytesDown, long bytesUp) {
        Counters minus(Counters before) {
            return new Counters(trips - before.trips, bytesDown - before.bytesDown, bytesUp - before.bytesUp);
        }
    }

    Counters counters() {
        return new Counters(trips.get(), bytesDown.get(), bytesUp.get());
    }

    private void acceptLoop() {
        while (!closed) {
            try {
                Socket client = server.accept();
                Socket target = new Socket(targetHost, targetPort);
                client.setTcpNoDelay(true);
                target.setTcpNoDelay(true);
                Direction last = new Direction();
                pipe(client, target, true, last);
                pipe(target, client, false, last);
            } catch (IOException e) {
                if (!closed) {
                    System.err.println("proxy: " + e.getMessage());
                }
            }
        }
    }

    /** Il verso dell'ultimo pezzo visto su una connessione. */
    private static final class Direction {
        boolean lastUp;
        boolean any;
    }

    private record Chunk(long due, byte[] data) {}

    private void pipe(Socket from, Socket to, boolean up, Direction last) {
        BlockingQueue<Chunk> queue = new LinkedBlockingQueue<>();
        Thread.ofVirtual().start(() -> {
            byte[] buffer = new byte[65536];
            try (InputStream in = from.getInputStream()) {
                int n;
                while ((n = in.read(buffer)) > 0) {
                    long now = System.nanoTime();
                    synchronized (last) {
                        if (up) {
                            if (!last.any || !last.lastUp) {
                                trips.incrementAndGet();
                            }
                            bytesUp.addAndGet(n);
                        } else {
                            bytesDown.addAndGet(n);
                        }
                        last.lastUp = up;
                        last.any = true;
                    }
                    byte[] copy = new byte[n];
                    System.arraycopy(buffer, 0, copy, 0, n);
                    queue.add(new Chunk(now + halfDelayNanos, copy));
                }
            } catch (IOException e) {
                // La connessione si è chiusa.
            } finally {
                queue.add(new Chunk(0, null));
            }
        });
        Thread.ofVirtual().start(() -> {
            try (OutputStream out = to.getOutputStream()) {
                while (true) {
                    Chunk c = queue.take();
                    if (c.data() == null) {
                        break;
                    }
                    long wait;
                    while ((wait = c.due() - System.nanoTime()) > 0) {
                        LockSupport.parkNanos(wait);
                    }
                    out.write(c.data());
                    out.flush();
                }
                to.shutdownOutput();
            } catch (IOException | InterruptedException e) {
                // La connessione si è chiusa.
            } finally {
                closeQuietly(from);
                closeQuietly(to);
            }
        });
    }

    private static void closeQuietly(Socket s) {
        try {
            s.close();
        } catch (IOException e) {
            // Già chiusa.
        }
    }

    @Override
    public void close() throws IOException {
        closed = true;
        server.close();
    }
}
