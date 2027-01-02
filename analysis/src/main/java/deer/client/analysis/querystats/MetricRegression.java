package deer.client.analysis.querystats;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Le query peggiorate fra due periodi per una metrica qualunque, dalla media per esecuzione. */
public final class MetricRegression {
    private static final double WORSE_RATIO = 1.5;

    private MetricRegression() {}

    public record Reading(String text, long executions, double mean) {}

    public record Change(long query, String text, long runsBefore, double before, long runsAfter, double after) {
        /** Quanto consuma in più, in tutto, per le esecuzioni del secondo periodo. */
        public double extra() {
            return (after - before) * runsAfter;
        }
    }

    public static List<Change> worse(Map<Long, Reading> before, Map<Long, Reading> after) {
        List<Change> out = new ArrayList<>();
        after.forEach((query, now) -> {
            Reading was = before.get(query);
            // Una media da zero non dice di quanto è peggiorata: contano solo le query misurate in entrambi.
            if (was != null && now.mean() > was.mean() && now.mean() >= was.mean() * WORSE_RATIO) {
                out.add(new Change(query, now.text(), was.executions(), was.mean(), now.executions(), now.mean()));
            }
        });
        out.sort(Comparator.comparingDouble(Change::extra).reversed());
        return out;
    }
}
