package deer.client.engine;

import deer.client.db.DatabaseException;
import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Le stime che l'editor chiede prima di eseguire: righe toccate da una
 * modifica e righe di una tabella, con {@link deer.client.db.DatabasePlugin#estimateAffectedRows}
 * e {@link deer.client.db.DatabasePlugin#estimateTableRows}. Girano su una
 * connessione a parte, mai su quella dell'editor: un errore del piano non
 * può rovinare la transazione aperta dell'utente. La connessione a parte si
 * apre alla prima stima e poi si riusa ({@link SideConnection}); le righe di una tabella
 * si tengono per poco ({@link EstimateCache}). Una stima che non riesce
 * è vuota, mai un errore: l'esecuzione va avanti come prima.
 */
public final class ExecutionEstimates {
    private static final Logger LOG = LoggerFactory.getLogger(ExecutionEstimates.class);
    private static final ExecutorService EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    private ExecutionEstimates() {}

    /** Una stima su una connessione a parte. */
    @FunctionalInterface
    private interface Estimate {
        OptionalLong on(Connection connection) throws SQLException;
    }

    /**
     * Le righe che una modifica toccherebbe, secondo il piano.
     *
     * @param session la sessione dell'editor
     * @param sql l'istruzione
     * @return la stima, vuota se il database non la dà
     */
    public static CompletableFuture<OptionalLong> affectedRows(DatabaseSession session, String sql) {
        return estimate(session, c -> session.plugin().estimateAffectedRows(c, sql));
    }

    /**
     * Le righe di una tabella, secondo le statistiche.
     *
     * @param session la sessione dell'editor
     * @param table la tabella
     * @return la stima, vuota se il database non la dà
     */
    public static CompletableFuture<OptionalLong> tableRows(DatabaseSession session, MetaNode table) {
        // Una stima tenuta da poco non costa un viaggio al server.
        String key = (table.schema() == null ? "" : table.schema()) + "\u0000" + table.name();
        OptionalLong kept = session.estimateCache().get(key);
        if (kept.isPresent()) {
            return CompletableFuture.completedFuture(kept);
        }
        return estimate(session, c -> session.plugin().estimateTableRows(c, table))
                .thenApply(rows -> {
                    session.estimateCache().put(key, rows);
                    return rows;
                });
    }

    private static CompletableFuture<OptionalLong> estimate(DatabaseSession session, Estimate estimate) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return session.withSideConnection(estimate::on);
            } catch (SQLException | DatabaseException | RuntimeException e) {
                LOG.debug("Stima non disponibile: {}", e.getMessage());
                return OptionalLong.empty();
            }
        }, EXECUTOR);
    }
}
