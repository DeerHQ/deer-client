package deer.client.app.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.platform.OperatingSystem;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Le due uscite della CLI in un processo vero: su stdout solo i dati, avvisi
 * e log su stderr. Dentro la JVM delle prove non si vede, perché
 * l'uscita dei log la decide {@code logback.xml} all'avvio.
 */
class UsciteDellaCliTest {
    @TempDir
    Path dir;

    private record Result(int code, String stdout, String stderr) {}

    private Result run(Path home, String... args) throws Exception {
        List<String> command = new java.util.ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Duser.language=it",
                "-cp", System.getProperty("java.class.path"), CliMain.class.getName()));
        command.addAll(List.of(args));
        Path out = dir.resolve("dati");
        Path err = dir.resolve("log");
        ProcessBuilder b = new ProcessBuilder(command).redirectOutput(out.toFile()).redirectError(err.toFile());
        b.environment().put("DEER_CLIENT_HOME", home.toString());
        // Nessun archivio delle credenziali: come in un job senza sessione desktop.
        b.environment().put("DBUS_SESSION_BUS_ADDRESS", "unix:path=" + dir.resolve("nessun-bus"));
        Process p = b.start();
        assertTrue(p.waitFor(60, TimeUnit.SECONDS), "la CLI non finisce");
        return new Result(p.exitValue(), Files.readString(out, StandardCharsets.UTF_8),
                Files.readString(err, StandardCharsets.UTF_8));
    }

    @Test
    void suUnProfiloVuotoGliElenchiNonHannoRigheEGliAvvisiVannoSuStderr() throws Exception {
        for (String what : List.of("tasks", "connections")) {
            Result r = run(dir.resolve("profilo"), "list", what);
            assertEquals(0, r.code(), r.stderr());
            assertEquals("", r.stdout(), "list " + what);
            if (OperatingSystem.current() == OperatingSystem.LINUX) {
                assertTrue(r.stderr().contains("WARN"), "l'avviso sull'archivio che manca: " + r.stderr());
            }
        }
    }

    @Test
    void ancheUnFileDiLogCheNonSiApreSiDiceSuStderr() throws Exception {
        // La cartella dei log non si può creare: al suo posto c'è un file, che ferma anche root.
        Path home = Files.createDirectories(dir.resolve("rotto"));
        Files.writeString(home.resolve("logs"), "");
        Result r = run(home, "list", "tasks");
        assertEquals("", r.stdout());
        assertTrue(r.stderr().contains("deer-client.log"), r.stderr());
    }
}
