package deer.client.app.features;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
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
        return metadata().thenCompose(MetadataService::sessions).thenApply(rows -> {
            List<ColumnInfo> columns = List.of(col("features.sessions.col.id"), col("features.sessions.col.user"),
                    col("features.sessions.col.database"), col("features.sessions.col.state"),
                    col("features.sessions.col.query"), col("features.sessions.col.started"),
                    col("features.sessions.col.wait"));
            List<List<Object>> out = new ArrayList<>(rows.size());
            for (List<String> r : rows) {
                out.add(new ArrayList<>(r));
            }
            return new ExecutionResult.Rows(plugin.sessionsQuery().orElse(""), StatementKind.QUERY,
                    Duration.ofNanos(System.nanoTime() - start), List.of(), columns, out, false);
        });
    }

    private static ColumnInfo col(String key) {
        return new ColumnInfo(I18n.t(key), "text", Types.VARCHAR);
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
