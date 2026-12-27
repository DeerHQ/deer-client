package deer.client.app;

import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

/**
 * Il driver di un database, prima di usarlo. Si cerca sul disco fuori dal
 * thread JavaFX: può essere un jar scelto dall'utente in una cartella di
 * rete. Se manca si scarica, con il consenso dell'utente.
 */
public final class DriverReady {
    private DriverReady() {}

    /** Come {@link #ensure(AppContext, DatabasePlugin, DriverSource, BooleanSupplier)}, per chi non cambia idea. */
    public static CompletableFuture<Boolean> ensure(AppContext app, DatabasePlugin plugin, DriverSource source) {
        return ensure(app, plugin, source, () -> true);
    }

    /**
     * @param wanted se il driver serve ancora: per un'apertura annullata non si chiede di scaricarlo
     * @return vero se il driver c'è, o si è scaricato adesso; subito se è già nell'applicazione
     */
    public static CompletableFuture<Boolean> ensure(AppContext app, DatabasePlugin plugin, DriverSource source,
            BooleanSupplier wanted) {
        if (source instanceof DriverSource.Bundled) {
            return CompletableFuture.completedFuture(true);
        }
        return app.inBackground(() -> app.drivers().isReady(source)).thenCompose(found -> {
            if (found || !(source instanceof DriverSource.Download download)) {
                return CompletableFuture.completedFuture(found);
            }
            return app.questions().ask(() -> wanted.getAsBoolean()
                    && DriverDownloadDialog.run(app, plugin, download.artifact()));
        });
    }
}
