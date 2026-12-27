package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.platform.OperatingSystem;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Il comportamento della JVM quando l'archivio CDS dinamico non si può
 * scrivere (ADR 0030): lo prova su una JVM vera, con le stesse opzioni
 * del {@code .cfg} dei pacchetti. La cartella dell'archivio sta sotto un file
 * normale, così non si può creare nemmeno da root (i runner della CI).
 *
 * <p>Come finisce la JVM dipende dal sistema. Su Windows si interrompe con
 * {@value #WINDOWS_EXIT_CODE} e non scrive nulla; altrove esce con 1 e scrive
 * due righe sullo standard output (provato su Linux; su macOS no).
 *
 * <p>Questi test fissano un limite della JVM, non una scelta di Deer Client:
 * se una JDK futura cambia questo comportamento, falliscono e il limite
 * scritto in ADR 0030 va aggiornato o tolto.
 */
class StartupArchiveExitTest {
    /** 0xC0000409: il codice con cui la JVM si interrompe su Windows. */
    private static final int WINDOWS_EXIT_CODE = -1073740791;

    @TempDir
    Path dir;

    /** Il programma che la JVM di prova esegue: esce con il codice chiesto, o con halt. */
    public static final class Exit {
        public static void main(String[] args) {
            int code = Integer.parseInt(args[0]);
            if (args.length > 1 && args[1].equals("halt")) {
                Runtime.getRuntime().halt(code);
            }
            System.exit(code);
        }
    }

    /** Il codice d'uscita e le due uscite: le righe d'errore della JVM, dove ci sono, vanno sullo standard output. */
    private record Result(int code, String stdout, String stderr) {}

    /** Un jar con la sola classe {@link Exit}: la JVM non scrive l'archivio se il class path ha una cartella. */
    private Path jar() throws IOException {
        Path jar = dir.resolve("exit.jar");
        if (Files.exists(jar)) {
            return jar;
        }
        String entry = Exit.class.getName().replace('.', '/') + ".class";
        try (InputStream in = Exit.class.getClassLoader().getResourceAsStream(entry);
                JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry(entry));
            in.transferTo(out);
            out.closeEntry();
        }
        return jar;
    }

    private Result run(Path archive, String... args) throws IOException, InterruptedException {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        Path jar = jar();
        List<String> command = new ArrayList<>(List.of(java.toString(),
                // Le opzioni di cdsOptions() in app-desktop/build.gradle.kts.
                "-XX:+AutoCreateSharedArchive", "-XX:SharedArchiveFile=" + archive,
                "-Xshare:auto", "-Xlog:cds*=off", "-Xlog:aot*=off",
                "-cp", jar.toString(), Exit.class.getName()));
        command.addAll(List.of(args));
        ProcessBuilder builder = new ProcessBuilder(command);
        // Le opzioni dell'ambiente (JAVA_TOOL_OPTIONS, _JAVA_OPTIONS) stampano righe in più.
        builder.environment().remove("JAVA_TOOL_OPTIONS");
        builder.environment().remove("_JAVA_OPTIONS");
        builder.environment().remove("JDK_JAVA_OPTIONS");
        Path out = Files.createTempFile(dir, "stdout", ".txt");
        Path err = Files.createTempFile(dir, "stderr", ".txt");
        builder.redirectOutput(out.toFile()).redirectError(err.toFile());
        Process process = builder.start();
        assertTrue(process.waitFor(2, TimeUnit.MINUTES), "la JVM di prova non è uscita");
        return new Result(process.exitValue(), Files.readString(out, StandardCharsets.UTF_8),
                Files.readString(err, StandardCharsets.UTF_8));
    }

    /** Una JVM senza l'archivio CDS di base non scrive quello dinamico: lì non c'è nulla da provare. */
    private void assumeTheJvmWritesArchives() throws Exception {
        Path archive = dir.resolve("scrivibile/deer-client.jsa");
        Files.createDirectories(archive.getParent());
        Result result = run(archive, "0");
        assumeTrue(result.code() == 0 && Files.isRegularFile(archive),
                "questa JVM non scrive l'archivio CDS dinamico: " + result);
    }

    private Path unwritable() throws IOException {
        Path file = Files.writeString(dir.resolve("occupato"), "x");
        return file.resolve("deer-client/deer-client.jsa");
    }

    @Test
    void conLaCartellaScrivibileLaJvmEsceConIlCodiceDellApp() throws Exception {
        assumeTheJvmWritesArchives();
        Path archive = dir.resolve("altra/deer-client.jsa");
        Files.createDirectories(archive.getParent());

        Result result = run(archive, "3");

        assertEquals(3, result.code());
        assertTrue(Files.isRegularFile(archive));
        assertEquals("", result.stdout());
        assertEquals("", result.stderr());
    }

    /** La JVM non ha potuto scrivere l'archivio: codice e uscite di questo sistema, quelli esatti. */
    private static void assertTheArchiveFailure(Result result) {
        boolean windows = OperatingSystem.current() == OperatingSystem.WINDOWS;
        assertEquals(windows ? WINDOWS_EXIT_CODE : 1, result.code(), result.toString());
        List<String> lines = windows ? List.of() : List.of("Error occurred during initialization of VM",
                "Unable to use shared archive. Unrecoverable archive loading error"
                        + " (run with -Xlog:aot,cds for details): unrecoverable error");
        assertEquals(lines, result.stdout().lines().toList());
        assertEquals("", result.stderr());
    }

    @Test
    void senzaCartellaScrivibileLaJvmEsceConIlSuoCodiceAlPostoDiQuelloDellApp() throws Exception {
        assumeTheJvmWritesArchives();

        assertTheArchiveFailure(run(unwritable(), "0"));
    }

    @Test
    void ancheUnCodiceDiversoDaZeroSiPerde() throws Exception {
        assumeTheJvmWritesArchives();

        assertTheArchiveFailure(run(unwritable(), "3"));
    }

    @Test
    void nemmenoHaltSaltaLaScritturaDellArchivio() throws Exception {
        assumeTheJvmWritesArchives();

        assertTheArchiveFailure(run(unwritable(), "0", "halt"));
    }
}
