package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class RestartTest {
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void riavviaLaJvmConOpzioniSpaziEArgomentiVuoti(@TempDir Path dir) throws Exception {
        restarts(dir, "java.exe", "città con spazi\\");
    }

    /** Oltre 4096 caratteri Linux non dà più gli argomenti a ProcessHandle, come con tutti i jar nel classpath. */
    @Test
    @EnabledOnOs(OS.LINUX)
    void riavviaLaJvmConUnaRigaDiComandoLunga(@TempDir Path dir) throws Exception {
        restarts(dir, "java", "x".repeat(5_000));
    }

    private static void restarts(Path dir, String java, String last) throws Exception {
        Path marker = dir.resolve("secondo avvio.txt");
        ProcessBuilder builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", java).toString(),
                "--enable-native-access=ALL-UNNAMED", "-Dprova=due parole", Probe.class.getName(),
                marker.toString(), "", last);
        builder.environment().put("DEER_TEST_ULTIMO", last);
        // Il classpath della prova può superare la lunghezza massima del comando su Windows.
        builder.environment().put("CLASSPATH", System.getProperty("java.class.path"));
        Process process = builder.inheritIO().start();
        try {
            assertTrue(process.waitFor(45, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue());
            assertTrue(Files.exists(marker));
        } finally {
            process.destroyForcibly();
        }
    }

    public static final class Probe {
        public static void main(String[] args) throws Exception {
            if (!"due parole".equals(System.getProperty("prova")) || args.length != 3
                    || !args[1].isEmpty() || !args[2].equals(System.getenv("DEER_TEST_ULTIMO"))) {
                throw new AssertionError("Opzioni o argomenti alterati");
            }
            if (System.getenv("DEER_TEST_RIAVVIATO") != null) {
                Files.createFile(Path.of(args[0]));
                return;
            }
            List<String> command = Restart.current().orElseThrow();
            ProcessBuilder next = new ProcessBuilder(command).inheritIO();
            next.environment().put("DEER_TEST_RIAVVIATO", "1");
            Process child = next.start();
            try {
                if (!child.waitFor(20, TimeUnit.SECONDS) || child.exitValue() != 0) {
                    throw new AssertionError("Riavvio della JVM fallito");
                }
            } finally {
                child.destroyForcibly();
            }
        }
    }
}
