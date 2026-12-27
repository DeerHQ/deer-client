package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

/** Le letture di memoria e risvegli di macOS usate dalle misure. */
class MacProcessTest {
    private static final long MB = 1024 * 1024;

    @Test
    @EnabledOnOs(OS.MAC)
    void ilResidenteEQuelloDiPs() throws Exception {
        // Le due letture non sono nello stesso istante: si tollera quello che cambia in mezzo.
        long best = Long.MAX_VALUE;
        for (int i = 0; i < 10 && best > 16 * MB; i++) {
            Process ps = new ProcessBuilder("ps", "-o", "rss=", "-p", Long.toString(ProcessHandle.current().pid()))
                    .start();
            long psBytes = Long.parseLong(new String(ps.getInputStream().readAllBytes(), StandardCharsets.US_ASCII)
                    .strip()) * 1024;
            ps.waitFor();
            best = Math.min(best, Math.abs(MacProcess.usage().resident() - psBytes));
        }
        assertTrue(best <= 16 * MB, "differenza minima da ps: " + best / MB + " MB");
        MacProcess.Usage usage = MacProcess.usage();
        assertTrue(usage.footprint() > 10 * MB && usage.footprint() < 64L * 1024 * MB, "footprint: " + usage);
    }

    @Test
    @EnabledOnOs(OS.MAC)
    void leAtteseConTimerContanoRisvegli() throws InterruptedException {
        MacProcess.Usage before = MacProcess.usage();
        for (int i = 0; i < 50; i++) {
            Thread.sleep(2);
        }
        MacProcess.Usage after = MacProcess.usage();
        assertNotNull(after);
        assertTrue(after.interruptWakeups() - before.interruptWakeups() >= 1,
                "risvegli da interruzione: " + before + " → " + after);
    }

    @Test
    @DisabledOnOs(OS.MAC)
    void fuoriDaMacOsIlDatoNonCe() {
        assertNull(MacProcess.usage());
    }
}
