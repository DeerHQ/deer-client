package deer.client.db;

import deer.client.sql.StatementKind;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Esito di un'istruzione eseguita. */
public sealed interface ExecutionResult {
    String sql();

    StatementKind kind();

    Duration elapsed();

    List<String> warnings();

    /**
     * Gli altri risultati della stessa istruzione, nell'ordine in cui il server li ha dati: un lotto di
     * SQL Server con un {@code DECLARE} contiene più istruzioni. Di solito non ce ne sono. Nessuno ha un
     * cursore: con {@link Rows#hasMore()} vero le righe di troppo non si possono più chiedere.
     */
    default List<ExecutionResult> following() {
        return List.of();
    }

    /**
     * Un'istruzione che restituisce righe. Le righe arrivano a pagine: le
     * altre si chiedono con {@code fetchMore} finché {@link #hasMore()} è vero.
     *
     * @param columns le colonne, com'erano note quando la prima pagina è stata letta
     * @param fullColumns le stesse colonne con il nome del tipo e la tabella
     *     d'origine completi. È già finita, con {@code columns}, salvo quando
     *     chi esegue ha chiesto di non aspettare i metadati che costano un
     *     viaggio al server: allora finisce poco dopo la prima pagina. Non
     *     fallisce mai: se il resto non si riesce a leggere dà {@code columns}
     * @param cursor il cursore da cui si leggono le pagine successive di
     *     questo risultato, per chi le chiede a nome suo e non «dell'ultimo
     *     risultato»; 0 se non ce n'è uno, perché il risultato è finito
     *     o perché chi l'ha letto non tiene cursori
     * @param origin la tabella letta, stabilita al momento della lettura sulla stessa sessione; {@code null}
     *     se non è stata chiesta o non si sa: il risultato allora non si modifica
     */
    record Rows(String sql, StatementKind kind, Duration elapsed, List<String> warnings, List<ColumnInfo> columns,
            List<List<Object>> rows, boolean hasMore, CompletableFuture<List<ColumnInfo>> fullColumns, long cursor,
            TableOrigin origin, List<ExecutionResult> following) implements ExecutionResult {
        /** Un risultato solo. */
        public Rows(String sql, StatementKind kind, Duration elapsed, List<String> warnings,
                List<ColumnInfo> columns, List<List<Object>> rows, boolean hasMore,
                CompletableFuture<List<ColumnInfo>> fullColumns, long cursor, TableOrigin origin) {
            this(sql, kind, elapsed, warnings, columns, rows, hasMore, fullColumns, cursor, origin, List.of());
        }

        /** Lo stesso risultato, seguito da altri. */
        public Rows withFollowing(List<ExecutionResult> others) {
            return new Rows(sql, kind, elapsed, warnings, columns, rows, hasMore, fullColumns, cursor, origin,
                    List.copyOf(others));
        }

        /** Un risultato senza la tabella d'origine. */
        public Rows(String sql, StatementKind kind, Duration elapsed, List<String> warnings,
                List<ColumnInfo> columns, List<List<Object>> rows, boolean hasMore,
                CompletableFuture<List<ColumnInfo>> fullColumns, long cursor) {
            this(sql, kind, elapsed, warnings, columns, rows, hasMore, fullColumns, cursor, null);
        }

        /** Lo stesso risultato, con la tabella d'origine. */
        public Rows withOrigin(TableOrigin table) {
            return new Rows(sql, kind, elapsed, warnings, columns, rows, hasMore, fullColumns, cursor, table,
                    following);
        }

        /** Un risultato con le colonne già complete, senza cursore. */
        public Rows(String sql, StatementKind kind, Duration elapsed, List<String> warnings,
                List<ColumnInfo> columns, List<List<Object>> rows, boolean hasMore) {
            this(sql, kind, elapsed, warnings, columns, rows, hasMore, CompletableFuture.completedFuture(columns), 0);
        }

        /** Un risultato senza cursore. */
        public Rows(String sql, StatementKind kind, Duration elapsed, List<String> warnings,
                List<ColumnInfo> columns, List<List<Object>> rows, boolean hasMore,
                CompletableFuture<List<ColumnInfo>> fullColumns) {
            this(sql, kind, elapsed, warnings, columns, rows, hasMore, fullColumns, 0);
        }
    }

    /** Un'istruzione che modifica: il numero di righe toccate, o -1 se il driver non lo dice. */
    record Update(String sql, StatementKind kind, Duration elapsed, List<String> warnings, long count,
            List<ExecutionResult> following) implements ExecutionResult {
        /** Un risultato solo. */
        public Update(String sql, StatementKind kind, Duration elapsed, List<String> warnings, long count) {
            this(sql, kind, elapsed, warnings, count, List.of());
        }
    }
}
