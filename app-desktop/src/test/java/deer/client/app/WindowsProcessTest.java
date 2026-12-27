package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.management.OperatingSystemMXBean;
import java.lang.management.ManagementFactory;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

/** Le letture di memoria e cambi di contesto di Windows usate dalle misure. */
class WindowsProcessTest {
    private static final long MB = 1024 * 1024;

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void laMemoriaPrivataEQuellaCheLeggeLaJvm() {
        var os = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        // Su Windows getCommittedVirtualMemorySize è la memoria privata del processo, letta dalla JVM per
        // conto suo. Le due letture non sono nello stesso istante: si tollera quello che cambia in mezzo.
        long best = Long.MAX_VALUE;
        for (int i = 0; i < 20 && best > 16 * MB; i++) {
            best = Math.min(best, Math.abs(WindowsProcess.memory().privateBytes() - os.getCommittedVirtualMemorySize()));
        }
        assertTrue(best <= 16 * MB, "differenza minima dalla JVM: " + best / MB + " MB");
        long workingSet = WindowsProcess.memory().workingSet();
        assertTrue(workingSet > 20 * MB && workingSet < os.getTotalMemorySize(), "working set: " + workingSet);
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void ogniAttesaFinitaContaUnCambioDiContesto() throws InterruptedException {
        Map<String, Long> before = WindowsProcess.contextSwitches();
        for (int i = 0; i < 50; i++) {
            Thread.sleep(2);
        }
        Map<String, Long> after = WindowsProcess.contextSwitches();
        assertTrue(after.size() >= 5, "thread letti: " + after.size());
        long most = after.entrySet().stream()
                .mapToLong(e -> e.getValue() - before.getOrDefault(e.getKey(), e.getValue())).max().orElse(0);
        assertTrue(most >= 50, "il thread della prova si è fermato 50 volte, cambi letti " + most);
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void fuoriDaWindowsIlDatoNonCe() {
        assertNull(WindowsProcess.memory());
        assertEquals(Map.of(), WindowsProcess.contextSwitches());
    }
}
