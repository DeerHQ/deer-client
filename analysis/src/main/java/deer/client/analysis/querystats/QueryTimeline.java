package deer.client.analysis.querystats;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Che cosa è successo in un periodo: le esecuzioni per query e intervallo, i riavvii del server e i tratti senza
 * dati.
 *
 * @param samples le esecuzioni di ogni intervallo
 * @param restarts quando si è visto che il server era ripartito
 * @param gaps i tratti fra due letture troppo lontane per sapere quando è successo qualcosa
 * @param coveredHours le ore di cui si sa qualcosa
 */
public record QueryTimeline(List<Sample> samples, List<Instant> restarts, List<Gap> gaps, double coveredHours) {
    /** Le esecuzioni di una query finite nell'intervallo che si chiude in {@code at}. */
    public record Sample(Instant at, String query, String plan, long calls, double totalMillis) {}

    /** Un tratto senza dati. */
    public record Gap(Instant from, Instant to) {}

    /** Il contatore di una voce del server. */
    public record Counter(String key, String plan, String query, long calls, double totalMillis, long rows) {}

    /**
     * Una fotografia.
     *
     * @param serverStart cambia quando il server riparte, 0 se non si sa
     * @param truncated vero se il server aveva più voci di quelle lette
     */
    public record Snapshot(Instant at, long serverStart, boolean truncated, List<Counter> counters) {}

    /** Il server dà l'ora di partenza al secondo, e a volte calcolata dal tempo di attività. */
    private static final long START_TOLERANCE_SECONDS = 60;

    /**
     * Le differenze fra fotografie consecutive, in ordine di tempo. Dopo un azzeramento vale il contatore di adesso:
     * nessuna differenza è negativa. Conta l'intervallo il cui punto di mezzo cade in [{@code from}, {@code to}).
     */
    public static QueryTimeline of(List<Snapshot> snapshots, Duration maxGap, Instant from, Instant to) {
        List<Sample> samples = new ArrayList<>();
        List<Instant> restarts = new ArrayList<>();
        List<Gap> gaps = new ArrayList<>();
        double hours = 0;
        for (int i = 1; i < snapshots.size(); i++) {
            Snapshot a = snapshots.get(i - 1);
            Snapshot b = snapshots.get(i);
            Duration length = Duration.between(a.at(), b.at());
            Instant middle = a.at().plus(length.dividedBy(2));
            if (length.compareTo(maxGap) > 0) {
                if (b.at().isAfter(from) && a.at().isBefore(to)) {
                    gaps.add(new Gap(a.at(), b.at()));
                }
                continue;
            }
            if (middle.isBefore(from) || !middle.isBefore(to)) {
                continue;
            }
            hours += length.toMillis() / 3_600_000.0;
            boolean restarted = Math.abs(a.serverStart() - b.serverStart()) > START_TOLERANCE_SECONDS;
            if (restarted) {
                restarts.add(b.at());
            }
            Map<List<String>, Counter> before = new HashMap<>();
            a.counters().forEach(c -> before.put(List.of(c.key(), c.plan()), c));
            for (Counter now : b.counters()) {
                Counter old = restarted ? null : before.get(List.of(now.key(), now.plan()));
                // Fuori dalle prime voci di prima: non si sa quanto del contatore è di questo intervallo.
                if (old == null && !restarted && a.truncated()) {
                    continue;
                }
                boolean reset = old == null || now.calls() < old.calls()
                        || now.totalMillis() < old.totalMillis() - 0.01;
                long calls = reset ? now.calls() : now.calls() - old.calls();
                double millis = reset ? now.totalMillis() : Math.max(0, now.totalMillis() - old.totalMillis());
                if (calls > 0) {
                    samples.add(new Sample(b.at(), now.query(), now.plan(), calls, millis));
                }
            }
        }
        return new QueryTimeline(samples, restarts, gaps, hours);
    }

    /** La storia che il server conserva: ogni riga è già una differenza. */
    public static QueryTimeline ofServer(List<Sample> samples, Duration maxGap) {
        List<Instant> times = samples.stream().map(Sample::at).distinct().sorted().toList();
        List<Gap> gaps = new ArrayList<>();
        double hours = times.isEmpty() ? 0 : 1;
        for (int i = 1; i < times.size(); i++) {
            Duration length = Duration.between(times.get(i - 1), times.get(i));
            if (length.compareTo(maxGap) > 0) {
                gaps.add(new Gap(times.get(i - 1), times.get(i)));
            } else {
                hours += length.toMillis() / 3_600_000.0;
            }
        }
        return new QueryTimeline(samples, List.of(), gaps, hours);
    }
}
