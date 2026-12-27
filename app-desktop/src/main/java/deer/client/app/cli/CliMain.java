package deer.client.app.cli;

import deer.client.core.PrivateFiles;
import deer.client.platform.common.DirectoryResolver;
import deer.client.platform.common.PlatformServicesFactory;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * Il punto d'ingresso della CLI: {@code deer-client --cli ...} dal
 * lanciatore dell'applicazione, o questa classe dal class path. Nessuna
 * finestra: esce con il codice del comando.
 */
public final class CliMain {
    private CliMain() {}

    public static void main(String[] args) {
        System.exit(run(args));
    }

    /** Esegue la CLI con le cartelle e l'archivio delle credenziali del sistema. */
    public static int run(String[] args) {
        var dirs = DirectoryResolver.resolve();
        Path logs = dirs.logs();
        // Le cartelle dell'applicazione le apre solo il proprietario, come nella finestra.
        for (Path dir : java.util.List.of(logs, dirs.config(), dirs.data(), dirs.cache())) {
            try {
                PrivateFiles.ensureDirectory(dir);
            } catch (java.io.IOException | RuntimeException e) {
                // La CLI funziona lo stesso.
            }
        }
        System.setProperty("deerclient.logs", logs.toString());
        System.setProperty("java.awt.headless", "true");
        return new Cli(() -> {
            var platform = PlatformServicesFactory.create();
            return new CliContext(platform.directories(), platform.credentials(), null);
        }, System.out, System.err).run(Arrays.asList(args));
    }
}
