package deer.client.engine;

import java.time.Duration;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Le stime delle righe di una tabella già chieste, per poco tempo. La
 * stima viene dalle statistiche del database, non da un conteggio: rileggerla
 * prima di ogni lettura senza limite costa un viaggio al server e non dice
 * niente di nuovo. Una voce vale {@link #TTL}; ogni istruzione dell'editor che
 * non è una lettura svuota tutto, così dopo una modifica la stima si richiede.
 * Una stima vuota (il database non la dà) non si tiene.
 */
final class EstimateCache {
    /** Quanto vale una stima tenuta. */
    static final Duration TTL = Duration.ofSeconds(30);

    private record Entry(long rows, long at) {}

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final LongSupplier clock;
    private final long ttlNanos;

    EstimateCache() {
        this(System::nanoTime, TTL);
    }

    EstimateCache(LongSupplier clock, Duration ttl) {
        this.clock = clock;
        this.ttlNanos = ttl.toNanos();
    }

    /** La stima tenuta per la tabella, se c'è e non è scaduta. */
    OptionalLong get(String table) {
        Entry e = entries.get(table);
        if (e == null) {
            return OptionalLong.empty();
        }
        if (clock.getAsLong() - e.at() >= ttlNanos) {
            entries.remove(table, e);
            return OptionalLong.empty();
        }
        return OptionalLong.of(e.rows());
    }

    /** Tiene la stima della tabella; una stima vuota non si tiene. */
    void put(String table, OptionalLong rows) {
        if (rows.isPresent()) {
            entries.put(table, new Entry(rows.getAsLong(), clock.getAsLong()));
        }
    }

    /** Butta tutte le stime: dopo una modifica, una transazione chiusa, una riconnessione. */
    void clear() {
        entries.clear();
    }
}
