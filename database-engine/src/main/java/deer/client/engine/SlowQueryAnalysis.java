package deer.client.engine;

import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.advisor.AdvisorReport;
import deer.client.db.advisor.IndexProposal;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

/**
 * I consigli per tutte le query lente, uno dopo l'altro: di ognuna si legge il
 * piano senza eseguirla, nello schema in cui il server l'ha vista se lo dice.
 * Si usa la connessione laterale, una sola per volta, e al massimo
 * {@link #MAX_QUERIES} query: calcolare un piano costa poco, ma non niente.
 */
public final class SlowQueryAnalysis {
    /** Quante query si analizzano al massimo, dalla più costosa. */
    public static final int MAX_QUERIES = 100;
    /** Le istruzioni di cui i motori sanno dare il piano. */
    private static final Set<String> EXPLAINABLE = Set.of("SELECT", "WITH", "INSERT", "UPDATE", "DELETE", "MERGE",
            "VALUES");

    /**
     * Una query dalle statistiche.
     *
     * @param sql il testo
     * @param schema lo schema in cui è girata, vuoto se il motore non lo dice
     * @param calls quante volte è girata
     * @param totalMillis il tempo totale
     */
    public record Slow(String sql, String schema, long calls, double totalMillis) {}

    /** A che punto è una query. */
    public enum State {
        /** Non ancora letta. */
        WAITING,
        /** Il piano è letto. */
        DONE,
        /** Non è un'istruzione di cui si possa chiedere il piano. */
        NO_PLAN,
        /** Il database ha rifiutato di darne il piano. */
        FAILED
    }

    /** Una query con i suoi consigli, o con il motivo per cui mancano. */
    public record Analyzed(Slow query, State state, Optional<AdvisorReport> report, Throwable error) {}

    private final List<Slow> queries;
    private final Consumer<List<Analyzed>> onChange;
    private final List<Analyzed> results;
    private volatile boolean cancelled;

    /**
     * @param queries le query, dalla più costosa; oltre {@link #MAX_QUERIES} si lasciano fuori
     * @param onChange riceve gli esiti dopo ogni query, nello stesso ordine; da un altro thread
     */
    public SlowQueryAnalysis(List<Slow> queries, Consumer<List<Analyzed>> onChange) {
        this.queries = queries.stream().limit(MAX_QUERIES).toList();
        this.onChange = onChange;
        this.results = new ArrayList<>(this.queries.stream().map(q -> new Analyzed(q, State.WAITING,
                Optional.empty(), null)).toList());
    }

    /**
     * Le query dalle righe di {@link deer.client.db.admin.SlowQueries}. La stessa query, che un motore può contare
     * più volte con piani diversi, diventa una sola con i tempi sommati.
     */
    public static List<Slow> read(TextRows rows) {
        Map<List<String>, Slow> out = new LinkedHashMap<>();
        for (List<String> r : rows.rows()) {
            String sql = r.isEmpty() || r.getFirst() == null ? "" : r.getFirst().strip();
            if (sql.isEmpty()) {
                continue;
            }
            Slow q = new Slow(sql, r.size() > 5 ? Objects.requireNonNullElse(r.get(5), "") : "",
                    (long) number(r, 1), number(r, 2));
            out.merge(List.of(q.sql(), q.schema()), q, (a, b) -> new Slow(a.sql(), a.schema(),
                    a.calls() + b.calls(), a.totalMillis() + b.totalMillis()));
        }
        return out.values().stream().sorted(Comparator.comparingDouble(Slow::totalMillis).reversed()).toList();
    }

    /** Gli indici che aiuterebbero, ognuno una volta sola: prima quelli per le query che pesano di più. */
    public static List<IndexProposal> indexes(List<Analyzed> results, DatabasePlugin plugin) {
        return IndexProposal.group(results.stream().map(Analyzed::report).toList(),
                schema -> schema != null && plugin.isSystemSchema(schema)).stream()
                .sorted(Comparator.comparingDouble((IndexProposal p) -> totalMillis(p, results)).reversed()).toList();
    }

