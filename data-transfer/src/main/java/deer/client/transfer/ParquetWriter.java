package deer.client.transfer;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.db.DataFileEngine;
import deer.client.db.DatabasePlugin;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;

/**
 * Scrive un risultato in un file Apache Parquet attraverso un motore locale
 * ({@link DataFileEngine}): le righe passano con lo scrittore in blocco in una
 * tabella d'appoggio del motore, poi {@link DataFileEngine#copyToParquet}
 * scrive il file e la tabella si toglie. Il file si scrive solo a
 * {@link #end()}: un export annullato non lascia un Parquet a metà.
 */
public final class ParquetWriter implements RowWriter {
    private final Connection connection;
    private final DataFileEngine engine;
    private final Path target;
    private final boolean ownsConnection;
    private final EngineTableWriter stage;

    /**
     * @param connection una connessione del motore, su un database d'appoggio
     * @param plugin il plugin del motore
     * @param engine il motore
     * @param target il file Parquet, creato o sostituito
     * @param ownsConnection vero per chiudere la connessione con lo scrittore
     */
    public ParquetWriter(Connection connection, DatabasePlugin plugin, DataFileEngine engine, Path target,
            boolean ownsConnection) {
        this.connection = connection;
        this.engine = engine;
        this.target = target;
        this.ownsConnection = ownsConnection;
        this.stage = new EngineTableWriter(connection, plugin, engine, null,
                "deer_parquet_" + UUID.randomUUID().toString().replace("-", ""));
    }

    @Override
    public void start(List<deer.client.db.ColumnInfo> columns) throws IOException {
        stage.start(columns);
    }

    @Override
    public void row(List<Object> values) throws IOException {
        stage.row(values);
    }

    @Override
    public void end() throws IOException {
        stage.end();
        try (Statement st = connection.createStatement()) {
            st.execute(engine.copyToParquet("SELECT * FROM " + stage.qualifiedTable(), target));
        } catch (SQLException e) {
            throw new ExplainedIOException(Explanation.of(TransferProblem.PARQUET_NOT_WRITTEN, Explanation.detail(e)),
                    e);
        }
    }

    /** Le righe scritte fin qui. */
    public long rows() {
        return stage.rows();
    }

    @Override
    public void close() throws IOException {
        try {
            // La tabella d'appoggio non serve più: non si conferma mai.
            stage.discard();
        } finally {
            if (ownsConnection) {
                try {
                    connection.close();
                } catch (SQLException ignored) {
                    // Il file è già scritto, o l'errore è già stato detto.
                }
            }
        }
    }
}
