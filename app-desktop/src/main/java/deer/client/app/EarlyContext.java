package deer.client.app;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * I servizi dell'applicazione preparati mentre JavaFX parte.
 *
 * <p>Impostazioni, connessioni, policy, plugin e sessione sono file da
 * leggere e classi da caricare: niente di tutto questo ha bisogno del thread
 * JavaFX. {@link Launcher} chiama {@link #begin()} prima di accendere
 * JavaFX, e un thread a parte costruisce {@link AppContext} mentre il
 * toolkit si avvia; {@link DeerClientApp} lo prende con {@link #take()}.
 *
 * <p>Questa classe non ha un logger: caricarla non deve far partire logback
 * sul thread che sta per accendere JavaFX.
 */
final class EarlyContext {
    private static CompletableFuture<AppContext> pending;

    private EarlyContext() {}

    /** Comincia a costruire i servizi su un thread a parte. */
    static synchronized void begin() {
        CompletableFuture<AppContext> future = new CompletableFuture<>();
        pending = future;
        // Jackson si prepara intanto su un terzo thread: il primo file JSON lo trova pronto,
        // mentre il thread dei servizi configura i log.
        Thread.ofPlatform().daemon().name("deer-avvio-json").start(deer.client.core.JsonFileStore::newMapper);
        Thread.ofPlatform().daemon().name("deer-avvio").start(() -> {
            try {
                AppContext app = new AppContext();
                app.preloadWorkspace();
                // Ciò che la finestra mostra o rispetta appena nasce, sola lettura e mascheramento compresi.
                MainWindowExtras.preload(app);
                StartupTrace.mark("contesto");
                future.complete(app);
            } catch (IOException e) {
                future.completeExceptionally(new UncheckedIOException(e));
            } catch (Throwable e) {
                future.completeExceptionally(e);
            }
        });
    }

    /**
     * I servizi: quelli cominciati con {@link #begin()}, aspettando che siano
     * pronti, o costruiti adesso se nessuno li ha cominciati.
     */
    static AppContext take() throws IOException {
        CompletableFuture<AppContext> future;
        synchronized (EarlyContext.class) {
            future = pending;
            pending = null;
        }
        if (future == null) {
            return new AppContext();
        }
        try {
            return future.join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof UncheckedIOException io) {
                throw io.getCause();
            }
            if (e.getCause() instanceof RuntimeException r) {
                throw r;
            }
            if (e.getCause() instanceof Error err) {
                throw err;
            }
            throw e;
        }
    }
}
