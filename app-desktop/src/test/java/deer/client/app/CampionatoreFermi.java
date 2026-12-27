package deer.client.app;

import com.sun.management.HotSpotDiagnosticMXBean;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;

/**
 * Dice se in un fotogramma lungo il processo era fermo per la quota di
 * processore del suo gruppo (cgroup v2) o se il thread JavaFX lavorava.
 * Un thread a parte, ogni {@link #PERIOD_MS} ms, legge i contatori del gruppo
 * e, se il fotogramma in corso è già lungo, la pila del thread JavaFX. Si
 * accende con {@code -Dgriglia.campioni=true}: consuma processore anche lui,
 * quindi va misurato anche un avvio senza.
 *
 * <p>Una fermata ferma anche questo thread. Si vede così: tra due campioni
 * passa molto più del periodo, e intanto il contatore delle fermate è salito
 * (il kernel lo alza alla ricarica della quota, prima di far ripartire i
 * thread). Un vuoto senza fermate è altro: una pausa della memoria, o il
 * processore occupato da altri. Fuori da Linux i contatori valgono -1.
 */
final class CampionatoreFermi {
    static final boolean ENABLED = Boolean.getBoolean("griglia.campioni");
    static final int PERIOD_MS = 5;
    /** Oltre questo tempo tra due campioni il thread non è ripartito quando doveva. */
    static final double GAP_MS = 15;
    /** Da quando il fotogramma in corso è aperto da tanto, si prende la pila. */
    private static final double STACK_AFTER_MS = 20;
    private static final Path CGROUP = Path.of("/sys/fs/cgroup");
    private static boolean described;

    /**
     * Una lettura: quando (nanoTime), quante fermate e microsecondi fermi
     * finora, il processore usato dal gruppo del processo in microsecondi.
     */
    record Sample(long at, long throttled, long throttledUsec, long groupUsec) {}

    /** La pila del thread JavaFX in un momento. */
    record Stack(long at, String text) {}

    /**
     * Che cosa dicono i campioni di un intervallo. {@code gapMs}: quanto i
     * campioni sono mancati; {@code quotaMs}: la parte in cui intanto è salito il
     * contatore delle fermate, senza le pause della memoria, che fermano anche
     * questo thread. È una stima. Può contare troppo: di un vuoto si sa che c'è
     * stata una fermata, non quanto è durata. Può contare troppo poco: non vede
     * le fermate nei vuoti fino a {@link #GAP_MS}, né quelle che il contatore
     * segna in un campione diverso da quello che chiude il vuoto, e toglie le
     * pause anche dove si sovrappongono a una fermata. {@code quotaGcMs}: la parte di quei vuoti
     * coperta da una pausa, che non si attribuisce alla quota anche se le due
     * cose possono sovrapporsi; {@code throttled}: le fermate contate tra il
     * campione prima e quello dopo; {@code groupMs} e {@code groupBeforeMs}: il
     * processore usato dal gruppo nell'intervallo e nei 100 ms prima della sua
     * fine (la quota si ricarica di solito ogni 100 ms). -1 se non si legge.
     */
    record Verdict(double gapMs, double quotaMs, double quotaGcMs, long throttled, double groupMs,
            double groupBeforeMs) {}

    private final Thread watched;
    private final List<Sample> samples = new ArrayList<>();
    private final List<Stack> stacks = new ArrayList<>();
    private final List<Path> groups = groups();
    private final Thread thread = new Thread(this::run, "griglia-campioni");
    private final CountDownLatch firstStack = new CountDownLatch(1);
    private volatile boolean stopping;
    /** L'inizio del fotogramma in corso, o 0. */
    private volatile long frameStart;
    private Map<Integer, Map.Entry<String, Long>> threadsBefore;
    private Map<Integer, Map.Entry<String, Long>> threadsAfter;

    /** Campiona il thread dato, di solito quello JavaFX. */
    CampionatoreFermi(Thread watched) {
        this.watched = watched;
        thread.setDaemon(true);
    }

    /** Ciò che serve per leggere i numeri, una volta per avvio. */
    static synchronized void describe() {
        if (described) {
            return;
        }
        described = true;
        StringBuilder quota = new StringBuilder();
        for (Path dir : groups()) {
            try {
                quota.append(quota.isEmpty() ? "" : ",").append(
                        Files.readString(dir.resolve("cpu.max")).strip().replace(' ', '/'));
            } catch (IOException | RuntimeException e) {
                quota.append(quota.isEmpty() ? "" : ",").append('-');
            }
        }
        System.out.printf(Locale.ROOT, "GRIGLIA-AMBIENTE processori=%d cpu.max=%s CICompilerCount=%s"
                + " ParallelGCThreads=%s memoria=%s%n", Runtime.getRuntime().availableProcessors(),
                quota.isEmpty() ? "-" : quota, option("CICompilerCount"), option("ParallelGCThreads"),
                ManagementFactory.getGarbageCollectorMXBeans().stream().map(g -> g.getName().replace(' ', '_'))
                        .collect(Collectors.joining(",")));
    }

