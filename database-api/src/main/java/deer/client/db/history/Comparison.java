package deer.client.db.history;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Il confronto fra due intervalli, al secondo perché le durate possono essere diverse.
 * In testa i tempi (secondi di database per secondo) per differenza, poi i conteggi per variazione relativa.
 */
public final class Comparison {
    private Comparison() {}

    public record Difference(String category, String name, double first, double second) {
        public double delta() {
            return second - first;
        }

        private boolean timed() {
            return !"LOAD".equals(category);
        }

        private double weight() {
            return timed() ? Math.abs(delta()) : Math.abs(delta()) / Math.max(Math.max(first, second), 1e-9);
        }
    }

    /** Le differenze da righe (categoria, nome, totale) di due intervalli lunghi i secondi dati. */
    public static List<Difference> of(List<List<String>> first, long firstSeconds, List<List<String>> second,
            long secondSeconds) {
        Map<List<String>, Double> a = perSecond(first, firstSeconds);
        Map<List<String>, Double> b = perSecond(second, secondSeconds);
        Set<List<String>> keys = new LinkedHashSet<>(a.keySet());
        keys.addAll(b.keySet());
        List<Difference> out = new ArrayList<>();
        for (List<String> k : keys) {
            out.add(new Difference(k.get(0), k.get(1), a.getOrDefault(k, 0.0), b.getOrDefault(k, 0.0)));
        }
        out.sort(Comparator.comparing((Difference d) -> !d.timed())
                .thenComparing(Comparator.comparingDouble(Difference::weight).reversed()));
        return out;
    }

    private static Map<List<String>, Double> perSecond(List<List<String>> rows, long seconds) {
        Map<List<String>, Double> out = new LinkedHashMap<>();
        for (List<String> r : rows) {
            if (r.get(2) != null) {
                out.merge(List.of(r.get(0), r.get(1)), Double.parseDouble(r.get(2)) / seconds, Double::sum);
            }
        }
        return out;
    }
}
