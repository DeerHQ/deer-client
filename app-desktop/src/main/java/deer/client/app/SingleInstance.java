package deer.client.app;

import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Passa gli argomenti all'applicazione già aperta, con un socket locale nella cartella dei dati:
 * la apre solo il proprietario, quindi le richieste arrivano solo dallo stesso utente.
 */
final class SingleInstance {
    private static final Logger LOG = LoggerFactory.getLogger(SingleInstance.class);
    private static final String NAME = "apri.sock";
    private static final int MAX = 64 * 1024;

    private SingleInstance() {}

    /** Vero se un'applicazione aperta ha preso le righe. */
    static boolean forward(Path directory, List<String> lines) {
        try (SocketChannel channel = SocketChannel.open(UnixDomainSocketAddress.of(directory.resolve(NAME)))) {
            ByteBuffer out = StandardCharsets.UTF_8.encode(String.join("\0", lines));
            while (out.hasRemaining()) {
                channel.write(out);
            }
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    static void listen(Path directory, Consumer<List<String>> open) {
        Thread.ofPlatform().daemon().name("apri-file").start(() -> {
            Path socket = directory.resolve(NAME);
            // Se un'altra copia risponde resta lei a ricevere.
            try (SocketChannel other = SocketChannel.open(UnixDomainSocketAddress.of(socket))) {
                if (other.isConnected()) {
                    return;
                }
            } catch (IOException | RuntimeException nobody) {
                LOG.debug("Nessun'altra copia in ascolto");
            }
            try (ServerSocketChannel server = ServerSocketChannel.open(StandardProtocolFamily.UNIX)) {
                Files.deleteIfExists(socket);
                server.bind(UnixDomainSocketAddress.of(socket));
                socket.toFile().deleteOnExit();
                while (true) {
                    try (SocketChannel client = server.accept()) {
                        String text = new String(Channels.newInputStream(client).readNBytes(MAX),
                                StandardCharsets.UTF_8);
                        if (!text.isEmpty()) {
                            open.accept(List.of(text.split("\0")));
                        }
                    }
                }
            } catch (IOException | RuntimeException e) {
                LOG.warn("I file aperti dal sistema non arrivano a questa finestra: {}", e.getClass().getSimpleName());
            }
        });
    }
}
