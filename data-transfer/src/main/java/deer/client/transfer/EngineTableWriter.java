package deer.client.transfer;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.db.BulkAppender;
import deer.client.db.ColumnInfo;
import deer.client.db.DataFileEngine;
import deer.client.db.DatabasePlugin;
import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

/**
 * Scrive un risultato in una tabella nuova di un motore locale
 * ({@link DataFileEngine}), con il suo scrittore in blocco: niente
 * {@code INSERT}, le righe passano in streaming. La tabella si crea a
 * {@link #start} con i tipi del motore per le colonne del risultato
 * ({@link DataFileEngine#columnType}); se c'era già si sostituisce. Tutto
 * avviene in una transazione, che {@link #close()} conferma dopo
 * {@link #end()} e altrimenti annulla: di una copia interrotta non resta
 * niente, e la tabella di prima è ancora lì. La connessione, in
 * auto-commit, resta di chi la passa.
 */
public final class EngineTableWriter extends AbstractRowWriter {
    private final Connection connection;
    private final DatabasePlugin plugin;
    private final DataFileEngine engine;
    private final String schema;
    private final String table;
    private BulkAppender appender;
    /** Una voce per colonna, {@code null} se non è un numero decimale esatto. */
    private List<ExactDecimals> decimals = List.of();
    private long written;
    private boolean ended;
    private boolean transaction;
    private boolean closed;

    /**
     * @param connection una connessione del motore
     * @param plugin il plugin del motore, per i nomi tra virgolette
     * @param engine il motore
     * @param schema lo schema della tabella, creato se manca; {@code null} per quello corrente
     * @param table il nome della tabella
     */
    public EngineTableWriter(Connection connection, DatabasePlugin plugin, DataFileEngine engine, String schema,
            String table) {
        super(ExportOptions.defaults());
        this.connection = connection;
        this.plugin = plugin;
        this.engine = engine;
        this.schema = schema == null || schema.isBlank() ? null : schema;
        this.table = table;
    }

    /** Il nome della tabella, qualificato e tra virgolette. */
    public String qualifiedTable() {
        return (schema == null ? "" : plugin.quoteIdentifier(schema) + ".") + plugin.quoteIdentifier(table);
    }

    /**
     * Il {@code CREATE TABLE} per le colonne di un risultato. Un numero
     * decimale di cui non si sanno le cifre comincia come testo: il suo tipo
     * si sceglie quando i valori sono tutti scritti.
     *
     * @param columns le colonne
     * @return l'istruzione, senza punto e virgola
     */
    public String createTableSql(List<ColumnInfo> columns) {
        List<String> names = uniqueNames(columns);
        StringBuilder b = new StringBuilder("CREATE TABLE ").append(qualifiedTable()).append(" (");
        for (int i = 0; i < columns.size(); i++) {
            ColumnInfo c = columns.get(i);
            b.append(i > 0 ? ", " : "").append(plugin.quoteIdentifier(names.get(i))).append(' ')
                    .append(startType(c));
        }
        return b.append(')').toString();
    }

    private String startType(ColumnInfo c) {
        if (!ExactDecimals.isExact(c)) {
            return engine.columnType(c.jdbcType(), c.typeName());
        }
        ExactDecimals.Size size = startSize(c);
        return size == null ? textType() : engine.decimalType(size.precision(), size.scale());
    }

    /** Precisione e scala d'origine se il motore le sa tenere, altrimenti {@code null}. */
    private ExactDecimals.Size startSize(ColumnInfo c) {
        ExactDecimals.Size size = ExactDecimals.declared(c);
        return size == null || size.precision() > engine.maxDecimalPrecision() ? null : size;
    }

    private String textType() {
        return engine.columnType(Types.VARCHAR, "");
    }

    /** I nomi delle colonne resi unici: un secondo {@code id} diventa {@code id_2}. */
    static List<String> uniqueNames(List<ColumnInfo> columns) {
        java.util.Set<String> seen = new java.util.HashSet<>();
        List<String> out = new ArrayList<>(columns.size());
        for (ColumnInfo c : columns) {
            String base = c.label() == null || c.label().isBlank() ? "colonna" : c.label();
            String name = base;
            for (int n = 2; !seen.add(name.toLowerCase(java.util.Locale.ROOT)); n++) {
                name = base + "_" + n;
            }
            out.add(name);
        }
        return out;
    }

