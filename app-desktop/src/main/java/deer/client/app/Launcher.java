package deer.client.app;

import deer.client.core.PrivateFiles;
import deer.client.platform.common.DirectoryResolver;
import java.io.IOException;
import java.nio.file.Path;
import javafx.application.Application;

/**
 * Punto d'ingresso. Non estende {@link Application}: così JavaFX parte anche
 * dal class path, come nell'applicazione creata da jpackage.
 */
public final class Launcher {
    private Launcher() {}

    public static void main(String[] args) {
        // In ogni modo d'avvio, anche la CLI: la JVM scrive l'archivio uscendo, da qualunque modo.
        // L'archivio scritto senza finestra si tiene solo finché si parte senza finestra.
        boolean headless = args.length > 0
                && (args[0].equals("--cli") || args[0].equals(deer.client.app.ai.mcp.McpLauncher.ARG));
        StartupArchive.prepare(!headless);
        if (args.length > 0 && args[0].equals("--cli")) {
            // La CLI: niente finestra, la stessa configurazione e lo stesso archivio delle credenziali.
            System.exit(deer.client.app.cli.CliMain.run(java.util.Arrays.copyOfRange(args, 1, args.length)));
            return;
        }
        if (args.length > 0 && args[0].equals(deer.client.app.ai.mcp.McpLauncher.ARG)) {
            // Il lanciatore stdio del server MCP: niente finestra, parla con l'applicazione aperta.
            System.exit(deer.client.app.ai.mcp.McpLauncher.run());
            return;
        }
        StartupTrace.mark("main");
        // La cartella dei log serve a logback prima del primo logger. È una cartella
        // dell'applicazione: si crea, o si restringe, in modo che la apra solo il proprietario.
        var dirs = DirectoryResolver.resolve();
        Path logs = dirs.logs();
        // Anche configurazione, dati e cache sono cartelle dell'applicazione, con connessioni,
        // cronologia, script e copie dei risultati: le apre solo il proprietario.
        for (Path dir : java.util.List.of(logs, dirs.config(), dirs.data(), dirs.cache())) {
            try {
                PrivateFiles.ensureDirectory(dir);
            } catch (IOException | RuntimeException e) {
                // Senza permessi da cambiare l'app funziona lo stesso: logback crea la cartella dei log.
                System.err.println("Deer Client: cartella " + dir.getFileName() + " non protetta ("
                        + e.getClass().getSimpleName() + ")");
            }
        }
        System.setProperty("deerclient.logs", logs.toString());
        // Un doppio clic con l'applicazione aperta non ne avvia una seconda.
        var start = StartArguments.parse(java.util.List.of(args), Path.of(""));
        if (!start.isEmpty() && start.unknown().isEmpty() && SingleInstance.forward(dirs.data(), start.lines())) {
            return;
        }
        // I servizi si preparano su un altro thread mentre JavaFX parte.
        EarlyContext.begin();
        deer.client.app.ui.PlatformFonts.prepare(dirs.cache());
        Application.launch(DeerClientApp.class, args);
    }
}
