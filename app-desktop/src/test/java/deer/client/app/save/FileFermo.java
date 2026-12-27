package deer.client.app.save;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Un file che non risponde finché non lo si sblocca: tutto ciò che si chiede
 * dopo resta in coda. Ha un limite, perché una prova che lo aspetta finisca; se
 * si libera per il limite, {@link #close} lo dice: da lì in poi i controlli
 * «con il file fermo» si sono fatti con il file libero.
 */
public final class FileFermo implements AutoCloseable {
    private static final Duration LIMIT = Duration.ofSeconds(30);

    private final CountDownLatch release = new CountDownLatch(1);
    private final Path file;
    private final Duration limit;
    private volatile boolean expired;

    /** Torna quando la scrittura ferma è cominciata: in coda, un'altra potrebbe toglierla. */
    public FileFermo(WriteBehind writes, Path file) throws InterruptedException {
        this(writes, file, LIMIT);
    }

    FileFermo(WriteBehind writes, Path file, Duration limit) throws InterruptedException {
        this.file = file;
        this.limit = limit;
        CountDownLatch started = new CountDownLatch(1);
        writes.save(file, "fermo", value -> {
            started.countDown();
            try {
                boolean released = release.await(limit.toMillis(), TimeUnit.MILLISECONDS);
                if (!released) {
                    expired = true;
                    System.out.println(expiry());
                }
                return released;
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
        });
        assertTrue(started.await(30, TimeUnit.SECONDS));
    }

    /** Sblocca il file. */
    public void sblocca() {
        release.countDown();
    }

    /** Anche se la prova cade, il file non resta fermo. Fallisce se il file si era già liberato da solo. */
    @Override
    public void close() {
        sblocca();
        if (expired) {
            throw new AssertionError(expiry());
        }
    }

    private String expiry() {
        return "il file fermo " + file.getFileName() + " si è liberato da solo dopo " + limit.toMillis()
                + " ms, prima che la prova lo sbloccasse";
    }
}
