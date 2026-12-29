package deer.client.app;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Chi salva la sessione di una cartella dei dati: una copia dell'app alla
 * volta. La prima tiene bloccato {@code session.lock} finché non si
 * chiude, e se muore lo libera il sistema. Le altre si aprono lo stesso, ma
 * non leggono e non scrivono la sessione: l'ultima a chiudersi metterebbe la
 * sua al posto di quella con il testo dell'altra.
 */
final class SessionLock implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(SessionLock.class);
    static final String FILE_NAME = "session.lock";

    private final FileChannel channel;
    private final boolean owner;

    private SessionLock(FileChannel channel, boolean owner) {
        this.channel = channel;
        this.owner = owner;
    }

    /** Prova a prendere la sessione della cartella; non aspetta. */
    static SessionLock take(Path dataDir) {
        FileChannel channel = null;
        try {
            Files.createDirectories(dataDir);
            channel = FileChannel.open(dataDir.resolve(FILE_NAME), StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE);
            FileLock lock = channel.tryLock();
            if (lock != null) {
                return new SessionLock(channel, true);
            }
        } catch (OverlappingFileLockException e) {
            LOG.debug("La sessione è di un'altra istanza nello stesso processo");
        } catch (IOException e) {
            // Una cartella di rete senza blocchi: non si sa se c'è un'altra copia, e la sessione si salva come sempre.
            LOG.warn("session.lock non si può bloccare: {}", e.getMessage());
            closeQuietly(channel);
            return new SessionLock(null, true);
        }
        closeQuietly(channel);
        return new SessionLock(null, false);
    }

    /** Vero se la sessione la salva questa copia. */
    boolean owner() {
        return owner;
    }

    /** Libera la sessione. Il file resta: toglierlo potrebbe togliere quello appena bloccato da un'altra copia. */
    @Override
    public void close() {
        closeQuietly(channel);
    }

    private static void closeQuietly(FileChannel channel) {
        if (channel != null) {
            try {
                channel.close();
            } catch (IOException e) {
                LOG.debug("Chiusura di session.lock: {}", e.getMessage());
            }
        }
    }
}
