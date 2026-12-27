package deer.client.app;

import com.sun.management.GarbageCollectionNotificationInfo;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import javafx.scene.Scene;
import javax.management.NotificationEmitter;
import javax.management.openmbean.CompositeData;

/**
 * Dice di che cosa è fatto ogni intervallo oltre 33,4 ms tra due fotogrammi, senza cambiare le misure di
 * {@link GrigliaPrestazioniSmoke}: una riga {@code GRIGLIA-LUNGO} con la pagina a cui si era, la somma degli
 * {@code append} caduti nell'intervallo, il tempo dal battito alla fine del
 * layout, le pause della memoria sovrapposte e il resto (disegno, attesa del
 * battito, altro). Le parti si possono sovrapporre (una pausa dentro un
 * {@code append}), quindi il resto non va sotto zero.
 *
 * <p>{@code da_ms} è l'inizio dell'intervallo dall'inizio della misura, e
 * {@code cpu_ms} il tempo di processore del thread JavaFX: se è molto meno
 * dell'intervallo, il thread era fermo o aspettava, non lavorava. Sopra 50 ms il
 * fotogramma è dell'app, qualunque cosa dica {@code quota_ms}: è il criterio
 * di questa prova. {@code append_cpu_ms} e
 * {@code layout_cpu_ms} sono la parte di {@code cpu_ms} negli {@code append} e
 * dal battito alla fine del layout; il resto è altro lavoro del thread. In fondo,
 * per tutta la misura, {@code jit_ms} (compilazione, su tutti i suoi thread) e,
 * su Linux, {@code cgroup_fermate}: quante volte il gruppo del processo, o uno
 * che lo contiene, è stato fermato perché aveva finito la sua quota di
 * processore; -1 se non si legge.
 *
 * <p>Con {@code -Dgriglia.campioni=true} un {@link CampionatoreFermi} aggiunge a
 * ogni riga che cosa si è visto da un altro thread: {@code fermate} nel
 * fotogramma, {@code vuoto_ms} senza campioni, {@code quota_ms} la parte di quel
 * vuoto con una fermata per quota, tolte le pause della memoria (una stima, per
 * eccesso o per difetto: vedi {@link CampionatoreFermi.Verdict}),
 * {@code quota_gc_ms} le pause tolte, {@code gruppo_ms} e {@code gruppo100_ms} il
 * processore usato da tutto il gruppo nel fotogramma e nei 100 ms prima della sua
 * fine. Sotto, righe {@code GRIGLIA-PILA} con le pile del thread JavaFX; in
 * fondo {@code GRIGLIA-THREAD}, il processore per gruppo di thread.
 */
final class FotogrammiLunghi {
    private static final double LONG_MS = 33.4;
    /** Le pile stampate per fotogramma, e quante se il thread JavaFX ha lavorato oltre {@link #BUSY_MS}. */
    private static final int STACKS = 4;
    private static final int BUSY_STACKS = 20;
    private static final double BUSY_MS = 30;
    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
    /** Le pause viste, da quando la classe è caricata: inizio e fine in nanoTime, al millisecondo. */
    static final ConcurrentLinkedQueue<long[]> PAUSES = new ConcurrentLinkedQueue<>();

