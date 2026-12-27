package deer.client.app.shell;

import deer.client.platform.ProcessArguments;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.ServiceLoader;

/**
 * «Riavvia»: il comando che rilancia Deer Client com'è stato lanciato.
 * Nell'applicazione installata è l'eseguibile creato da jpackage; dalla
 * riga di comando è la stessa JVM con gli stessi argomenti. Il processo
 * nuovo parte solo dopo che le finestre si sono chiuse (transazioni
 * risolte, sessione salvata).
 */
public final class Restart {
    private Restart() {}

    /**
     * Il comando per rilanciare, o vuoto se non si può sapere.
     *
     * @param appPath la proprietà {@code jpackage.app-path}, o {@code null}
     * @param command l'eseguibile del processo, se il sistema lo dice
     * @param arguments i suoi argomenti, se il sistema li dice
     */
    public static Optional<List<String>> command(String appPath, Optional<String> command,
            Optional<String[]> arguments) {
        if (appPath != null && !appPath.isBlank()) {
            return Optional.of(List.of(appPath));
        }
        if (command.isEmpty() || arguments.isEmpty()) {
            return Optional.empty();
        }
        List<String> out = new ArrayList<>();
        out.add(command.get());
        out.addAll(List.of(arguments.get()));
        return Optional.of(List.copyOf(out));
    }

    /** Il comando di questo processo. */
    public static Optional<List<String>> current() {
        ProcessHandle.Info info = ProcessHandle.current().info();
        String appPath = System.getProperty("jpackage.app-path");
        Optional<String[]> arguments = info.arguments();
        if ((appPath == null || appPath.isBlank()) && info.command().isPresent() && arguments.isEmpty()) {
            // Ogni sistema ha il suo, e fuori dal proprio risponde vuoto.
            arguments = ServiceLoader.load(ProcessArguments.class).stream()
                    .flatMap(p -> p.get().current().stream()).findFirst();
        }
        return command(appPath, info.command(), arguments);
    }

    /** Lancia il processo nuovo, che eredita l'ambiente (e quindi la cartella dei dati). */
    public static void launch(List<String> command) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command).inheritIO();
        // Il lanciatore di jpackage su Linux la lascia nell'ambiente: chi la eredita crede di essere
        // già stato rilanciato, non aggiunge gli argomenti della JVM e stampa l'uso di java.
        builder.environment().remove("_JPACKAGE_LAUNCHER");
        builder.start();
    }
}
