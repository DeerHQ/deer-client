package deer.client.app.admin;

import deer.client.db.history.PerformanceHistory;
import deer.client.db.history.PerformanceHistory.Source;
import deer.client.engine.TextRows;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Function;

/** Le letture della storia: senza una fonte scelta al server non arriva nessuna istruzione. */
public final class HistorySession {
    private static final int MAX_ROWS = 50_000;

    private final PerformanceHistory history;
    private final BiFunction<String, Integer, CompletableFuture<TextRows>> runner;
    private Source source;

    public HistorySession(PerformanceHistory history,
            BiFunction<String, Integer, CompletableFuture<TextRows>> runner) {
        this.history = history;
        this.runner = runner;
    }

    public PerformanceHistory history() {
        return history;
    }

    public Source source() {
        return source;
    }

    /** La fonte da usare: quella scelta, tranne quella con licenza se la policy la vieta. */
    public void choose(Source chosen, boolean licensedForbidden) {
        source = licensedForbidden && chosen == Source.LICENSED ? null : chosen;
    }

    public CompletableFuture<TextRows> read(Function<Source, String> sql) {
        if (source == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("fonte non scelta"));
        }
        return runner.apply(sql.apply(source), MAX_ROWS);
    }
}
