package deer.client.app.automation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.cli.CliArgs;
import deer.client.platform.common.DirectoryResolver;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CliCommandTest {
    @Test
    void ilJobAvviatoDaSorgentiConservaLaCartellaSceltaNellAmbiente(@TempDir Path dir) throws Exception {
        Path home = dir.resolve("Dati di prova");
        Path out = dir.resolve("comando.txt");
        ProcessBuilder builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                CliCommandTest.class.getName()).redirectOutput(out.toFile()).redirectError(ProcessBuilder.Redirect.INHERIT);
        builder.environment().put("CLASSPATH", System.getProperty("java.class.path"));
        builder.environment().put(DirectoryResolver.HOME_ENV, home.toString());
        Process process = builder.start();
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue());
            assertEquals("-Ddeerclient.home=" + home, Files.readString(out).strip());
        } finally {
            process.destroyForcibly();
        }
    }

    /** In una JVM separata scegliamo la variabile senza cambiare l'ambiente delle altre prove. */
    public static void main(String[] args) {
        CliCommand.runTask(CliArgs.TaskType.SAVED, "Copia", false).stream().filter(arg -> arg.startsWith("-Ddeerclient.home="))
                .forEach(System.out::println);
    }
}