    @Override
    void writeStart() throws IOException {
        if (columns.isEmpty()) {
            throw new ExplainedIOException(Explanation.of(TransferProblem.NO_COLUMNS));
        }
        try (Statement st = connection.createStatement()) {
            if (schema != null) {
                st.execute("CREATE SCHEMA IF NOT EXISTS " + plugin.quoteIdentifier(schema));
            }
            // Lo schema resta fuori: due copie insieme nello stesso schema nuovo non si ostacolano.
            connection.setAutoCommit(false);
            transaction = true;
            st.execute("DROP TABLE IF EXISTS " + qualifiedTable());
            st.execute(createTableSql(columns));
            List<ExactDecimals> exact = new ArrayList<>(columns.size());
            for (ColumnInfo c : columns) {
                exact.add(ExactDecimals.isExact(c) ? new ExactDecimals(startSize(c)) : null);
            }
            decimals = exact;
            appender = engine.appender(connection, schema, table);
        } catch (SQLException e) {
            throw new ExplainedIOException(Explanation.of(TransferProblem.TABLE_NOT_CREATED, table,
                    Explanation.detail(e)), e);
        }
    }

    @Override
    void writeRow(List<Object> values) throws IOException {
        try {
            // Prima i valori: per un numero che non ci sta exact cambia anche lo scrittore.
            List<Object> row = exact(values);
            appender.row(row);
            written++;
        } catch (SQLException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    /** La riga con i numeri decimali scritti in modo che la loro colonna non li arrotondi. */
    private List<Object> exact(List<Object> values) throws SQLException {
        List<Object> out = values;
        for (int i = 0; i < decimals.size() && i < values.size(); i++) {
            ExactDecimals d = decimals.get(i);
            Object v = values.get(i);
            if (d == null || v == null) {
                continue;
            }
            if (!d.fits(v)) {
                appender.close();
                changeType(i, textType());
                d.relax();
                appender = engine.appender(connection, schema, table);
            }
            if (d.asText()) {
                if (out == values) {
                    out = new ArrayList<>(values);
                }
                out.set(i, d.text(v));
            }
        }
        return out;
    }

    private void changeType(int column, String type) throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.execute("ALTER TABLE " + qualifiedTable() + " ALTER COLUMN "
                    + plugin.quoteIdentifier(uniqueNames(columns).get(column)) + " TYPE " + type);
        }
    }

    /**
     * Il tipo delle colonne passate come testo: decimale se il motore ha
     * abbastanza cifre, {@code DOUBLE} se nessun valore ci perde, altrimenti
     * resta il testo, che è esatto.
     */
    private void chooseTypes() throws SQLException {
        for (int i = 0; i < decimals.size(); i++) {
            ExactDecimals d = decimals.get(i);
            if (d == null || !d.asText()) {
                continue;
            }
            ExactDecimals.Size size = d.exact(engine.maxDecimalPrecision());
            if (size != null) {
                changeType(i, engine.decimalType(size.precision(), size.scale()));
            } else if (d.fitsDouble()) {
                changeType(i, engine.columnType(Types.DOUBLE, ""));
            }
        }
    }

    @Override
    void writeEnd() throws IOException {
        try {
            appender.close();
            chooseTypes();
            ended = true;
        } catch (SQLException e) {
            throw new ExplainedIOException(Explanation.of(TransferProblem.ROWS_NOT_WRITTEN, table,
                    Explanation.detail(e)), e);
        }
    }

    /** Le righe scritte fin qui. */
    public long rows() {
        return written;
    }

    /**
     * Chiude: dopo {@link #end()} conferma la tabella nuova, altrimenti la
     * scarta come {@link #discard()}.
     */
    @Override
    public void close() throws IOException {
        if (closed) {
            return;
        }
        if (!ended) {
            discard();
            return;
        }
        closed = true;
        try {
            connection.commit();
            transaction = false;
            connection.setAutoCommit(true);
        } catch (SQLException e) {
            IOException failure = new ExplainedIOException(Explanation.of(TransferProblem.ROWS_NOT_WRITTEN, table,
                    Explanation.detail(e)), e);
            try {
                rollback();
            } catch (IOException again) {
                failure.addSuppressed(again);
            }
            throw failure;
        }
    }

    /** Chiude senza tenere niente, anche dopo {@link #end()}: la tabella di prima, se c'era, resta com'era. */
    public void discard() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        try {
            if (appender != null && !ended) {
                appender.close();
            }
        } catch (SQLException ignored) {
            // Le righe si scartano comunque.
        }
        rollback();
    }

    private void rollback() throws IOException {
        if (!transaction) {
            return;
        }
        transaction = false;
        try {
            connection.rollback();
            connection.setAutoCommit(true);
        } catch (SQLException e) {
            throw new ExplainedIOException(Explanation.of(TransferProblem.COPY_STOPPED, table, Explanation.detail(e)),
                    e);
        }
    }
}
