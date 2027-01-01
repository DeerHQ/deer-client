package deer.client.analysis.querystats;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Il confronto fra due periodi.
 *
 * @param worse durata media cresciuta di almeno una volta e mezza
 * @param added eseguite solo nel secondo periodo
 * @param planChanged con un piano che prima non avevano
 * @param moreRuns eseguite almeno il doppio per ora, senza essere peggiorate
 */
public record QueryComparison(List<Change> worse, List<Change> added, List<Change> planChanged,
        List<Change> moreRuns) {
    /** Una query nei due periodi; media 0 ed esecuzioni 0 dove non c'è. */
    public record Change(String query, long callsBefore, double meanBefore, long callsAfter, double meanAfter) {
        public double difference() {
            return meanAfter - meanBefore;
        }
    }

    private static final double WORSE_RATIO = 1.5;
    /** Sotto il millisecondo di differenza è rumore. */
    private static final double WORSE_MILLIS = 1.0;

    private static final class Sum {
        long calls;
        double millis;
        final Set<String> plans = new TreeSet<>();

        double mean() {
            return calls == 0 ? 0 : millis / calls;
        }
    }

    public static QueryComparison of(QueryTimeline before, QueryTimeline after) {
        Map<String, Sum> old = sums(before);
        List<Change> worse = new ArrayList<>();
        List<Change> added = new ArrayList<>();
        List<Change> plans = new ArrayList<>();
        List<Change> more = new ArrayList<>();
        sums(after).forEach((query, now) -> {
            Sum was = old.get(query);
            if (was == null) {
                // Senza dati nel primo periodo non si può dire che una query sia nuova.
                if (before.coveredHours() > 0) {
                    added.add(new Change(query, 0, 0, now.calls, now.mean()));
                }
                return;
            }
            Change c = new Change(query, was.calls, was.mean(), now.calls, now.mean());
            boolean slower = c.meanAfter() >= c.meanBefore() * WORSE_RATIO && c.difference() >= WORSE_MILLIS;
            if (slower) {
                worse.add(c);
            } else if (now.calls / Math.max(after.coveredHours(), 0.01)
                    >= 2 * was.calls / Math.max(before.coveredHours(), 0.01)) {
                more.add(c);
            }
            if (!was.plans.isEmpty() && !was.plans.containsAll(now.plans)) {
                plans.add(c);
            }
        });
        Comparator<Change> cost = Comparator.<Change>comparingDouble(c -> c.difference() * c.callsAfter())
                .reversed();
        worse.sort(cost);
        plans.sort(cost);
        added.sort(Comparator.<Change>comparingDouble(c -> c.meanAfter() * c.callsAfter()).reversed());
        more.sort(Comparator.comparingLong(Change::callsAfter).reversed());
        return new QueryComparison(worse, added, plans, more);
    }

    private static Map<String, Sum> sums(QueryTimeline t) {
        Map<String, Sum> out = new HashMap<>();
        for (QueryTimeline.Sample s : t.samples()) {
            Sum sum = out.computeIfAbsent(s.query(), k -> new Sum());
            sum.calls += s.calls();
            sum.millis += s.totalMillis();
            if (!s.plan().isEmpty()) {
                sum.plans.add(s.plan());
            }
        }
        return out;
    }
}
