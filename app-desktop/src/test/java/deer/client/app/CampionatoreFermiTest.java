package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.CampionatoreFermi.Sample;
import deer.client.app.CampionatoreFermi.Verdict;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** L'attribuzione dei fotogrammi lunghi alle fermate per quota, su campioni scritti a mano. */
class CampionatoreFermiTest {
    private static final long MS = 1_000_000;

    /** Un campione ogni 5 ms fino a {@code until}, tranne nel vuoto; le fermate salgono alla fine del vuoto. */
    private static List<Sample> samples(int until, int gapFrom, int gapTo, int throttledInGap) {
        List<Sample> out = new ArrayList<>();
        for (int t = 0; t <= until; t += 5) {
            if (t <= gapFrom || t >= gapTo) {
                // 3 ms di processore del gruppo per ogni ms in cui non è fermo.
                int running = t <= gapFrom ? t : t - (gapTo - gapFrom);
                out.add(new Sample(t * MS, 7 + (t >= gapTo ? throttledInGap : 0), 0, running * 3000L));
            }
        }
        return out;
    }

    @Test
    void ilVuotoConUnaFermataContaComeQuota() {
        Verdict v = CampionatoreFermi.verdict(samples(300, 140, 200, 1), List.of(), 130 * MS, 205 * MS);

        assertEquals(60, v.gapMs(), 1e-9);
        assertEquals(60, v.quotaMs(), 1e-9);
        assertEquals(1, v.throttled());
        // Da 130 a 205 il gruppo ha lavorato 15 ms, a tre processori; nei 100 ms prima di 205, 40.
        assertEquals(45, v.groupMs(), 1e-9);
        assertEquals(120, v.groupBeforeMs(), 1e-9);
    }

    @Test
    void ilVuotoSenzaFermateNonEQuota() {
        Verdict v = CampionatoreFermi.verdict(samples(300, 140, 200, 0), List.of(), 130 * MS, 205 * MS);

        assertEquals(60, v.gapMs(), 1e-9);
        assertEquals(0, v.quotaMs(), 1e-9);
        assertEquals(0, v.throttled());
    }

    @Test
    void laPausaDellaMemoriaInUnVuotoConUnaFermataNonEQuota() {
        // Vuoto da 140 a 200 con una fermata; 47 ms sono di una pausa, un'altra è fuori dal vuoto.
        List<long[]> pauses = List.of(new long[] {145 * MS, 192 * MS}, new long[] {201 * MS, 204 * MS});
        Verdict v = CampionatoreFermi.verdict(samples(300, 140, 200, 1), pauses, 133 * MS, 205 * MS);

        assertEquals(60, v.gapMs(), 1e-9);
        assertEquals(13, v.quotaMs(), 1e-9);
        assertEquals(47, v.quotaGcMs(), 1e-9);
        assertEquals(1, v.throttled());
    }

    @Test
    void dellaPausaContaSoloLaParteDentroIlFotogramma() {
        List<long[]> pauses = List.of(new long[] {130 * MS, 190 * MS});
        Verdict v = CampionatoreFermi.verdict(samples(300, 140, 200, 1), pauses, 180 * MS, 240 * MS);

        assertEquals(10, v.quotaMs(), 1e-9);
        assertEquals(10, v.quotaGcMs(), 1e-9);
    }

    @Test
    void diUnVuotoContaSoloLaParteDentroIlFotogramma() {
        List<Sample> samples = samples(300, 140, 200, 1);

        assertEquals(20, CampionatoreFermi.verdict(samples, List.of(), 180 * MS, 240 * MS).quotaMs(), 1e-9);
        assertEquals(0, CampionatoreFermi.verdict(samples, List.of(), 210 * MS, 270 * MS).quotaMs(), 1e-9);
        assertEquals(0, CampionatoreFermi.verdict(samples, List.of(), 210 * MS, 270 * MS).throttled());
    }

    @Test
    void senzaContatoriNonDiceZeroFermate() {
        List<Sample> samples = List.of(new Sample(0, -1, -1, -1), new Sample(60 * MS, -1, -1, -1));
        Verdict v = CampionatoreFermi.verdict(samples, List.of(), 0, 60 * MS);

        assertEquals(60, v.gapMs(), 1e-9);
        assertEquals(0, v.quotaMs(), 1e-9);
        assertEquals(-1, v.throttled());
        assertEquals(-1, v.groupMs(), 1e-9);
    }

    @Test
    void leggeCpuStatEIlTempoDeiThread() {
        assertEquals(Map.of("usage_usec", 12L, "nr_throttled", 3L),
                CampionatoreFermi.cpuStat(List.of("usage_usec 12", "nr_throttled 3", "")));
        // Il nome può contenere spazi e parentesi: conta l'ultima chiusa.
        assertEquals(Map.entry("C2 (x) 1", 420L), CampionatoreFermi.threadStat(
                "71 (C2 (x) 1) S 1 70 70 0 -1 4194368 10 0 0 0 40 2 0 0 20 0 30 0 100 0 0"));
    }

    @Test
    void iThreadSiSommanoPerNomeEIlNuovoContaDaZero() {
        var before = Map.of(1, Map.entry("C2 Comp..hread0", 100L), 2, Map.entry("GC Thread#0", 50L));
        var after = Map.of(1, Map.entry("C2 Comp..hread0", 180L), 2, Map.entry("GC Thread#0", 50L),
                3, Map.entry("C2 Comp..hread1", 30L));

        assertEquals(Map.of("C2 Comp..hread", 110L), CampionatoreFermi.byName(before, after));
    }

    @Test
    void laPilaTieneIPassiDellApp() {
        StackTraceElement[] trace = {
            new StackTraceElement("java.util.BitSet", "set", null, 1),
            new StackTraceElement("javafx.A", "a", null, 2),
            new StackTraceElement("javafx.B", "b", null, 3),
            new StackTraceElement("javafx.C", "c", null, 4),
            new StackTraceElement("deer.client.app.features.TextResultsView", "flush", null, 5)};

        assertEquals("RUNNABLE BitSet.set:1 < A.a:2 < B.b:3 < TextResultsView.flush:5",
                CampionatoreFermi.describe(Thread.State.RUNNABLE, trace));
    }

    @Test
    @Timeout(30)
    void ilThreadSiFermaEVedeIlFotogrammaLungo() throws InterruptedException {
        CampionatoreFermi sampler = new CampionatoreFermi(Thread.currentThread());
        sampler.start();
        long start = System.nanoTime();
        sampler.frame(start);
        // Il fotogramma dura finché serve: con una durata fissa, a macchina carica non ne resta nessuna pila.
        sampler.awaitStack();
        long end = System.nanoTime();
        sampler.stop();

        Map<String, Integer> stacks = sampler.stacks(start, end);
        assertFalse(stacks.isEmpty());
        assertTrue(stacks.keySet().stream().anyMatch(s -> s.contains("CampionatoreFermiTest.")), stacks.toString());
        assertTrue(sampler.stacks(end + 1, end + 2).isEmpty());
        assertTrue(sampler.summary().startsWith("campioni="), sampler.summary());
    }
}
