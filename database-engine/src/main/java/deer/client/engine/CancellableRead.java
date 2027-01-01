package deer.client.engine;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Una lettura sulla connessione dei metadati che si può interrompere e ha un limite di tempo. */
public final class CancellableRead {
    private final CompletableFuture<TextRows> result;
    private volatile Statement running;
    private volatile boolean cancelled;

    private CancellableRead(MetadataService metadata, String sql, int maxRows, int timeoutSeconds) {
        result = metadata.read((connection, plugin) -> {
            if (cancelled) {
                throw new SQLException("Lettura annullata.");
            }
            try (Statement st = connection.createStatement()) {
                running = st;
                st.setQueryTimeout(timeoutSeconds);
                st.setMaxRows(maxRows);
                try (ResultSet rs = st.executeQuery(sql)) {
                    int n = rs.getMetaData().getColumnCount();
                    List<String> columns = new ArrayList<>(n);
                    for (int i = 1; i <= n; i++) {
                        columns.add(rs.getMetaData().getColumnLabel(i));
                    }
                    List<List<String>> rows = new ArrayList<>();
                    while (!cancelled && rows.size() < maxRows && rs.next()) {
                        List<String> row = new ArrayList<>(n);
                        for (int i = 1; i <= n; i++) {
                            row.add(rs.getString(i));
                        }
                        rows.add(java.util.Collections.unmodifiableList(row));
                    }
                    if (cancelled) {
                        throw new CompletionException(new java.util.concurrent.CancellationException());
                    }
                    return new TextRows(columns, rows);
                }
            } finally {
                running = null;
            }
        });
    }

    /** Avvia la lettura. Solo per query di lettura scritte dall'applicazione. */
    public static CancellableRead start(MetadataService metadata, String sql, int maxRows, int timeoutSeconds) {
        return new CancellableRead(metadata, sql, maxRows, timeoutSeconds);
    }

    public CompletableFuture<TextRows> result() {
        return result;
    }

    /** Interrompe la lettura, anche mentre il server lavora. */
    public void cancel() {
        cancelled = true;
        Statement st = running;
        if (st != null) {
            CompletableFuture.runAsync(() -> {
                try {
                    st.cancel();
                } catch (SQLException e) {
                    // La lettura era già finita.
                }
            });
        }
    }
}
