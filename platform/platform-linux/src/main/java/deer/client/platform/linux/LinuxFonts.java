package deer.client.platform.linux;

import deer.client.platform.OperatingSystem;
import deer.client.platform.SystemFonts;
import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

/**
 * Le emoji su Linux. Fontconfig le affida al carattere a colori (di solito Noto Color Emoji), che JavaFX
 * non sa disegnare: al loro posto resta uno spazio vuoto. Per questo processo la configurazione di fontconfig è
 * quella del sistema, con in più Noto Emoji, a un colore, e senza i caratteri a colori.
 */
public final class LinuxFonts implements SystemFonts {
    private static final String FONT = "NotoEmoji.ttf";
    private static final String VARIABLE = "FONTCONFIG_FILE";
    private static final Path SYSTEM = Path.of("/etc/fonts/fonts.conf");

    @Override
    public boolean supports(OperatingSystem os) {
        return os == OperatingSystem.LINUX;
    }

    @Override
    public void prepare(Path cache) throws IOException {
        String chosen = System.getenv(VARIABLE);
        Path base = chosen == null || chosen.isBlank() ? SYSTEM : Path.of(chosen).toAbsolutePath();
        if (!Files.isReadable(base)) {
            // Senza la configurazione da cui partire resterebbero solo le emoji.
            return;
        }
        setEnvironment(VARIABLE, write(cache.toAbsolutePath().resolve("fonts"), base).toString());
    }

    /** Scrive il carattere e la configurazione, se non ci sono già, e dà quest'ultima. */
    static Path write(Path dir, Path base) throws IOException {
        Files.createDirectories(dir);
        try (InputStream in = LinuxFonts.class.getResourceAsStream(FONT)) {
            replace(dir.resolve(FONT), in.readAllBytes());
        }
        Path config = dir.resolve("fonts.conf");
        replace(config, configuration(dir, base).getBytes(StandardCharsets.UTF_8));
        return config;
    }

    static String configuration(Path dir, Path base) {
        return """
                <?xml version="1.0"?>
                <!DOCTYPE fontconfig SYSTEM "fonts.dtd">
                <fontconfig>
                  <include>%s</include>
                  <dir>%s</dir>
                  <selectfont><rejectfont><pattern>
                    <patelt name="color"><bool>true</bool></patelt>
                  </pattern></rejectfont></selectfont>
                </fontconfig>
                """.formatted(xml(base), xml(dir));
    }

    private static String xml(Path path) {
        return path.toString().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Un'altra finestra può leggere lo stesso file: si cambia solo se serve, e in un colpo. */
    private static void replace(Path file, byte[] content) throws IOException {
        if (Files.isRegularFile(file) && Files.size(file) == content.length
                && Arrays.equals(Files.readAllBytes(file), content)) {
            return;
        }
        Path written = Files.createTempFile(file.getParent(), "font", ".tmp");
        try {
            Files.write(written, content);
            Files.move(written, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(written);
        }
    }

    /** L'ambiente di questo processo, dove lo legge fontconfig; i programmi che Java avvia non lo ricevono. */
    @SuppressWarnings("restricted")
    private static void setEnvironment(String name, String value) throws IOException {
        Linker linker = Linker.nativeLinker();
        try (Arena arena = Arena.ofConfined()) {
            var setenv = linker.downcallHandle(linker.defaultLookup().findOrThrow("setenv"), FunctionDescriptor.of(
                    ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
            int result = (int) setenv.invokeExact(arena.allocateFrom(name), arena.allocateFrom(value), 1);
            if (result != 0) {
                throw new IOException("setenv " + name + ": " + result);
            }
        } catch (IOException | RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IOException(e);
        }
    }
}
