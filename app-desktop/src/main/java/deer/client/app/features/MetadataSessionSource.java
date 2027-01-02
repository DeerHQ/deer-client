package deer.client.app.features;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.ServerActivity;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import deer.client.sql.StatementKind;
import deer.client.engine.MetadataService;
import java.sql.Types;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Le sessioni del server lette dal motore ({@link MetadataService#sessions()}),
 * con le sette colonne di {@link DatabasePlugin#sessionsQuery()}: id, utente,
 * database, stato, query, inizio, attesa.
 */
public final class MetadataSessionSource implements SessionSource {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final DatabasePlugin plugin;
    /** I contatori della lettura precedente, per sessione. */
    private Map<String, List<BigDecimal>> previous = Map.of();
    /** Perché si mostrano solo le sessioni di base; vuoto se il dettaglio si legge. */
    private volatile String limited = "";

    /** La sorgente per la connessione; il plugin dice se il monitor c'è. */
    public MetadataSessionSource(AppContext app, ConnectionProfile profile, DatabasePlugin plugin) {
        this.app = app;
        this.profile = profile;
        this.plugin = plugin;
    }

    /** Vero se il database ha un monitor delle sessioni. */
    public static boolean supported(DatabasePlugin plugin) {
        return plugin.sessionsQuery().isPresent();
    }

    private CompletableFuture<MetadataService> metadata() {
        return app.sessions().connect(profile).thenApply(s -> {
            try {
                return s.metadata();
            } catch (deer.client.db.DatabaseException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        });
    }

    @Override
    public CompletableFuture<ExecutionResult.Rows> list() {
        long start = System.nanoTime();
        Optional<ServerActivity> activity = plugin.serverActivity();
        if (activity.isEmpty()) {
            return basic(start);
        }
        return metadata().thenCompose(m -> m.query(activity.get().sessionsSql(), 5000))
                .handle((rows, error) -> {
                    if (error == null) {
                        limited = "";
                        return CompletableFuture.completedFuture(detailed(start, activity.get(), rows.rows()));
                    }
                    // Senza permessi restano le sessioni di base, dicendo che cosa manca.
                    limited = I18n.t("features.sessions.limited", activity.get().permissions(),
                            deer.client.app.Fx.message(error));
                    return basic(start);
                }).thenCompose(f -> f);
    }

    private CompletableFuture<ExecutionResult.Rows> basic(long start) {
        return metadata().thenCompose(MetadataService::sessions).thenApply(rows -> {
            List<List<Object>> out = new ArrayList<>(rows.size());
            for (List<String> r : rows) {
                out.add(new ArrayList<>(r));
            }
            return result(start, baseColumns(), out);
        });
    }

    private static List<ColumnInfo> baseColumns() {
        return new ArrayList<>(List.of(col("features.sessions.col.id"), group("features.sessions.col.user"),
                group("features.sessions.col.database"), group("features.sessions.col.state"),
                col("features.sessions.col.query"), col("features.sessions.col.started"),
                col("features.sessions.col.wait")));
    }

    /** Le colonne di base, poi le differenze dall'ultima lettura, poi i dati del server. */
    private synchronized ExecutionResult.Rows detailed(long start, ServerActivity activity, List<List<String>> rows) {
        List<ServerActivity.SessionColumn> extra = activity.sessionColumns();
        List<ColumnInfo> columns = baseColumns();
        for (var c : extra) {
            if (c.cumulative()) {
                String key = "features.sessions.col.delta." + c.name();
                columns.add(new ColumnInfo(I18n.t(key), "rank", Types.NUMERIC));
            }
        }
        for (var c : extra) {
            if (c != ServerActivity.SessionColumn.SINCE) {
                String key = "features.sessions.col." + c.name();
                String text = I18n.t(key);
                columns.add(new ColumnInfo(text, c.groupable() ? "group" : c.occupation() ? "rank" : "text",
                        Types.VARCHAR));
            }
        }
        int since = extra.indexOf(ServerActivity.SessionColumn.SINCE);
        String missing = I18n.t("features.sessions.unavailable");
        Map<String, List<BigDecimal>> now = new HashMap<>();
        List<List<Object>> out = new ArrayList<>(rows.size());
        for (List<String> r : rows) {
            String session = r.get(0) + "/" + (since < 0 ? "" : r.get(7 + since));
            List<Object> line = new ArrayList<>(r.subList(0, 7));
            List<BigDecimal> counters = new ArrayList<>();
            for (int i = 0; i < extra.size(); i++) {
                if (extra.get(i).cumulative()) {
                    BigDecimal value = SessionActivity.number(r.get(7 + i));
                    List<BigDecimal> before = previous.get(session);
                    BigDecimal delta = SessionActivity.delta(before == null ? null : before.get(counters.size()), value);
                    line.add(delta == null ? missing : delta.toPlainString());
                    counters.add(value);
                }
            }
            for (int i = 0; i < extra.size(); i++) {
                if (i != since) {
                    line.add(r.get(7 + i) == null ? missing : r.get(7 + i));
                }
            }
            now.put(session, counters);
            out.add(line);
        }
        previous = now;
        return result(start, columns, out);
    }

    private ExecutionResult.Rows result(long start, List<ColumnInfo> columns, List<List<Object>> rows) {
        return new ExecutionResult.Rows(plugin.sessionsQuery().orElse(""), StatementKind.QUERY,
                Duration.ofNanos(System.nanoTime() - start), List.of(), columns, rows, false);
    }

    @Override
    public String notice() {
        return limited;
    }

    @Override
    public boolean hasPlan() {
        return plugin.serverActivity().isPresent();
    }

    @Override
    public CompletableFuture<String> plan(String id) {
        return metadata().thenCompose(m -> m.query(plugin.serverActivity().orElseThrow().sessionPlanSql(id), 5000))
                .thenApply(rows -> planText(rows.rows()));
    }

    /** Il piano come testo, una riga per passo. */
    public static String planText(List<List<String>> rows) {
        if (rows.isEmpty()) {
            return I18n.t("features.sessions.noPlan");
        }
        return rows.stream().map(r -> r.stream().map(v -> v == null ? "" : v)
                .collect(java.util.stream.Collectors.joining("  "))).collect(java.util.stream.Collectors.joining("\n"));
    }

    private static ColumnInfo col(String key) {
        return new ColumnInfo(I18n.t(key), "text", Types.VARCHAR);
    }

    private static ColumnInfo group(String key) {
        return new ColumnInfo(I18n.t(key), "group", Types.VARCHAR);
    }

    @Override
    public Optional<String> idColumn() {
        return Optional.of(I18n.t("features.sessions.col.id"));
    }

    @Override
    public CompletableFuture<Void> cancel(String id) {
        return metadata().thenCompose(m -> m.cancelSession(id));
    }

    @Override
    public CompletableFuture<Void> terminate(String id) {
        return metadata().thenCompose(m -> m.terminateSession(id));
    }

    @Override
    public boolean canCancel(String id) {
        return available(() -> plugin.cancelSessionSql(id));
    }

    @Override
    public boolean canTerminate(String id) {
        return available(() -> plugin.terminateSessionSql(id));
    }

    /**
     * Vero se il plugin ha un'istruzione per quella sessione. Si chiede sempre
     * con l'identificatore letto dal server: ogni database ha la sua forma, e
     * uno di esempio farebbe fallire quelli che la controllano.
     */
    private static boolean available(Supplier<Optional<String>> command) {
        try {
            return command.get().isPresent();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
