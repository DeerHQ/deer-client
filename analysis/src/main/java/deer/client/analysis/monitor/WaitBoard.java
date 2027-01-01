package deer.client.analysis.monitor;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Le attese per categoria, dall'avvio del server e sull'intervallo che parte
 * dalla prima lettura. Un riavvio fa ripartire i contatori: l'intervallo non
 * diventa mai negativo.
 */
public final class WaitBoard {
    /** Una categoria con i millisecondi dall'avvio e sull'intervallo. */
    public record Wait(String category, double sinceStart, double interval) {}

    private final boolean sampled;
    private final Map<String, Double> last = new LinkedHashMap<>();
    private final Map<String, Double> interval = new LinkedHashMap<>();
    private String start;
    private boolean first = true;

    /** {@code sampled}: le letture sono istantanee da sommare, non totali. */
    public WaitBoard(boolean sampled) {
        this.sampled = sampled;
    }

    /** Aggiunge una lettura: categoria e millisecondi, con il momento di avvio del server. */
    public void add(Map<String, Double> reading, String serverStart) {
        boolean restarted = !first && !Objects.equals(start, serverStart);
        if (restarted) {
            last.clear();
            if (sampled) {
                interval.clear();
            }
        }
        reading.forEach((category, value) -> {
            if (sampled) {
                interval.merge(category, value, Double::sum);
            } else if (!first) {
                double previous = last.getOrDefault(category, 0d);
                // Un totale che scende è ripartito da zero.
                interval.merge(category, value >= previous ? value - previous : value, Double::sum);
            }
        });
        if (!sampled) {
            last.clear();
            last.putAll(reading);
        }
        start = serverStart;
        first = false;
    }

    /** Le categorie, prima quelle che pesano di più sull'intervallo. */
    public List<Wait> waits() {
        Map<String, Double> names = new LinkedHashMap<>(last);
        interval.keySet().forEach(k -> names.putIfAbsent(k, 0d));
        return names.keySet().stream()
                .map(k -> new Wait(k, sampled ? Double.NaN : last.getOrDefault(k, 0d), interval.getOrDefault(k, 0d)))
                .sorted(Comparator.comparingDouble(Wait::interval)
                        .thenComparingDouble(w -> sampled ? 0 : w.sinceStart()).reversed())
                .toList();
    }
}
