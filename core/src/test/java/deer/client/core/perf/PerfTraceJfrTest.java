package deer.client.core.perf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Set;
import jdk.jfr.Recording;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Le allocazioni di {@link PerfTrace#mark} viste da JFR: con il
 * registro acceso, una registrazione con {@code jdk.ObjectAllocationSample} e
 * gli eventi dei TLAB non trova nessuna allocazione con {@code mark} o
 * {@code PhaseRing.add} nello stack. Come controllo, la stessa registrazione
 * trova le allocazioni di {@link PerfTrace#begin}, che ne fa una per
 * esecuzione (la descrizione): se l'analisi non vedesse nulla, il test
 * fallirebbe lì.
 */
class PerfTraceJfrTest {
    private static final int MARKS = 2_000_000;

    @TempDir
    Path dir;

    @AfterEach
    void spegni() {
        PerfTrace.setMode(PerfTrace.Mode.OFF);
        PerfTrace.reset();
    }

    @Test
    void jfr_non_vede_allocazioni_in_mark_a_registro_acceso() throws Exception {
        PerfTrace.setMode(PerfTrace.Mode.ON);
        PerfTrace.reset();
        long id = PerfTrace.begin(PerfTrace.Source.EDITOR);
        for (int i = 0; i < 200_000; i++) {
            PerfTrace.mark(id, Phase.SENT);
        }
        Phase[] phases = Phase.values();
        Path file = dir.resolve("fasi.jfr");
        try (Recording r = new Recording()) {
            r.enable("jdk.ObjectAllocationSample").with("throttle", "100000/s").withStackTrace();
            r.enable("jdk.ObjectAllocationInNewTLAB").withStackTrace();
            r.enable("jdk.ObjectAllocationOutsideTLAB").withStackTrace();
            r.start();
            for (int i = 0; i < MARKS; i++) {
                PerfTrace.mark(id, phases[i % 4 + 1]);
            }
            for (int i = 0; i < 100_000; i++) {
                PerfTrace.begin(PerfTrace.Source.EDITOR);
            }
            r.stop();
            r.dump(file);
        }
        JfrAllocations.Result result = JfrAllocations.analyze(file, Set.of(Thread.currentThread().getName()));
        assertTrue(result.count("PerfTrace.begin") > 0, "controllo: JFR deve vedere le allocazioni di begin "
                + result.byTraceFrame());
        assertEquals(0, result.count("PerfTrace.mark"), result.byTraceFrame().toString());
        assertEquals(0, result.count("PhaseRing.add"), result.byTraceFrame().toString());
    }
}
