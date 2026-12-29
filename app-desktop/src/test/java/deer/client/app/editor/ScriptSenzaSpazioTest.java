package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.save.WriteBehind;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/**
 * Una scrittura che si ferma dopo i primi byte, come su un disco pieno. Il limite di dimensione dei
 * file vale solo per il processo che salva.
 */
@EnabledOnOs(OS.LINUX)
class ScriptSenzaSpazioTest {
    @TempDir
    Path dir;

    @Test
    void unaScritturaFermataAMetaLasciaLoScriptDiPrima() throws Exception {
        Path file = Files.writeString(dir.resolve("prova.sql"), "SELECT 4821;");
        Path log = Files.createTempFile("deer-senza-spazio", ".log");
        ProcessBuilder builder = new ProcessBuilder("bash", "-c", "trap '' XFSZ && ulimit -f 1 && exec \"$@\" | cat",
                "limite", Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-XX:-UsePerfData",
                Salva.class.getName(), file.toString()).redirectErrorStream(true).redirectOutput(log.toFile());
        builder.environment().put("CLASSPATH", System.getProperty("java.class.path"));
        Process child = builder.start();
        try {
            assertTrue(child.waitFor(60, TimeUnit.SECONDS), "il salvataggio non finisce");
            String output = Files.readString(log);
            assertTrue(output.contains("salvato=false") && output.contains("IOException"), output);
            assertEquals("SELECT 4821;", Files.readString(file), output);
            try (var files = Files.list(dir)) {
                assertEquals(List.of(file), files.toList(), "resta un file a metà");
            }
        } finally {
            child.destroyForcibly();
            Files.delete(log);
        }
    }

    /** Il processo con il limite. */
    static final class Salva implements ScriptSaving.View {
        public static void main(String[] args) throws Exception {
            Path file = Path.of(args[0]);
            ScriptSaving saving = new ScriptSaving(new WriteBehind(), Runnable::run, Runnable::run, new Salva(),
                    file, Files.readString(file, StandardCharsets.UTF_8));
            System.out.println("salvato=" + saving.save(file).get(30, TimeUnit.SECONDS));
        }

        @Override
        public String text() {
            return "SELECT '" + "x".repeat(4096) + "';";
        }

        @Override
        public void failed(Path target, Throwable error) {
            System.out.println(error);
        }

        @Override
        public void saved(Path file, boolean upToDate) {}

        @Override
        public void changedOutside(Path target, boolean missing, boolean news, boolean asks) {}

        @Override
        public boolean overwrite(Path target, boolean missing) {
            return false;
        }

        @Override
        public void unreadable(Path target, Throwable error, boolean news) {}

        @Override
        public void unwritten(Path target, Throwable error, boolean news) {}
    }
}
