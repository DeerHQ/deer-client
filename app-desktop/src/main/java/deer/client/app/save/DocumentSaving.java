package deer.client.app.save;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * I salvataggi di un documento intero (notebook, modello), fuori dal thread
 * JavaFX: il documento si legge quando il salvataggio è chiesto, il file
 * si scrive con {@link WriteBehind}. Con un file fermo c'è al più una scrittura
 * in corso e una in attesa, con il documento più recente. Il file del documento
 * cambia solo quando la scrittura riesce. Tutti i metodi si chiamano sul thread
 * dell'interfaccia.
 *
 * <p>Ciò che si passa a {@link #save} non deve tenere viva la finestra: la
 * scrittura può durare più di lei. Gli errori si dicono anche se è chiusa.
 *
 * @param <T> il documento, che non cambia più dopo essere stato consegnato
 */
public final class DocumentSaving<T> {
    /** Come si scrive il documento. */
    @FunctionalInterface
    public interface Writer<T> {
        void write(T value, Path file) throws IOException;
    }

    /** Una scrittura chiesta e non ancora applicata. */
    private static final class Request<T> {
        Path target;
        long number;
        BiConsumer<Path, T> saved;
        Consumer<Throwable> failed;
        final CompletableFuture<Boolean> done = new CompletableFuture<>();
    }

    private final WriteBehind writes;
    private final Executor ui;
    private final Writer<? super T> writer;
    private final Map<CompletableFuture<WriteBehind.Written<T>>, Request<T>> open = new LinkedHashMap<>();
    private long requests;
    /** L'ultima richiesta che ha cambiato il documento: una più vecchia non lo cambia più. */
    private long applied;

    public DocumentSaving(WriteBehind writes, Executor ui, Writer<? super T> writer) {
        this.writes = writes;
        this.ui = ui;
        this.writer = writer;
    }

    /**
     * @param saved la scrittura è riuscita: il file e il documento che vi è finito
     * @param failed la scrittura non è riuscita; chiamato una volta per scrittura
     * @return finisce sul thread dell'interfaccia: vero se il file è stato scritto
     */
    public CompletableFuture<Boolean> save(Path target, T value, BiConsumer<Path, T> saved,
            Consumer<Throwable> failed) {
        Writer<? super T> write = writer;
        CompletableFuture<WriteBehind.Written<T>> written = writes.submit(target, value, v -> {
            write.write(v, target);
            return true;
        }, this, false, (old, next) -> next);
        Request<T> request = open.get(written);
        boolean first = request == null;
        if (first) {
            request = new Request<>();
            open.put(written, request);
        }
        request.target = target;
        request.number = ++requests;
        request.saved = saved;
        request.failed = failed;
        writes.documents.add(this);
        if (first) {
            written.whenComplete((w, e) -> ui.execute(() -> apply(written)));
        }
        return request.done;
    }

    /** Dove si sta salvando: il file chiesto per ultimo, finché la scrittura non è finita. */
    public Optional<Path> pending() {
        return open.values().stream().filter(r -> r.number > applied).reduce((a, b) -> a.number > b.number ? a : b)
                .map(r -> r.target);
    }

    /** Il documento è un altro (nuovo, o aperto): le scritture in corso finiscono, ma non lo toccano. */
    public void forget() {
        applied = requests;
    }

    /** Il numero di errori già consegnati, da rileggere dopo un'attesa sul thread dell'interfaccia. */
    public static long failures(WriteBehind writes) {
        return writes.documentFailures;
    }

    /**
     * Applica subito gli esiti delle scritture già finite, di tutti i documenti:
     * prima di uscire dall'applicazione, quando il giro dell'interfaccia che li
     * porterebbe non arriverebbe più.
     *
     * @return falso se qualcuna non è riuscita
     */
    public static boolean settle(WriteBehind writes) {
        boolean ok = true;
        for (DocumentSaving<?> document : List.copyOf(writes.documents)) {
            ok &= document.settle();
        }
        return ok;
    }

    private boolean settle() {
        boolean ok = true;
        for (var written : List.copyOf(open.keySet())) {
            if (written.isDone()) {
                ok &= apply(written);
            }
        }
        return ok;
    }

    /** @return falso se la scrittura non è riuscita */
    private boolean apply(CompletableFuture<WriteBehind.Written<T>> written) {
        Request<T> request = open.remove(written);
        if (request == null) {
            // L'esito è già stato applicato da settle.
            return true;
        }
        if (open.isEmpty()) {
            writes.documents.remove(this);
        }
        T value;
        try {
            value = written.join().value();
        } catch (java.util.concurrent.CancellationException e) {
            // Un altro genere di contenuto ha preso il posto di questo nella coda del file.
            request.done.complete(false);
            return true;
        } catch (java.util.concurrent.CompletionException e) {
            writes.documentFailures++;
            request.failed.accept(e.getCause());
            request.done.complete(false);
            return false;
        }
        if (request.number > applied) {
            applied = request.number;
            request.saved.accept(request.target, value);
        }
        request.done.complete(true);
        return true;
    }
}
