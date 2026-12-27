package deer.client.app.automation;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

/**
 * Le letture e le scritture che le finestre chiedono ai loro file, fuori dal
 * thread JavaFX: una alla volta, nell'ordine in cui sono chieste. Così
 * due modifiche di seguito arrivano al file nell'ordine in cui l'utente le fa,
 * e una lettura chiesta dopo una modifica la vede.
 *
 * <p>La coda è dell'applicazione, non della finestra: un lavoro chiesto si
 * completa anche se la finestra si chiude. Per questo il lavoro non deve
 * catturare la finestra né un suo pezzo. La usa anche
 * {@link deer.client.app.save.WriteBehind}, una per file.
 */
public final class FileQueue {
    private final ExecutorService thread;

    public FileQueue(String name) {
        thread = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name(name).factory());
    }

    /** Mette in coda un lavoro; il suo errore arriva nel future, dentro una {@link CompletionException}. */
    public <T> CompletableFuture<T> submit(Callable<T> work) {
        try {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return work.call();
                } catch (RuntimeException e) {
                    throw e;
                } catch (Exception e) {
                    throw new CompletionException(e);
                }
            }, thread);
        } catch (RejectedExecutionException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    /**
     * Non accetta altro e aspetta che i lavori in coda finiscano, al massimo per
     * il tempo dato: oltre, il thread è un demone e non tiene aperta l'app.
     *
     * @return vero se sono finiti tutti
     */
    public boolean close(Duration limit) {
        thread.shutdown();
        try {
            return thread.awaitTermination(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