    private static String option(String name) {
        try {
            return ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class).getVMOption(name).getValue();
        } catch (RuntimeException e) {
            return "-";
        }
    }

    void start() {
        thread.start();
    }

    /** Comincia un fotogramma. */
    void frame(long at) {
        frameStart = at;
    }

    /** Aspetta la prima pila: a macchina carica il thread può partire molto dopo {@link #start()}. */
    void awaitStack() throws InterruptedException {
        firstStack.await();
    }

    /** Ferma, dopo un ultimo campione: ogni fotogramma finito ne ha uno dopo. */
    void stop() {
        stopping = true;
        LockSupport.unpark(thread);
        boolean interrupted = false;
        while (thread.isAlive()) {
            try {
                thread.join();
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void run() {
        threadsBefore = threads();
        while (true) {
            boolean last = stopping;
            sample();
            if (last) {
                break;
            }
            LockSupport.parkNanos(PERIOD_MS * 1_000_000L);
        }
        threadsAfter = threads();
    }

    private void sample() {
        long asked = System.nanoTime();
        Sample read = read();
        if ((read.at() - asked) / 1e6 > GAP_MS) {
            // Una fermata a metà della lettura: i contatori possono essere quelli di prima.
            read = read();
        }
        samples.add(read);
        long now = read.at();
        long opened = frameStart;
        if (opened != 0 && (now - opened) / 1e6 > STACK_AFTER_MS) {
            stacks.add(new Stack(now, describe(watched.getState(), watched.getStackTrace())));
            firstStack.countDown();
        }
    }

    /** I contatori di adesso. Il momento si prende dopo averli letti. */
    private Sample read() {
        long throttled = -1;
        long usec = -1;
        long group = -1;
        for (int i = 0; i < groups.size(); i++) {
            Map<String, Long> stat = cpuStat(groups.get(i));
            if (i == 0) {
                group = stat.getOrDefault("usage_usec", -1L);
            }
            throttled = plus(throttled, stat.get("nr_throttled"));
            usec = plus(usec, stat.get("throttled_usec"));
        }
        return new Sample(System.nanoTime(), throttled, usec, group);
    }

    private static long plus(long sum, Long value) {
        return value == null ? sum : Math.max(sum, 0) + value;
    }

    /** I primi tre passi e i primi cinque dell'app, dal più interno. */
    static String describe(Thread.State state, StackTraceElement[] trace) {
        List<String> out = new ArrayList<>();
        int ours = 0;
        for (int i = 0; i < trace.length; i++) {
            boolean app = trace[i].getClassName().startsWith("deer.client.");
            if (i < 3 || app && ours < 5) {
                String type = trace[i].getClassName();
                out.add(type.substring(type.lastIndexOf('.') + 1) + "." + trace[i].getMethodName() + ":"
                        + trace[i].getLineNumber());
                ours += app ? 1 : 0;
            }
        }
        return state + " " + String.join(" < ", out);
    }

    /** Dopo {@link #stop()}: che cosa dicono i campioni dell'intervallo, date le pause della memoria. */
    Verdict verdict(Collection<long[]> pauses, long start, long end) {
        return verdict(samples, pauses, start, end);
    }

    static Verdict verdict(List<Sample> samples, Collection<long[]> pauses, long start, long end) {
        long gap = 0;
        long quota = 0;
        long quotaGc = 0;
        for (int i = 1; i < samples.size(); i++) {
            Sample a = samples.get(i - 1);
            Sample b = samples.get(i);
            if ((b.at() - a.at()) / 1e6 <= GAP_MS) {
                continue;
            }
            long from = Math.max(start, a.at());
            long to = Math.min(end, b.at());
            long inside = Math.max(0, to - from);
            gap += inside;
            if (b.throttled() > a.throttled()) {
                long paused = Math.min(inside, overlap(pauses, from, to));
                quota += inside - paused;
                quotaGc += paused;
            }
        }
        Sample before = before(samples, start);
        Sample after = after(samples, end);
        boolean known = before != null && after != null && before.throttled() >= 0;
        return new Verdict(gap / 1e6, quota / 1e6, quotaGc / 1e6, known ? after.throttled() - before.throttled() : -1,
                used(before, after), used(before(samples, end - 100_000_000L), after));
    }

    /** Quanto dei tratti dati (inizio e fine in nanoTime) cade tra {@code from} e {@code to}. */
    static long overlap(Collection<long[]> spans, long from, long to) {
        long sum = 0;
        for (long[] s : spans) {
            sum += Math.max(0, Math.min(to, s[1]) - Math.max(from, s[0]));
        }
        return sum;
    }

    private static double used(Sample from, Sample to) {
        return from == null || to == null || from.groupUsec() < 0 ? -1 : (to.groupUsec() - from.groupUsec()) / 1e3;
    }

    /** L'ultimo campione non dopo {@code at}, o il primo se non ce n'è. */
    private static Sample before(List<Sample> samples, long at) {
        Sample found = samples.isEmpty() ? null : samples.getFirst();
        for (Sample s : samples) {
            if (s.at() - at > 0) {
                break;
            }
            found = s;
        }
        return found;
    }

    /** Il primo campione non prima di {@code at}, o l'ultimo se non ce n'è. */
    private static Sample after(List<Sample> samples, long at) {
        for (Sample s : samples) {
            if (s.at() - at >= 0) {
                return s;
            }
        }
        return samples.isEmpty() ? null : samples.getLast();
    }

    /** Dopo {@link #stop()}: le pile dell'intervallo, con quante volte si sono viste, nell'ordine in cui compaiono. */
    Map<String, Integer> stacks(long start, long end) {
        Map<String, Integer> out = new java.util.LinkedHashMap<>();
        for (Stack s : stacks) {
            if (s.at() - start >= 0 && s.at() - end <= 0) {
                out.merge(s.text(), 1, Integer::sum);
            }
        }
        return out;
    }

    /** Dopo {@link #stop()}: quanti campioni, i microsecondi fermi e il processore del gruppo in tutta la misura. */
    String summary() {
        Sample first = samples.getFirst();
        Sample last = samples.getLast();
        return String.format(Locale.ROOT, "campioni=%d durata_ms=%.2f fermo_somma_ms=%.2f gruppo_ms=%.2f",
                samples.size(), (last.at() - first.at()) / 1e6,
                first.throttledUsec() < 0 ? -1 : (last.throttledUsec() - first.throttledUsec()) / 1e3,
                used(first, last));
    }

    /** Dopo {@link #stop()}: il processore usato da ogni gruppo di thread, in millisecondi, dal più grande. */
    String threadTimes() {
        return byName(threadsBefore, threadsAfter).entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(10)
                .map(e -> e.getKey().replace(' ', '_') + "=" + e.getValue()).collect(Collectors.joining(" "));
    }

    /** Un thread nato nel mezzo conta da zero; uno finito prima della fine non si vede più, e manca. */
    static Map<String, Long> byName(Map<Integer, Map.Entry<String, Long>> before,
            Map<Integer, Map.Entry<String, Long>> after) {
        Map<String, Long> out = new TreeMap<>();
        after.forEach((id, now) -> {
            var old = before.get(id);
            long used = now.getValue() - (old == null ? 0 : old.getValue());
            if (used > 0) {
                out.merge(now.getKey().replaceAll("[-#\\s]*\\d+$", ""), used, Long::sum);
            }
        });
        return out;
    }

    /** Nome e millisecondi di processore di ogni thread del processo, compresi JIT e memoria; vuota fuori da Linux. */
    private static Map<Integer, Map.Entry<String, Long>> threads() {
        Map<Integer, Map.Entry<String, Long>> out = new HashMap<>();
        try (DirectoryStream<Path> tasks = Files.newDirectoryStream(Path.of("/proc/self/task"))) {
            for (Path task : tasks) {
                try {
                    out.put(Integer.valueOf(task.getFileName().toString()),
                            threadStat(Files.readString(task.resolve("stat"))));
                } catch (IOException | RuntimeException e) {
                    // Il thread è finito tra l'elenco e la lettura.
                }
            }
        } catch (IOException | RuntimeException e) {
            return Map.of();
        }
        return out;
    }

    /** Da una riga di /proc/self/task/N/stat: il nome, che può contenere spazi e parentesi, e utime + stime. */
    static Map.Entry<String, Long> threadStat(String line) {
        int close = line.lastIndexOf(')');
        String[] rest = line.substring(close + 2).split(" ");
        // Dopo il nome: stato, poi utime e stime sono i campi 14 e 15 della riga, in centesimi di secondo.
        return Map.entry(line.substring(line.indexOf('(') + 1, close),
                (Long.parseLong(rest[11]) + Long.parseLong(rest[12])) * 10);
    }

    /** Il gruppo del processo e quelli che lo contengono, dal più interno: solo dove cpu.stat si legge. */
    static List<Path> groups() {
        List<Path> out = new ArrayList<>();
        try {
            String own = Files.readAllLines(Path.of("/proc/self/cgroup")).stream()
                    .filter(l -> l.startsWith("0::/")).map(l -> l.substring(4)).findFirst().orElse("");
            for (Path dir = CGROUP.resolve(own).normalize(); dir != null && dir.startsWith(CGROUP);
                    dir = dir.getParent()) {
                if (Files.isReadable(dir.resolve("cpu.stat"))) {
                    out.add(dir);
                }
            }
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
        return out;
    }

    private static Map<String, Long> cpuStat(Path group) {
        try {
            return cpuStat(Files.readAllLines(group.resolve("cpu.stat")));
        } catch (IOException | RuntimeException e) {
            return Map.of();
        }
    }

    static Map<String, Long> cpuStat(List<String> lines) {
        Map<String, Long> out = new HashMap<>();
        for (String line : lines) {
            int space = line.indexOf(' ');
            if (space > 0) {
                out.put(line.substring(0, space), Long.parseLong(line.substring(space + 1).strip()));
            }
        }
        return out;
    }

    /** Le fermate per quota (nr_throttled) del gruppo del processo e di quelli che lo contengono, o -1. */
    static long throttled() {
        long sum = -1;
        for (Path group : groups()) {
            sum = plus(sum, cpuStat(group).get("nr_throttled"));
        }
        return sum;
    }
}
