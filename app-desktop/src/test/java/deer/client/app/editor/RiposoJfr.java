package deer.client.app.editor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedThread;
import jdk.jfr.consumer.RecordingFile;

/**
 * I risvegli dei thread durante un riposo della {@code sessione-lunga},
 * contati con JFR: funziona allo stesso modo su Linux, macOS e
 * Windows, dove {@code /proc} non c'è. Si accende con
 * {@code -Dsessione.jfr=true}.
 *
 * <p>Conta le attese finite: {@code jdk.ThreadPark} (code, esecutori,
 * timer), {@code jdk.ThreadSleep} e {@code jdk.JavaMonitorWait}, tutte con
 * soglia zero. Ogni attesa finita è un thread che si è svegliato. Non vede
 * i thread fermi nel codice nativo: il thread JavaFX aspetta nel ciclo
 * degli eventi del sistema, e i suoi risvegli sono gli impulsi, che la
 * prova conta a parte. I campioni ({@code jdk.ExecutionSample}, ogni 20 ms)
 * dicono quali thread stavano eseguendo codice Java.
 *
 * <p>La registrazione costa: con JFR acceso la CPU a riposo non si confronta
 * con quella delle corse senza.
 */
final class RiposoJfr {
    private static final String PARK = "jdk.ThreadPark";
    private static final String SLEEP = "jdk.ThreadSleep";
    private static final String WAIT = "jdk.JavaMonitorWait";
    private static final String SAMPLE = "jdk.ExecutionSample";

    private RiposoJfr() {}

    /** Comincia a registrare, se la prova lo chiede; altrimenti null. */
    static Recording start() {
        if (!Boolean.getBoolean("sessione.jfr")) {
            return null;
        }
        try {
            Recording recording = new Recording();
            for (String wait : List.of(PARK, SLEEP, WAIT)) {
                recording.enable(wait).withThreshold(Duration.ZERO).withoutStackTrace();
            }
            recording.enable(SAMPLE).withPeriod(Duration.ofMillis(20));
            recording.start();
            return recording;
        } catch (RuntimeException e) {
            System.out.println("MEMORIA-INFO jfr non disponibile: " + e);
            return null;
        }
    }

    /**
     * Ferma la registrazione e scrive le attese finite al secondo, in tutto
     * e per i cinque thread che si svegliano di più.
     *
     * @param recording quella di {@link #start}, o null
     * @param name il nome del riposo nelle righe {@code MEMORIA}
     * @param seconds quanto è durato il riposo
     */
    static void stop(Recording recording, String name, double seconds) {
        if (recording == null) {
            return;
        }
        Path file = null;
        try (recording) {
            recording.stop();
            file = Files.createTempFile("sessione-lunga-riposo", ".jfr");
            recording.dump(file);
            Map<String, Long> byType = new HashMap<>();
            // Per thread: attese finite e campioni.
            Map<String, long[]> byThread = new HashMap<>();
            try (RecordingFile events = new RecordingFile(file)) {
                while (events.hasMoreEvents()) {
                    RecordedEvent event = events.readEvent();
                    String type = event.getEventType().getName();
                    byType.merge(type, 1L, Long::sum);
                    RecordedThread thread = type.equals(SAMPLE) ? event.getThread("sampledThread") : event.getThread();
                    String who = thread == null ? "?" : thread.getJavaName() == null ? String.valueOf(
                            thread.getOSName()) : thread.getJavaName();
                    byThread.computeIfAbsent(who, k -> new long[2])[type.equals(SAMPLE) ? 1 : 0]++;
                }
            }
            long park = byType.getOrDefault(PARK, 0L);
            long sleep = byType.getOrDefault(SLEEP, 0L);
            long wait = byType.getOrDefault(WAIT, 0L);
            print(name + ".jfr.risvegli_al_secondo", (park + sleep + wait) / seconds);
            print(name + ".jfr.park_al_secondo", park / seconds);
            print(name + ".jfr.sleep_al_secondo", sleep / seconds);
            print(name + ".jfr.attese_su_monitor_al_secondo", wait / seconds);
            print(name + ".jfr.campioni_java_al_secondo", byType.getOrDefault(SAMPLE, 0L) / seconds);
            byThread.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0])).limit(5)
                    .forEach(e -> System.out.printf(Locale.ROOT,
                            "MEMORIA-INFO %s.jfr.thread %s risvegli_al_secondo=%.2f campioni=%d%n", name,
                            e.getKey().replace(' ', '_'), e.getValue()[0] / seconds, e.getValue()[1]));
        } catch (IOException | RuntimeException e) {
            System.out.println("MEMORIA-INFO " + name + ".jfr non letto: " + e);
        } finally {
            if (file != null) {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException e) {
                    // Resta nella cartella temporanea.
                }
            }
        }
    }

    private static void print(String metric, double value) {
        System.out.printf(Locale.ROOT, "MEMORIA %s %.2f%n", metric, value);
    }
}
