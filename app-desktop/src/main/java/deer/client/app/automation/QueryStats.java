package deer.client.app.automation;

import deer.client.analysis.querystats.QueryStatsSettings;
import deer.client.analysis.querystats.QueryStatsStore;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.db.DatabaseException;
import deer.client.db.admin.QueryHistory;
import deer.client.db.admin.SlowQueries;
import deer.client.engine.DatabaseSession;
import deer.client.engine.MetadataService;
import deer.client.engine.TextRows;
import java.io.IOException;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Le fotografie dei contatori delle query: solo per le connessioni accese, e solo mentre l'app è aperta. */
public final class QueryStats {
    private static final Logger LOG = LoggerFactory.getLogger(QueryStats.class);

    private final AppContext app;
    private final QueryStatsSettings settings;
    private final Executor workers;
    private final Set<String> busy = ConcurrentHashMap.newKeySet();
    private QueryStatsStore store;

    QueryStats(AppContext app, Executor workers) {
        this.app = app;
        this.workers = workers;
        this.settings = new QueryStatsSettings(app.platform().directories().config());
    }

    public QueryStatsSettings settings() {
        return settings;
    }

    /** Il file locale, aperto alla prima richiesta: non dal thread JavaFX. */
    public synchronized QueryStatsStore store() throws SQLException {
        if (store == null) {
            store = new QueryStatsStore(app.platform().directories().data());
        }
        return store;
    }

    /** Fotografa le connessioni aperte e accese a cui è passato l'intervallo. */
    void tick() {
        workers.execute(() -> {
            try {
                QueryStatsSettings.Document d = settings.read();
                for (String id : d.enabled()) {
                    var session = app.sessions().session(id);
                    // Mezzo minuto di margine: il controllo passa una volta al minuto.
                    if (session.isPresent() && store().last(id).map(at -> Duration.between(at, Instant.now())
                            .compareTo(Duration.ofSeconds(d.minutes() * 60L - 30)) >= 0).orElse(true)) {
                        take(session.get());
                    }
                }
            } catch (IOException | SQLException e) {
                LOG.warn("Fotografie delle query: {}", e.getMessage());
            }
        });
    }

    /** Fa una fotografia adesso; falso se ne sta già facendo una o il motore non dà i contatori. */
    public CompletableFuture<Boolean> take(DatabaseSession session) {
        String id = session.profile().id();
        var admin = session.plugin().admin();
        var history = admin.queryHistory();
        if (history.isEmpty() || !busy.add(id)) {
            return CompletableFuture.completedFuture(false);
        }
        QueryHistory h = history.get();
        String precheck = admin.slowQueries().map(SlowQueries::precheckSql).orElse("");
        CompletableFuture<Boolean> work = CompletableFuture.supplyAsync(() -> {
            try {
                return session.metadata();
            } catch (DatabaseException e) {
                throw new CompletionException(e);
            }
        }, workers).thenCompose(m -> available(m, precheck).thenCompose(ok -> !ok
                ? CompletableFuture.completedFuture(false)
                : m.query(h.startSql(), 1).thenCompose(start -> m.query(h.countersSql(), QueryHistory.MAX_COUNTERS)
                        .thenApplyAsync(rows -> save(session, start, rows), workers))));
        return work.whenComplete((ok, e) -> {
            busy.remove(id);
            if (e != null) {
                LOG.warn("Fotografia delle query di {} non registrata: {}", session.profile().name(), Fx.message(e));
            }
        });
    }

    private static CompletableFuture<Boolean> available(MetadataService m, String precheck) {
        return precheck.isEmpty() ? CompletableFuture.completedFuture(true)
                : m.query(precheck, 1).thenApply(r -> r.rows().isEmpty() || r.rows().getFirst().getFirst() == null);
    }

    private boolean save(DatabaseSession session, TextRows start, TextRows rows) {
        try {
            record(store(), settings.read(), session, start, rows);
            return true;
        } catch (IOException | SQLException e) {
            throw new CompletionException(e);
        }
    }

    /** Scrive una fotografia nel file locale e toglie ciò che supera durata e spazio; anche per la riga di comando. */
    public static void record(QueryStatsStore store, QueryStatsSettings.Document limits, DatabaseSession session,
            TextRows start, TextRows rows) throws SQLException {
        List<QueryStatsStore.Read> reads = new ArrayList<>();
        for (List<String> r : rows.rows()) {
            if (r.get(1) != null) {
                reads.add(new QueryStatsStore.Read(text(r.get(0)), r.get(1), (long) number(r.get(2)),
                        number(r.get(3)), (long) number(r.get(4)), text(r.get(5)), text(r.get(6))));
            }
        }
        long serverStart = start.rows().isEmpty() ? 0 : (long) number(start.rows().getFirst().getFirst());
        store.record(session.profile().id(), Instant.now(), serverStart,
                rows.rows().size() >= QueryHistory.MAX_COUNTERS, reads, session.plugin().flavor());
        store.prune(Instant.now(), limits.days(), limits.megabytes() * 1_000_000L);
    }

    /** Un testo letto dal server, vuoto se manca. */
    public static String text(String value) {
        return value == null ? "" : value;
    }

    /** Un numero letto dal server, 0 se manca. */
    public static double number(String value) {
        try {
            return value == null || value.isBlank() ? 0 : Double.parseDouble(value.strip());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    synchronized void close() {
        if (store != null) {
            QueryStatsStore open = store;
            Thread.ofPlatform().daemon().name("deer-querystats-close").start(() -> {
                try {
                    open.close();
                } catch (SQLException e) {
                    LOG.debug("Fotografie delle query: {}", e.getMessage());
                }
            });
        }
    }
}
