package deer.client.platform.common;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.platform.OperatingSystem;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/** Come si apre una cartella su Linux, con un finto {@code xdg-open}. */
@DisabledOnOs(OS.WINDOWS)
class CommandDesktopIntegrationTest {
    @TempDir
    Path dir;

    @Test
    void chiRestaInCorsoHaApertoEContinua() throws Exception {
        Path done = dir.resolve("chiuso");
        CommandDesktopIntegration desktop = opener("sleep 2\necho avviso >&2\necho \"$1\" > '" + done + "'\n",
                Duration.ofMillis(300));

        assertDoesNotThrow(() -> desktop.open(dir));

        assertTrue(Files.notExists(done), "l'attesa è finita prima del programma");
        long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while ((Files.notExists(done) || Files.size(done) == 0) && System.nanoTime() < end) {
            Thread.sleep(50);
        }
        assertEquals(dir.toAbsolutePath().toString(), Files.readString(done).strip());
    }

    @Test
    void chiFinisceConUnErroreLoDice() throws Exception {
        CommandDesktopIntegration desktop = opener("echo 'nessun programma' >&2\nexit 3\n", Duration.ofSeconds(20));

        IOException e = assertThrows(IOException.class, () -> desktop.open(dir));

        assertTrue(e.getMessage().contains("nessun programma"), e.getMessage());
    }

    @Test
    void chiFinisceBeneNonDiceNiente() throws Exception {
        CommandDesktopIntegration desktop = opener("exit 0\n", Duration.ofSeconds(20));

        assertDoesNotThrow(() -> desktop.open(dir));
    }

    private CommandDesktopIntegration opener(String body, Duration wait) throws IOException {
        Path script = Files.writeString(dir.resolve("apri"), "#!/bin/sh\n" + body);
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));
        return new CommandDesktopIntegration(OperatingSystem.LINUX, script.toString(), wait);
    }
}
