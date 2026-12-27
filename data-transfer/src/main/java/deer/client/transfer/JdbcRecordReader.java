package deer.client.transfer;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import java.io.IOException;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Il risultato di una query come record di testo, per l'import: serve ai
 * formati che legge un motore locale, come Parquet. Il primo record è
 * l'intestazione; i valori diventano testo come li scrive il driver
 * ({@code toString}), {@code null} resta {@code null}. Chiudere il lettore
 * chiude il risultato e l'istruzione, non la connessione.
 */
public final class JdbcRecordReader implements RecordReader {
    private final Statement statement;
    private final ResultSet rs;
    private final int width;
    private List<String> header;
    private long row;

    /**
     * Esegue la query.
     *
     * @param statement l'istruzione con cui eseguirla; la chiude il lettore
     * @param sql la query
     * @throws SQLException se la query non riesce
     */
    public JdbcRecordReader(Statement statement, String sql) throws SQLException {
        this.statement = statement;
        this.rs = statement.executeQuery(sql);
        ResultSetMetaData md = rs.getMetaData();
        width = md.getColumnCount();
        List<String> h = new ArrayList<>(width);
        for (int i = 1; i <= width; i++) {
            h.add(md.getColumnLabel(i));
        }
        header = h;
    }

    @Override
    public List<String> next() throws IOException {
        if (header != null) {
            List<String> h = header;
            header = null;
            return h;
        }
        try {
            if (!rs.next()) {
                return null;
            }
            row++;
            List<String> out = new ArrayList<>(width);
            for (int i = 1; i <= width; i++) {
                Object v = rs.getObject(i);
                out.add(v == null ? null : v instanceof byte[] b ? "0x" + java.util.HexFormat.of().formatHex(b)
                        : v.toString());
            }
            return out;
        } catch (SQLException e) {
            throw new ExplainedIOException(Explanation.of(TransferProblem.READ_FAILED, row + 1, Explanation.detail(e)),
                    e);
        }
    }

    @Override
    public long lineNumber() {
        return row;
    }

    @Override
    public void close() throws IOException {
        try {
            rs.close();
            statement.close();
        } catch (SQLException e) {
            throw new IOException(e.getMessage(), e);
        }
    }
}
