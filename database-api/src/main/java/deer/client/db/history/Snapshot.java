package deer.client.db.history;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Una fotografia delle statistiche.
 *
 * @param time quando è stata presa
 * @param startup quando era partita l'istanza: se cambia, c'è stato un riavvio
 * @param dbTimeMicros il tempo del database cumulato dall'avvio
 */
public record Snapshot(long id, long dbid, int instance, LocalDateTime time, LocalDateTime startup,
        double dbTimeMicros) {
    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** Le fotografie dalle righe di {@link PerformanceHistory#snapshotsSql}. */
    public static List<Snapshot> parse(List<List<String>> rows) {
        return rows.stream().map(r -> new Snapshot(Long.parseLong(r.get(0)), Long.parseLong(r.get(1)),
                Integer.parseInt(r.get(2)), LocalDateTime.parse(r.get(3), FORMAT),
                LocalDateTime.parse(r.get(4), FORMAT), r.get(5) == null ? 0 : Double.parseDouble(r.get(5)))).toList();
    }

    /** Vero se fra le due fotografie l'istanza è ripartita. */
    public boolean restartedSince(Snapshot earlier) {
        return !startup.equals(earlier.startup);
    }

    /** Le sessioni attive in media dalla fotografia precedente; zero dopo un riavvio. */
    public double activeSessionsSince(Snapshot earlier) {
        long seconds = Duration.between(earlier.time, time).toSeconds();
        return restartedSince(earlier) || seconds <= 0 ? 0
                : Math.max(0, dbTimeMicros - earlier.dbTimeMicros) / 1_000_000 / seconds;
    }

    public String timeText() {
        return FORMAT.format(time);
    }
}
