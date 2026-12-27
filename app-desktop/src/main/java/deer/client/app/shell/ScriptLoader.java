package deer.client.app.shell;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Legge la cartella degli script in background e consegna all'interfaccia
 * solo il risultato dell'ultima richiesta, in qualunque ordine finiscano. Una
 * lettura superata da una più recente si ferma.
 */
final class ScriptLoader {
    /** La lettura vera è {@link ScriptFolder#scan(Path, BooleanSupplier)}. */
    @FunctionalInterface
    interface Scanner {
        ScriptFolder.Node scan(Path root, BooleanSupplier superseded) throws IOException;
    }

    private final Executor background;
    private final Executor ui;
    private final Scanner scanner;
    /** L'ultima richiesta: la cambia solo il thread dell'interfaccia, le letture la guardano. */
    private volatile long latest;

    ScriptLoader(Executor background, Executor ui, Scanner scanner) {
        this.background = background;
        this.ui = ui;
        this.scanner = scanner;
    }

    /**
     * Chiede una lettura; si chiama dal thread dell'interfaccia e torna subito.
     * Uno dei due consumer riceve l'esito su {@code ui}, se nel frattempo non è
     * arrivata un'altra richiesta.
     */
    void load(Path root, Consumer<ScriptFolder.Node> loaded, Consumer<Exception> failed) {
        long request = latest + 1;
        latest = request;
        try {
            background.execute(() -> {
                Runnable outcome;
                try {
                    ScriptFolder.Node listing = scanner.scan(root, () -> request != latest);
                    outcome = () -> loaded.accept(listing);
                } catch (CancellationException e) {
                    return;
                } catch (IOException | RuntimeException e) {
                    outcome = () -> failed.accept(e);
                }
                Runnable deliver = outcome;
                ui.execute(() -> {
                    if (request == latest) {
                        deliver.run();
                    }
                });
            });
        } catch (RejectedExecutionException e) {
            // L'app si sta chiudendo: non c'è più niente da mostrare.
        }
    }
}
