package deer.client.db.history;

import java.time.Duration;
import java.util.Optional;

/** Un intervallo fra due fotografie dello stesso avvio dell'istanza. */
public record Interval(Snapshot begin, Snapshot end) {

    /** Rifiuta un intervallo vuoto, rovesciato o a cavallo di un riavvio. */
    public Interval {
        if (begin.id() >= end.id() || end.restartedSince(begin) || begin.dbid() != end.dbid()
                || begin.instance() != end.instance()) {
            throw new IllegalArgumentException("intervallo non valido: " + begin.id() + "-" + end.id());
        }
    }

    /** L'intervallo, o niente se le due fotografie non ne fanno uno. */
    public static Optional<Interval> of(Snapshot begin, Snapshot end) {
        return begin.id() >= end.id() || end.restartedSince(begin) || begin.dbid() != end.dbid()
                || begin.instance() != end.instance() ? Optional.empty() : Optional.of(new Interval(begin, end));
    }

    public long seconds() {
        return Math.max(1, Duration.between(begin.time(), end.time()).toSeconds());
    }
}
