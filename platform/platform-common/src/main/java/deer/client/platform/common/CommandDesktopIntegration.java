package deer.client.platform.common;

import deer.client.core.ClearSecrets;
import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.core.ProcessRunner;
import deer.client.platform.DesktopIntegration;
import deer.client.platform.OperatingSystem;
import deer.client.platform.PlatformProblem;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Apre indirizzi e file con il programma del sistema: {@code open} su macOS,
 * {@code xdg-open} su Linux, il gestore di protocollo di Windows. Gli argomenti
 * non passano mai da una shell.
 */
public final class CommandDesktopIntegration implements DesktopIntegration {
    /** Quanto si aspetta l'esito di chi apre. */
    private static final Duration WAIT = Duration.ofSeconds(20);

    private final OperatingSystem os;
    private final String linuxOpener;
    private final Duration wait;

    public CommandDesktopIntegration(OperatingSystem os) {
        this(os, "xdg-open", WAIT);
    }

    /** Con un altro programma e un'altra attesa su Linux: per i test. */
    CommandDesktopIntegration(OperatingSystem os, String linuxOpener, Duration wait) {
        this.os = os;
        this.linuxOpener = linuxOpener;
        this.wait = wait;
    }

    @Override
    public void browse(URI uri) throws IOException {
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            throw new ExplainedIOException(Explanation.of(PlatformProblem.ONLY_HTTP, scheme));
        }
        launch(uri.toString());
    }

    @Override
    public void open(Path file) throws IOException {
        launch(file.toAbsolutePath().toString());
    }

    private void launch(String target) throws IOException {
        List<String> command = switch (os) {
            // Con il percorso intero: per nome partirebbe ciò che si trova prima nel PATH
            // (su Windows, anche nella cartella corrente).
            case MACOS -> List.of(deer.client.platform.SystemPrograms.MAC_OPEN, target);
            case WINDOWS -> List.of(deer.client.platform.SystemPrograms.windows("rundll32.exe"),
                    "url.dll,FileProtocolHandler", target);
            case LINUX, OTHER -> List.of(linuxOpener, target);
        };
        ProcessRunner.Result result;
        if (os == OperatingSystem.MACOS || os == OperatingSystem.WINDOWS) {
            result = ProcessRunner.run(command, wait);
        } else {
            // xdg-open può restare in corso finché la finestra che ha aperto non si chiude: se non è finito
            // con un errore, ha aperto.
            Optional<ProcessRunner.Result> ended = ProcessRunner.launch(command, wait);
            if (ended.isEmpty()) {
                return;
            }
            result = ended.get();
        }
        if (!result.ok()) {
            // Un indirizzo può portare con sé una password: non si ripete, nemmeno quando lo ripete il comando.
            // Un percorso di file si dice com'è, anche se contiene «@» o «#».
            String shown = target.contains("://") ? ClearSecrets.hide(target) : target;
            throw new ExplainedIOException(Explanation.of(PlatformProblem.CANNOT_OPEN, shown,
                    result.stderr().strip().replace(target, shown)));
        }
    }
}