    /** Il tempo totale delle query che un indice aiuterebbe. */
    public static double totalMillis(IndexProposal p, List<Analyzed> results) {
        return p.queries().stream().mapToDouble(i -> results.get(i).query().totalMillis()).sum();
    }

    /** Fa partire l'analisi, una volta sola per oggetto. */
    public CompletableFuture<List<Analyzed>> run(DatabaseSession session) {
        CompletableFuture<List<Analyzed>> out = new CompletableFuture<>();
        Thread.ofVirtual().name("query-lente").start(() -> {
            try {
                // Un gruppo per schema: cambiarlo a ogni query aprirebbe ogni volta una connessione.
                Map<String, List<Integer>> bySchema = new LinkedHashMap<>();
                for (int i = 0; i < queries.size(); i++) {
                    bySchema.computeIfAbsent(queries.get(i).schema(), k -> new ArrayList<>()).add(i);
                }
                for (Map.Entry<String, List<Integer>> e : bySchema.entrySet()) {
                    schema(session, e.getKey(), e.getValue());
                }
                out.complete(List.copyOf(results));
            } catch (SQLException e) {
                out.completeExceptionally(new CompletionException(DatabaseException.of(e)));
            } catch (DatabaseException | RuntimeException e) {
                out.completeExceptionally(new CompletionException(e));
            }
        });
        return out;
    }

    /** Si ferma dopo la query in corso: gli esiti già letti restano. */
    public void cancel() {
        cancelled = true;
    }

    /** Vero se è stata annullata. */
    public boolean isCancelled() {
        return cancelled;
    }

    private void schema(DatabaseSession session, String schema, List<Integer> positions)
            throws SQLException, DatabaseException {
        if (cancelled) {
            return;
        }
        DatabasePlugin plugin = session.plugin();
        try (SideConnection.Lease lease = session.leaseSideConnection()) {
            try {
                lease.useSchema(plugin, schema.isEmpty() ? null : plugin.setSchemaSql(schema).orElse(null));
            } catch (SQLException e) {
                lease.failed(e);
                // Uno schema che non si può usare non ferma gli altri: il motivo resta accanto alle sue query.
                positions.forEach(i -> set(i, State.FAILED, null, e));
                return;
            }
            for (int i : positions) {
                if (cancelled) {
                    return;
                }
                String sql = queries.get(i).sql();
                if (!explainable(sql, plugin)) {
                    set(i, State.NO_PLAN, null, null);
                    continue;
                }
                try {
                    set(i, State.DONE, AdvisorReport.of(lease.connection(), plugin, sql, false), null);
                } catch (SQLException e) {
                    if (ConnectionHealth.isConnectionError(e)) {
                        lease.failed(e);
                        throw e;
                    }
                    set(i, State.FAILED, null, e);
                } catch (RuntimeException e) {
                    // Un piano che non si sa leggere ferma solo la sua query.
                    set(i, State.FAILED, null, e);
                }
            }
        }
    }

    /** Vero per una sola istruzione di cui si può chiedere il piano: la seconda partirebbe davvero. */
    private static boolean explainable(String sql, DatabasePlugin plugin) {
        Token first = new SqlLexer(plugin.flavor()).tokenize(sql).stream()
                .filter(t -> t.significant() && !t.text().equals("(")).findFirst().orElse(null);
        return first != null && EXPLAINABLE.contains(first.text().toUpperCase(Locale.ROOT))
                && InstanceQuery.nothingAfterSemicolon(sql, plugin.flavor());
    }

    private void set(int i, State state, AdvisorReport report, Throwable error) {
        results.set(i, new Analyzed(queries.get(i), state, Optional.ofNullable(report), error));
        onChange.accept(Collections.unmodifiableList(new ArrayList<>(results)));
    }

    private static double number(List<String> row, int column) {
        try {
            return column < row.size() && row.get(column) != null ? Double.parseDouble(row.get(column).strip()) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
