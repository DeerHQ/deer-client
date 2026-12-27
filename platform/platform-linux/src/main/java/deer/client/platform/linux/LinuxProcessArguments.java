package deer.client.platform.linux;

import deer.client.platform.OperatingSystem;
import deer.client.platform.ProcessArguments;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Optional;

/**
 * Su Linux ProcessHandle.Info legge solo la prima pagina della riga di comando:
 * se è più lunga, come con tutti i jar nel classpath, non dà gli argomenti.
 */
public final class LinuxProcessArguments implements ProcessArguments {
    private static final Path COMMAND_LINE = Path.of("/proc/self/cmdline");

    @Override
    public Optional<String[]> current() {
        if (OperatingSystem.current() != OperatingSystem.LINUX) {
            return Optional.empty();
        }
        try {
            return parse(Files.readAllBytes(COMMAND_LINE), Charset.forName(System.getProperty("native.encoding")));
        } catch (IOException | RuntimeException unavailable) {
            // Senza /proc «Riavvia» resta indisponibile.
            return Optional.empty();
        }
    }

    /** @param commandLine l'eseguibile e gli argomenti, ognuno chiuso da uno zero */
    static Optional<String[]> parse(byte[] commandLine, Charset charset) {
        String[] parts = new String(commandLine, charset).split("\0", -1);
        // Il primo è l'eseguibile, e dopo l'ultimo zero non c'è niente.
        return parts.length < 3 ? Optional.empty() : Optional.of(Arrays.copyOfRange(parts, 1, parts.length - 1));
    }
}
