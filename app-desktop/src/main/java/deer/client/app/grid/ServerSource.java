package deer.client.app.grid;

import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.RowSink;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * Da dove vengono le righe della griglia, quando si può chiedere di nuovo al
 * server: la query completa (senza il limite delle pagine), il plugin che
 * scrive l'SQL nel dialetto del database e chi la esegue. L'analisi dei
 * risultati la usa per aggregare, profilare o rileggere le geometrie
 * sull'intero risultato, mostrando prima l'SQL.
 *
 * @param query la query che ha prodotto il risultato
 * @param plugin il dialetto
 * @param runner esegue una lettura e restituisce colonne e righe
 */
public record ServerSource(String query, DatabasePlugin plugin, Function<String, CompletableFuture<Rows>> runner) {
    /** Righe massime che una lettura dell'analisi chiede al server. */
    public static final int MAX_ROWS = 10_000;

    /** Le righe lette. */
    public record Rows(List<ColumnInfo> columns, List<List<Object>> rows) {}

    /** Nessuna parte è {@code null}. */
    public ServerSource {
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(runner, "runner");
    }

    /**
     * Una sorgente che esegue le letture sulla sessione con
     * {@link DatabaseSession#stream}: le stesse conferme di ogni lettura e
     * nessun cursore lasciato aperto. Solo per una query che legge e basta:
     * per un'istruzione che modifica (anche se restituisce righe, come un
     * {@code INSERT … RETURNING}) restituisce {@code null}, perché la query
     * non si deve mai rieseguire.
     */
    public static ServerSource of(String query, DatabaseSession session, ExecutionOptions options) {
        if (query == null || deer.client.sql.SqlClassifier.classify(query) != deer.client.sql.StatementKind.QUERY) {
            return null;
        }
        return new ServerSource(query, session.plugin(), sql -> {
            Collector sink = new Collector();
            return session.stream(sql, options, sink).thenApply(n -> new Rows(sink.columns, sink.rows));
        });
    }

    /** Esegue una lettura. */
    public CompletableFuture<Rows> run(String sql) {
        return runner.apply(sql);
    }

    private static final class Collector implements RowSink {
        private List<ColumnInfo> columns = List.of();
        private final List<List<Object>> rows = new ArrayList<>();

        @Override
        public void start(List<ColumnInfo> cols) {
            this.columns = List.copyOf(cols);
        }

        @Override
        public void row(List<Object> values) {
            rows.add(new ArrayList<>(values));
        }

        @Override
        public void end() {
            // Niente da chiudere: le righe restano in memoria.
        }
    }
}
