package deer.client.engine;

import deer.client.db.DatabaseException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Le letture del recupero: su una connessione laterale, mai su quella dell'editor. */
public final class RecoveryReads {
    /** Righe massime tenute per la griglia. */
    public static final int MAX_ROWS = 1000;

    private RecoveryReads() {}

    /** Una lettura su una connessione aperta. */
    public interface Body<T> {
        T read(Connection connection) throws SQLException;
    }

    /**
     * Righe lette: il testo di ogni valore e il valore, per ridarlo come parametro.
     *
     * @param truncated vero se ce n'erano altre
     */
    public record Grid(List<String> columns, List<List<String>> texts, List<List<Object>> values, boolean truncated) {}

    public static <T> CompletableFuture<T> read(DatabaseSession session, Body<T> body) {
        CompletableFuture<T> out = new CompletableFuture<>();
        Thread.ofVirtual().name("recupero").start(() -> {
            T result;
            try (SideConnection.Lease lease = session.leaseSideConnection()) {
                try {
                    result = body.read(lease.connection());
                } catch (SQLException | RuntimeException e) {
                    lease.failed(e);
                    throw e;
                }
            } catch (SQLException e) {
                out.completeExceptionally(new CompletionException(DatabaseException.of(e)));
                return;
            } catch (DatabaseException | RuntimeException e) {
                out.completeExceptionally(new CompletionException(e));
                return;
            }
            out.complete(result);
        });
        return out;
    }

    public static CompletableFuture<Grid> grid(DatabaseSession session, String sql, List<Object> params) {
        return read(session, connection -> {
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                for (int i = 0; i < params.size(); i++) {
                    ps.setObject(i + 1, params.get(i));
                }
                ps.setMaxRows(MAX_ROWS + 1);
                try (ResultSet rs = ps.executeQuery()) {
                    List<String> columns = new ArrayList<>();
                    int count = rs.getMetaData().getColumnCount();
                    for (int i = 1; i <= count; i++) {
                        columns.add(rs.getMetaData().getColumnLabel(i));
                    }
                    List<List<String>> texts = new ArrayList<>();
                    List<List<Object>> values = new ArrayList<>();
                    while (texts.size() < MAX_ROWS && rs.next()) {
                        List<String> text = new ArrayList<>(count);
                        List<Object> value = new ArrayList<>(count);
                        for (int i = 1; i <= count; i++) {
                            value.add(rs.getObject(i));
                            text.add(rs.getString(i));
                        }
                        texts.add(Collections.unmodifiableList(text));
                        values.add(Collections.unmodifiableList(value));
                    }
                    return new Grid(columns, texts, values, texts.size() == MAX_ROWS && rs.next());
                }
            }
        });
    }
}