    static {
        long origin = System.nanoTime() - ManagementFactory.getRuntimeMXBean().getUptime() * 1_000_000;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            // Il lavoro concorrente non ferma i thread.
            if (gc instanceof NotificationEmitter emitter && !gc.getName().contains("Concurrent")) {
                emitter.addNotificationListener((notification, handback) -> {
                    if (GarbageCollectionNotificationInfo.GARBAGE_COLLECTION_NOTIFICATION
                            .equals(notification.getType())) {
                        var info = GarbageCollectionNotificationInfo
                                .from((CompositeData) notification.getUserData()).getGcInfo();
                        PAUSES.add(new long[] {origin + info.getStartTime() * 1_000_000,
                                origin + info.getEndTime() * 1_000_000});
                    }
                }, null, null);
            }
        }
    }

    private record Frame(long start, long end, long append, long layout, long cpu, long appendCpu, long layoutCpu,
            int page) {}

    private final Scene scene;
    private final List<Frame> frames = new ArrayList<>();
    private long last;
    private long append;
    private long appendCpu;
    private long laidOutAt;
    private long laidOutCpu;
    private long lastCpu;
    private long startedAt;
    private long startJit;
    private long startThrottled;
    /** Null se non si campiona. */
    private CampionatoreFermi sampler;
    private final Runnable laidOut = () -> {
        laidOutAt = System.nanoTime();
        laidOutCpu = cpu();
    };

    FotogrammiLunghi(Scene scene) {
        this.scene = scene;
    }

    void start() {
        startJit = jitMillis();
        startThrottled = CampionatoreFermi.throttled();
        CampionatoreFermi.describe();
        if (CampionatoreFermi.ENABLED) {
            sampler = new CampionatoreFermi(Thread.currentThread());
            sampler.start();
        }
        startedAt = System.nanoTime();
        scene.addPostLayoutPulseListener(laidOut);
    }

    /** Il processore usato finora da questo thread, in nanosecondi. */
    static long cpu() {
        return THREADS.getCurrentThreadCpuTime();
    }

    /** Un {@code append} finito, lungo {@code nanos}, con {@code cpuNanos} di processore. */
    void append(long nanos, long cpuNanos) {
        append += nanos;
        appendCpu += cpuNanos;
    }

    /** Un battito, con le pagine aggiunte finora. */
    void tick(int page) {
        long now = System.nanoTime();
        long cpu = cpu();
        if (last != 0 && (now - last) / 1e6 > LONG_MS) {
            // La fine del layout è quella del battito che apre l'intervallo.
            boolean laid = laidOutAt > last;
            frames.add(new Frame(last, now, append, laid ? laidOutAt - last : 0, cpu - lastCpu, appendCpu,
                    laid ? laidOutCpu - lastCpu : 0, page));
        }
        if (sampler != null) {
            sampler.frame(now);
        }
        last = now;
        lastCpu = cpu;
        append = 0;
        appendCpu = 0;
    }

    private static long jitMillis() {
        var jit = ManagementFactory.getCompilationMXBean();
        return jit != null && jit.isCompilationTimeMonitoringSupported() ? jit.getTotalCompilationTime() : 0;
    }

    /** Ferma e stampa. Le pause arrivano da un altro thread: chi chiama aspetta un paio di fotogrammi. */
    void stop(String prefix) {
        scene.removePostLayoutPulseListener(laidOut);
        long jit = jitMillis() - startJit;
        long nowThrottled = CampionatoreFermi.throttled();
        if (sampler != null) {
            sampler.stop();
        }
        for (Frame f : frames) {
            long gc = CampionatoreFermi.overlap(PAUSES, f.start(), f.end());
            double total = (f.end() - f.start()) / 1e6;
            System.out.printf(Locale.ROOT,
                    "GRIGLIA-LUNGO %s pagina=%d intervallo_ms=%.2f append_ms=%.2f layout_ms=%.2f gc_ms=%.2f resto_ms=%.2f"
                            + " cpu_ms=%.2f append_cpu_ms=%.2f layout_cpu_ms=%.2f da_ms=%.2f%s%n",
                    prefix, f.page(), total, f.append() / 1e6, f.layout() / 1e6, gc / 1e6,
                    Math.max(0, total - (f.append() + f.layout() + gc) / 1e6), f.cpu() / 1e6,
                    f.appendCpu() / 1e6, f.layoutCpu() / 1e6, (f.start() - startedAt) / 1e6, sampled(f));
            printStacks(prefix, f);
        }
        if (sampler != null) {
            System.out.printf(Locale.ROOT, "GRIGLIA-THREAD %s %s | %s%n", prefix, sampler.summary(),
                    sampler.threadTimes());
        }
        System.out.printf(Locale.ROOT, "GRIGLIA %s.jit_ms %d%n", prefix, jit);
        System.out.printf(Locale.ROOT, "GRIGLIA %s.cgroup_fermate %d%n", prefix,
                startThrottled < 0 || nowThrottled < 0 ? -1 : nowThrottled - startThrottled);
    }

    private String sampled(Frame f) {
        if (sampler == null) {
            return "";
        }
        var v = sampler.verdict(PAUSES, f.start(), f.end());
        return String.format(Locale.ROOT,
                " fermate=%d vuoto_ms=%.2f quota_ms=%.2f quota_gc_ms=%.2f gruppo_ms=%.2f gruppo100_ms=%.2f",
                v.throttled(), v.gapMs(), v.quotaMs(), v.quotaGcMs(), v.groupMs(), v.groupBeforeMs());
    }

    private void printStacks(String prefix, Frame f) {
        if (sampler != null) {
            int most = f.cpu() / 1e6 > BUSY_MS ? BUSY_STACKS : STACKS;
            sampler.stacks(f.start(), f.end()).entrySet().stream().limit(most).forEach(e ->
                    System.out.printf(Locale.ROOT, "GRIGLIA-PILA %s da_ms=%.2f volte=%d %s%n", prefix,
                            (f.start() - startedAt) / 1e6, e.getValue(), e.getKey()));
        }
    }
}
