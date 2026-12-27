package deer.client.app.save;

import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Un file di scelte tenuto in memoria: l'avvio lo legge fuori dal
 * thread JavaFX con {@link #load}, e da lì in poi chi chiede il valore non
 * tocca il disco. Chi lo cambia lo cambia subito in memoria; il file si scrive
 * in sottofondo.
 *
 * @param <T> il contenuto del file
 */
public final class KeptFile<T> {
    private static final Logger LOG = LoggerFactory.getLogger(KeptFile.class);

    private final WriteBehind writes;
    private final JsonFileStore<T> store;
    /** {@code null} finché non si è letto né cambiato. */
    private final AtomicReference<Optional<T>> value = new AtomicReference<>();

    public KeptFile(WriteBehind writes, Path file, Class<T> type) {
        this.writes = writes;
        this.store = new JsonFileStore<>(file, type);
    }

    /** Legge il file, se non è già in memoria. Un file illeggibile vale come assente, con un avviso nel log. */
    public void load() {
        if (value.get() != null) {
            return;
        }
        Optional<T> read;
        try {
            read = store.read();
        } catch (IOException | RuntimeException e) {
            LOG.warn("{} illeggibile, uso i valori predefiniti: {}", store.file().getFileName(), e.getMessage());
            read = Optional.empty();
        }
        // Un valore scelto durante la lettura resta.
        value.compareAndSet(null, read);
    }

    /** Il valore in memoria; vuoto se il file non c'è. Prima di {@link #load} lo legge chi chiede. */
    public Optional<T> get() {
        load();
        return value.get();
    }

    /**
     * Rende questo il valore in uso, subito, e lo scrive in sottofondo.
     *
     * @return finisce quando il file è scritto, con l'errore se non si scrive
     */
    public CompletableFuture<?> set(T next) {
        value.set(Optional.of(next));
        return writes.save(store.file(), next, v -> {
            store.write(v);
            return true;
        });
    }
}
