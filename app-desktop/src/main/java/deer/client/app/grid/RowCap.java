package deer.client.app.grid;

import deer.client.db.ExecutionResult;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Il tetto di righe di un risultato. Chi legge chiede al server {@link #query()} righe, una più del
 * tetto: se quella in più c'è, la griglia si ferma al tetto e sa che il risultato non è completo.
 */
public final class RowCap {
    private final int limit;
    private int loaded;
    private volatile boolean reached;

    /** @param limit le righe da mostrare, al più */
    public RowCap(int limit) {
        this.limit = limit;
    }

    /** Le righe da chiedere al server. */
    public int query() {
        return limit + 1;
    }

    /** Le righe mostrate, al più. */
    public int limit() {
        return limit;
    }

    /** Vero se il server ha altre righe oltre il tetto. */
    public boolean reached() {
        return reached;
    }

    /** La pagina senza le righe oltre il tetto; dopo il tetto non ce ne sono altre. */
    public synchronized ExecutionResult.Rows cut(ExecutionResult.Rows page) {
        int room = limit - loaded;
        int given = page.rows().size();
        loaded += Math.min(room, given);
        if (given < room || given == room && !page.hasMore()) {
            return page;
        }
        reached = true;
        List<List<Object>> kept = given == room ? page.rows() : List.copyOf(page.rows().subList(0, room));
        return new ExecutionResult.Rows(page.sql(), page.kind(), page.elapsed(), page.warnings(), page.columns(), kept,
                false, page.fullColumns(), page.cursor(), page.origin());
    }

    /** Le pagine di {@code source} fino al tetto: lì la sorgente si chiude. */
    public ResultPager.Source pages(ResultPager.Source source) {
        return new ResultPager.Source() {
            @Override
            public CompletableFuture<ExecutionResult.Rows> next(int rows) {
                return source.next(rows).thenApply(page -> {
                    ExecutionResult.Rows kept = cut(page);
                    if (reached) {
                        source.close();
                    }
                    return kept;
                });
            }

            @Override
            public void close() {
                source.close();
            }

            @Override
            public boolean wholeResultInDriver() {
                return source.wholeResultInDriver();
            }

            @Override
            public CompletableFuture<Void> wholeResultLater() {
                return source.wholeResultLater();
            }
        };
    }
}
