package deer.client.app.admin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import deer.client.engine.SlowQueryAnalysis.Analyzed;

/**
 * I piani ricordati di un gruppo di query, per confrontarli dopo un cambio di
 * parametri, statistiche, versione o database. Vivono finché è aperta l'app.
 */
final class PlanBaseline {
    private static final Map<String, String> SHAPES = new LinkedHashMap<>();

    private PlanBaseline() {}

    static int remember(List<Analyzed> results) {
        SHAPES.clear();
        results.forEach(a -> a.report().ifPresent(r -> SHAPES.put(a.query().sql(), r.plan().shape())));
        return SHAPES.size();
    }

    static boolean empty() {
        return SHAPES.isEmpty();
    }

    /** Le posizioni delle query il cui piano è diverso da quello ricordato. */
    static List<Integer> changed(List<Analyzed> results) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < results.size(); i++) {
            String before = SHAPES.get(results.get(i).query().sql());
            var report = results.get(i).report();
            if (before != null && report.isPresent() && !before.equals(report.get().plan().shape())) {
                out.add(i);
            }
        }
        return out;
    }

    /** Quante query dell'analisi hanno un piano ricordato con cui confrontarsi. */
    static long compared(List<Analyzed> results) {
        return results.stream().filter(a -> a.report().isPresent() && SHAPES.containsKey(a.query().sql())).count();
    }
}
