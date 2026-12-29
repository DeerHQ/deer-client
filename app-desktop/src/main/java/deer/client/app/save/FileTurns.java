package deer.client.app.save;

import deer.client.app.Fx;
import deer.client.app.I18n;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Le letture e le modifiche che l'utente chiede a un file, fuori dal thread
 * JavaFX: una alla volta, nell'ordine delle richieste, nella coda del
 * file in {@link WriteBehind}. Non si uniscono né si sostituiscono, quindi una
 * lettura chiesta dopo una modifica la vede. Alla chiusura dell'app si
 * aspettano i passi che possono scrivere.
 *
 * <p>Il passo si completa anche se la finestra si chiude: non deve catturarla.
 */
public final class FileTurns {
    /**
     * Un passo sul file.
     *
     * @param <T> ciò che restituisce
     */
    @FunctionalInterface
    public interface Step<T> {
        T run() throws IOException;
    }

    /** Il salvataggio di cui il passo ha bisogno non è riuscito: sul file c'è il testo di prima. */
    public static final class SaveFailed extends IOException {
        private static final long serialVersionUID = 1L;

        SaveFailed(Path file, Throwable cause) {
            super(I18n.t("editor.prepare.saveFailed", file, Fx.message(cause)), cause);
        }
    }

    private FileTurns() {}

    /** I salvataggi ancora in coda adesso, da dare a {@link #submitAfterSaves}. Non tocca il disco. */
    public static Map<Path, CompletableFuture<?>> pendingSaves(WriteBehind writes) {
        return writes.lastWrites();
    }

    /**
     * Come {@link #submit}, per chi poi esegue ciò che legge: il passo non
     * parte, con {@link SaveFailed}, se è fallito l'ultimo salvataggio in coda
     * per il file. Aspetta anche le code degli altri percorsi dello stesso file
     * (le schede salvano sul percorso scritto, che può passare da una cartella
     * collegata). Si guarda solo chi ha lo stesso nome, per non toccare file
     * estranei, che possono essere fermi.
     *
     * @param asked {@link #pendingSaves} di quando l'utente ha chiesto, se è stato prima di adesso
     */
    public static <T> CompletableFuture<T> submitAfterSaves(WriteBehind writes, Map<Path, CompletableFuture<?>> asked,
            Path file, Step<T> step) {
        Path wanted = file.toAbsolutePath().normalize();
        synchronized (writes) {
            Map<Path, CompletableFuture<?>> saves = new HashMap<>(asked);
            saves.putAll(writes.lastWrites());
            saves.keySet().removeIf(path -> !Objects.equals(path.getFileName(), wanted.getFileName()));
            // Un passo vuoto sugli altri percorsi: ciò che è in coda lì non si sposta e non si toglie più.
            saves.keySet().stream().filter(path -> !path.equals(wanted))
                    .forEach(path -> submit(writes, path, () -> null));
            return submit(writes, wanted, () -> {
                for (var save : saves.entrySet()) {
                    if (save.getKey().equals(wanted) || sameFile(save.getKey(), wanted)) {
                        // Ogni scrittura attesa è stata chiesta prima di questo passo: non si aspettano a vicenda.
                        require(save.getKey(), save.getValue());
                    }
                }
                return step.run();
            });
        }
    }

    private static void require(Path file, CompletableFuture<?> save) throws SaveFailed {
        try {
            save.join();
        } catch (CancellationException e) {
            // Tolta da chi l'aveva chiesta: non è un salvataggio fallito.
        } catch (CompletionException e) {
            throw new SaveFailed(file, e.getCause());
        }
    }

    private static boolean sameFile(Path a, Path b) {
        try {
            return Files.isSameFile(a, b);
        } catch (IOException e) {
            return false;
        }
    }

    /** Mette in coda un passo sul file; il suo errore arriva nel future. */
    public static <T> CompletableFuture<T> submit(WriteBehind writes, Path file, Step<T> step) {
        return append(writes, file, step, false);
    }

    /** Mette in coda una lettura che l'app può lasciare all'uscita. */
    public static <T> CompletableFuture<T> read(WriteBehind writes, Path file, Step<T> step) {
        return append(writes, file, step, true);
    }

    private static <T> CompletableFuture<T> append(WriteBehind writes, Path file, Step<T> step, boolean readOnly) {
        AtomicReference<T> result = new AtomicReference<>();
        return writes.append(file, step, s -> {
            result.set(s.run());
            return true;
        }, readOnly).thenApply(done -> result.get());
    }
}
