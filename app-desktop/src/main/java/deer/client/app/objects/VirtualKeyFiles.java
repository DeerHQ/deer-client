package deer.client.app.objects;

import deer.client.analysis.keys.VirtualKeyStore;
import deer.client.app.save.FileTurns;
import deer.client.app.save.WriteBehind;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/** La lettura e la scrittura di {@code virtual-keys.json} fuori dal thread JavaFX. */
public final class VirtualKeyFiles {
    /** L'ultima scrittura che qualcuno aspetta già; solo sul thread JavaFX. */
    private static CompletableFuture<?> watched;

    private VirtualKeyFiles() {}

    /** Lo store delle chiavi virtuali: subito se è già letto, altrimenti dopo la lettura in coda. */
    public static CompletableFuture<VirtualKeyStore> loading(WriteBehind writes, Path dataDirectory) {
        return VirtualKeyStore.loaded(dataDirectory).map(CompletableFuture::completedFuture)
                .orElseGet(() -> FileTurns.submit(writes, dataDirectory.resolve(VirtualKeyStore.FILE_NAME),
                        () -> VirtualKeyStore.open(dataDirectory)));
    }

    /**
     * Scrive lo stato in memoria. Le richieste in attesa si uniscono: il file
     * riceve l'ultimo stato, e l'app alla chiusura lo aspetta.
     */
    public static CompletableFuture<?> save(WriteBehind writes, VirtualKeyStore store) {
        return writes.save(store.file(), store, s -> {
            s.save();
            return true;
        });
    }

    /**
     * Come {@link #save}, per chi mostra l'errore: la scrittura se nessuno la
     * aspetta ancora, vuoto se la richiesta si è unita a una già seguita. Così
     * un errore si mostra una volta. Sul thread JavaFX.
     */
    static Optional<CompletableFuture<?>> saveToReport(WriteBehind writes, VirtualKeyStore store) {
        CompletableFuture<?> saved = save(writes, store);
        if (saved == watched) {
            return Optional.empty();
        }
        watched = saved;
        return Optional.of(saved);
    }
}
