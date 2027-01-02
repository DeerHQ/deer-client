package deer.client.engine;

import deer.client.db.RunStatistics;
import deer.client.db.RunStatistics.Metric;
import deer.client.db.RunStatistics.TableReads;
import deer.client.db.plan.PlanNode;
import deer.client.sql.SqlClassifier;
import deer.client.sql.StatementKind;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Un'esecuzione misurata su una connessione a sé: la transazione si annulla sempre, le impostazioni
 * cambiate tornano com'erano e la traccia si spegne anche dopo un errore.
 */
public final class StatisticsRun {
    private StatisticsRun() {}

    /**
     * @param values solo i dati che il motore fornisce
     * @param traceFile il file della traccia sul server, {@code ""} senza traccia
     */
    public record Run(String sql, Instant at, long elapsedMillis, long fetchMillis, long rows,
            Map<Metric, Long> values, List<TableReads> tables, String traceFile) {}

    /** Si misurano letture e modifiche dei dati: lo schema e le transazioni non si annullano. */
    public static boolean measurable(DatabaseSession session, String sql) {
        StatementKind kind = SqlClassifier.classify(sql, session.plugin().flavor());
        return kind == StatementKind.QUERY || kind == StatementKind.DML && !session.profile().readOnly();
    }

    public static CompletableFuture<Run> run(DatabaseSession session, RunStatistics statistics, String sql,
            boolean trace) {
        if (!measurable(session, sql)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(DataChange.firstWord(sql)));
        }
        return session.onConnection(c -> {
            boolean auto = c.getAutoCommit();
            c.setAutoCommit(false);
            try {
                for (String s : statistics.begin()) {
                    execute(c, s);
                }
                return measure(session, c, statistics, sql, trace);
            } finally {
                try {
                    c.rollback();
                    for (String s : statistics.end()) {
                        execute(c, s);
                    }
                } finally {
                    session.realignTransaction();
                    c.setAutoCommit(auto);
                }
            }
        });
    }

    private static Run measure(DatabaseSession session, Connection c, RunStatistics statistics, String sql,
            boolean trace) throws SQLException {
        // Leggere i contatori costa: la differenza fra due letture a vuoto si toglie.
        Map<Metric, Long> first = statistics.read(c);
        Map<Metric, Long> before = statistics.read(c);
        List<String> messages = new ArrayList<>();
        long rows = 0;
        long elapsed;
        long fetch = 0;
        String file = "";
        if (trace) {
            statistics.startTrace(c);
        }
        try (Statement st = c.createStatement()) {
            session.running(st);
            long start = System.nanoTime();
            boolean more = st.execute(session.plugin().serverText(sql));
            elapsed = (System.nanoTime() - start) / 1_000_000;
            for (int i = 0; i < 100; i++) {
                if (more) {
                    long reading = System.nanoTime();
                    try (ResultSet rs = st.getResultSet()) {
                        while (rs.next()) {
                            rows++;
                        }
                    }
                    fetch += (System.nanoTime() - reading) / 1_000_000;
                } else if (st.getUpdateCount() == -1) {
                    break;
                } else {
                    rows += st.getUpdateCount();
                }
                more = st.getMoreResults();
            }
            for (SQLWarning w = st.getWarnings(); w != null; w = w.getNextWarning()) {
                messages.add(w.getMessage());
            }
        } finally {
            session.running(null);
            if (trace) {
                statistics.stopTrace(c);
            }
        }
        Map<Metric, Long> after = statistics.read(c);
        if (trace) {
            file = statistics.traceFile(c);
        }
        return new Run(sql, Instant.now(), elapsed, fetch, rows, difference(first, before, after),
                statistics.tableReads(messages), file);
    }

    static Map<Metric, Long> difference(Map<Metric, Long> first, Map<Metric, Long> before, Map<Metric, Long> after) {
        Map<Metric, Long> out = new EnumMap<>(Metric.class);
        after.forEach((metric, value) -> {
            if (before.containsKey(metric)) {
                long overhead = before.get(metric) - first.getOrDefault(metric, before.get(metric));
                out.put(metric, Math.max(0, value - before.get(metric) - overhead));
            }
        });
        return out;
    }

    private static void execute(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    public static CompletableFuture<List<RunStatistics.CachedStatement>> cached(DatabaseSession session,
            RunStatistics statistics, String search) {
        return session.onConnection(c -> statistics.cached(c, search));
    }

    public static CompletableFuture<List<PlanNode>> cachedPlan(DatabaseSession session, RunStatistics statistics,
            RunStatistics.CachedStatement statement) {
        return session.onConnection(c -> statistics.cachedPlan(c, statement));
    }
}
