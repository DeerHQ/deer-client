package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.history.QueryHistory;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.management.ObjectName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Le librerie native si caricano dalla cartella dell'app e non finiscono in
 * quella temporanea, dove il controllo delle applicazioni di Windows le blocca. Ogni prova apre la cronologia
 * in una JVM a parte: una libreria nativa si carica una volta sola per processo. Le librerie e le opzioni sono quelle
 * del pacchetto, passate da build.gradle.kts.
 */
class LibrerieNativeTest {

    private static final boolean WINDOWS = System.getProperty("os.name").startsWith("Windows");

    @TempDir
    Path dir;

    @Test
    void conLeOpzioniDelPacchettoSiCaricanoDallaCartellaDellApp() throws Exception {
        Path nativeDir = Path.of(System.getProperty("test.native.dir")).toRealPath();
        List<Path> loaded = openHistory(List.of(System.getProperty("test.native.options").split("\\|")));
        assertEquals(WINDOWS ? 2 : 1, loaded.size(), () -> "Librerie caricate: " + loaded);
        for (Path library : loaded) {
            assertEquals(nativeDir, library.toRealPath().getParent());
        }
        assertEquals(List.of(), temporaryFiles());
    }

    /** Senza le opzioni sqlite-jdbc estrae: se un giorno non lo facesse più, la prova sopra non direbbe nulla. */
    @Test
    void senzaLeOpzioniFinisconoNellaCartellaTemporanea() throws Exception {
        List<Path> loaded = openHistory(List.of());
        // Le librerie le elenca la JVM di prova mentre è aperta: all'uscita, su Linux e macOS, sqlite-jdbc
        // cancella il file estratto, e nella cartella temporanea non resta nulla da guardare.
        Path sqlite = loaded.stream().filter(l -> l.getFileName().toString().contains("sqlitejdbc")).findFirst()
                .orElseThrow(() -> new AssertionError("Librerie caricate: " + loaded));
        assertEquals(dir.resolve("tmp").toRealPath(), sqlite.getParent().toRealPath());
    }

    /** Scrive e rilegge la cronologia in una JVM nuova; restituisce le librerie native caricate. */
    private List<Path> openHistory(List<String> options) throws Exception {
        Path tmp = Files.createDirectory(dir.resolve("tmp"));
        Path output = dir.resolve("uscita.txt");
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "--enable-native-access=ALL-UNNAMED", "-Djava.io.tmpdir=" + tmp, "-Dstdout.encoding=UTF-8"));
        command.addAll(options);
        command.add(Probe.class.getName());
        command.add(dir.resolve("dati").toString());
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile());
        // Dall'ambiente, perché il classpath supera la lunghezza massima di un comando di Windows.
        builder.environment().put("CLASSPATH", System.getProperty("java.class.path"));
        Process process = builder.start();
        try {
            assertTrue(process.waitFor(60, TimeUnit.SECONDS), "La JVM di prova non è uscita");
        } finally {
            process.destroyForcibly();
        }
        String text = Files.readString(output);
        assertEquals(0, process.exitValue(), text);
        return text.lines().filter(l -> l.startsWith(Probe.LIBRARY))
                .map(l -> Path.of(l.substring(Probe.LIBRARY.length()))).distinct().toList();
    }

    private List<String> temporaryFiles() {
        try (var files = Files.walk(dir.resolve("tmp"))) {
            return files.filter(Files::isRegularFile).map(f -> f.getFileName().toString()).toList();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** Il programma della JVM a parte. */
    static final class Probe {

        static final String LIBRARY = "libreria=";

        private Probe() {}

        public static void main(String[] args) throws Exception {
            try (QueryHistory history = new QueryHistory(Path.of(args[0]))) {
                history.add("c", "prova", "SELECT 122", 1, true, null);
                if (!"SELECT 122".equals(history.recent(1, null).getFirst().sql())) {
                    throw new IllegalStateException("La cronologia non rilegge quello che ha scritto");
                }
                if (WINDOWS) {
                    Class.forName("com.sun.jna.Native"); // la Gestione credenziali
                }
                // Le librerie che il processo ha davvero in memoria, come `jcmd <pid> VM.dynlibs`.
                String libraries = (String) ManagementFactory.getPlatformMBeanServer().invoke(
                        new ObjectName("com.sun.management:type=DiagnosticCommand"), "vmDynlibs", null, null);
                libraries.lines().filter(l -> l.contains("sqlitejdbc") || l.contains("jnidispatch"))
                        .map(Probe::path).forEach(p -> System.out.println(LIBRARY + p));
            }
        }

        /** Il percorso in fondo alla riga: gli indirizzi prima sono diversi su ogni sistema, e può avere spazi. */
        private static String path(String line) {
            var m = java.util.regex.Pattern.compile("(?:^|\\s)([A-Za-z]:\\\\.*|/.*)$").matcher(line);
            return m.find() ? m.group(1).strip() : line;
        }
    }
}
