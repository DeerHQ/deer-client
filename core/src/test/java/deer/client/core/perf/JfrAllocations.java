package deer.client.core.perf;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordedThread;
import jdk.jfr.consumer.RecordingFile;

/**
 * Le allocazioni del registro delle fasi in una registrazione JFR.
 *
 * <p>Legge gli eventi {@code jdk.ObjectAllocationSample},
 * {@code jdk.ObjectAllocationInNewTLAB} e {@code jdk.ObjectAllocationOutsideTLAB}
 * dei thread indicati e tiene quelli con nello stack un metodo del registro
 * ({@code deer.client.core.perf} o {@code deer.client.app.PerfFrames}). Li
 * raggruppa per tipo di evento e per il metodo del registro più vicino
 * all'allocazione. Senza dipendenze oltre al JDK:
 *
 * <pre>java -cp core/build/classes/java/test deer.client.core.perf.JfrAllocations deer.jfr [thread…]</pre>
 *
 * Senza thread conta il thread grafico di JavaFX, che su Linux con GTK si
 * chiama {@code GtkNativeMainLoopThread}.
 */
public final class JfrAllocations {
    /** I thread grafici di JavaFX, come li chiama JFR sui diversi sistemi. */
    public static final Set<String> FX_THREADS = Set.of("JavaFX Application Thread", "GtkNativeMainLoopThread");

    static final List<String> EVENTS = List.of("jdk.ObjectAllocationSample", "jdk.ObjectAllocationInNewTLAB",
            "jdk.ObjectAllocationOutsideTLAB");

    /**
     * Il risultato: per tipo di evento, quanti eventi dei thread scelti e,
     * fra questi, quanti per metodo del registro ({@code Classe.metodo <- oggetto allocato}).
     */
    public record Result(Map<String, Long> eventsOnThreads, Map<String, Map<String, Long>> byTraceFrame) {
        /** Quanti eventi hanno nello stack un metodo che contiene {@code method}, per esempio {@code PerfTrace.mark}. */
        public long count(String method) {
            return byTraceFrame.values().stream().flatMap(m -> m.entrySet().stream())
                    .filter(e -> e.getKey().contains(method)).mapToLong(Map.Entry::getValue).sum();
        }
    }

    private JfrAllocations() {}

    /** Legge la registrazione: {@code threads} vuoto vuol dire tutti i thread. */
    public static Result analyze(Path file, Set<String> threads) throws IOException {
        Map<String, Long> totals = new TreeMap<>();
        Map<String, Map<String, Long>> traced = new TreeMap<>();
        for (RecordedEvent e : RecordingFile.readAllEvents(file)) {
            String type = e.getEventType().getName();
            if (!EVENTS.contains(type)) {
                continue;
            }
            RecordedThread t = e.getThread();
            String name = t == null ? "" : t.getJavaName();
            if (!threads.isEmpty() && !threads.contains(name)) {
                continue;
            }
            totals.merge(type, 1L, Long::sum);
            String frame = traceFrame(e);
            if (frame != null) {
                String object = e.hasField("objectClass") && e.getClass("objectClass") != null
                        ? e.getClass("objectClass").getName() : "?";
                traced.computeIfAbsent(type, k -> new TreeMap<>()).merge(frame + " <- " + object, 1L, Long::sum);
            }
        }
        return new Result(totals, traced);
    }

    /** Il metodo del registro più vicino all'allocazione, o null se lo stack non ne ha. */
    static String traceFrame(RecordedEvent e) {
        if (e.getStackTrace() == null) {
            return null;
        }
        for (RecordedFrame f : e.getStackTrace().getFrames()) {
            String type = f.getMethod().getType().getName();
            if (type.startsWith("deer.client.core.perf.") && !type.endsWith("Test")
                    || type.equals("deer.client.app.PerfFrames") || type.startsWith("deer.client.app.PerfFrames$")) {
                return type.substring(type.lastIndexOf('.') + 1) + "." + f.getMethod().getName();
            }
        }
        return null;
    }

    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            System.err.println("uso: JfrAllocations <registrazione.jfr> [thread…]");
            System.exit(2);
        }
        Set<String> threads = args.length > 1 ? Set.of(java.util.Arrays.copyOfRange(args, 1, args.length))
                : FX_THREADS;
        Result r = analyze(Path.of(args[0]), threads);
        System.out.printf(Locale.ROOT, "JFR-ALLOC thread %s%n", threads);
        for (String type : EVENTS) {
            System.out.printf(Locale.ROOT, "JFR-ALLOC %s eventi=%d con-il-registro=%d%n", type,
                    r.eventsOnThreads().getOrDefault(type, 0L),
                    r.byTraceFrame().getOrDefault(type, Map.of()).values().stream().mapToLong(Long::longValue).sum());
            r.byTraceFrame().getOrDefault(type, Map.of()).forEach((k, v) ->
                    System.out.printf(Locale.ROOT, "JFR-ALLOC %s   %s: %d%n", type, k, v));
        }
    }
}
