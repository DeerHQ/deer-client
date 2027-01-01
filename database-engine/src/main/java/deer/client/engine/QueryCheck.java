package deer.client.engine;

import deer.client.core.Explanation;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExplainedDatabaseException;
import deer.client.engine.trace.TraceMasking;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlScriptSplitter;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Prova una query senza eseguirla: ne chiede al database il piano e le
 * colonne. Accetta una sola istruzione che legge ({@link InstanceQuery#accepts});
 * il resto si rifiuta prima di arrivare al server.
 *
 * <p>Gira sulla connessione laterale della sessione ({@link SideConnection}):
 * una query sbagliata non rovina la transazione aperta nell'editor. Per lo
 * stesso motivo non vede le tabelle temporanee dell'editor.
 */
public final class QueryCheck {
    private static final Logger LOG = LoggerFactory.getLogger(QueryCheck.class);
    private static final int TIMEOUT_SECONDS = 30;

    /**
     * Ciò che il database dice di una query che accetta.
     *
     * @param labels le colonne del piano
     * @param plan le righe del piano, come testo
     * @param columns le colonne che la query restituirebbe; vuoto se qui non si sanno senza eseguirla
     */
    public record Result(List<String> labels, List<List<Object>> plan, Optional<List<ColumnInfo>> columns) {}

    private QueryCheck() {}

    /**
     * @param sql una sola istruzione, che legge
     * @param schemaSql il comando che sceglie lo schema, o {@code null} per quello della connessione
     * @return il piano e le colonne, o l'errore con cui il database rifiuta la query
     */
    public static CompletableFuture<Result> run(DatabaseSession session, String sql, String schemaSql) {
        SqlFlavor flavor = session.plugin().flavor();
        // Tutti e due i controlli: chi divide lo script conosce i blocchi, l'altro non si fa ingannare da un alias.
        if (!InstanceQuery.accepts(sql) || !InstanceQuery.accepts(sql, flavor)
                || new SqlScriptSplitter(flavor).split(sql).size() != 1) {
            return CompletableFuture.failedFuture(new ExplainedDatabaseException(Explanation.of(
                    EngineProblem.COMPARE_ONLY_READS, TraceMasking.carriesSecret(sql) ? "•••" : sql)));
        }
        return aside(session, schemaSql, c -> check(session.plugin(), c, DatabasePlugin.stripTerminator(sql)));
    }

    /**
     * Una lettura breve sulla connessione laterale, nello schema dato: non tocca la transazione dell'editor.
     *
     * @param schemaSql il comando che sceglie lo schema, o {@code null} per quello della connessione
     * @param read ciò che si legge; non deve lasciare una transazione aperta né chiudere la connessione
     */
    public static <T> CompletableFuture<T> aside(DatabaseSession session, String schemaSql,
            MetadataService.ConnectionRead<T> read) {
        CompletableFuture<T> out = new CompletableFuture<>();
        Thread.ofVirtual().name("query-prova").start(() -> {
            try {
                T value;
                try (SideConnection.Lease lease = session.leaseSideConnection()) {
                    try {
                        lease.useSchema(session.plugin(), schemaSql);
                        value = read.read(lease.connection());
                    } catch (SQLException | RuntimeException e) {
                        lease.failed(e);
                        throw e;
                    }
                }
                // Si risponde a connessione già restituita: chi legge subito dopo riusa la stessa.
                out.complete(value);
            } catch (SQLException e) {
                out.completeExceptionally(new CompletionException(DatabaseException.of(e)));
            } catch (DatabaseException | RuntimeException e) {
                out.completeExceptionally(new CompletionException(e));
            }
        });
        return out;
    }

    private static Result check(DatabasePlugin plugin, Connection c, String sql) throws SQLException {
        boolean auto = SideConnection.beginRead(c);
        try {
            List<String> labels = new ArrayList<>();
            List<List<Object>> plan = new ArrayList<>();
            try {
                plan(c, plugin.explain(sql, false), labels, plan);
            } finally {
                for (String after : plugin.explainCleanup(false)) {
                    try (Statement st = c.createStatement()) {
                        st.execute(after);
                    } catch (SQLException e) {
                        LOG.warn("Ripristino dopo il piano non riuscito: {}", e.getMessage());
                    }
                }
            }
            return new Result(List.copyOf(labels), plan, columns(plugin, c, sql));
        } finally {
            if (auto) {
                c.rollback();
                c.setAutoCommit(true);
            }
        }
    }

    private static void plan(Connection c, List<String> statements, List<String> labels, List<List<Object>> plan)
            throws SQLException {
        for (String statement : statements) {
            try (Statement st = c.createStatement()) {
                st.setQueryTimeout(TIMEOUT_SECONDS);
                boolean rows = st.execute(statement);
                if (!rows || !statement.equals(statements.getLast())) {
                    continue;
                }
                try (ResultSet rs = st.getResultSet()) {
                    ResultSetMetaData md = rs.getMetaData();
                    for (int i = 1; i <= md.getColumnCount(); i++) {
                        labels.add(md.getColumnLabel(i));
                    }
                    while (rs.next()) {
                        List<Object> row = new ArrayList<>();
                        for (int i = 1; i <= md.getColumnCount(); i++) {
                            row.add(rs.getString(i));
                        }
                        plan.add(row);
                    }
                }
            }
        }
    }

    private static Optional<List<ColumnInfo>> columns(DatabasePlugin plugin, Connection c, String sql) {
        if (!plugin.describesWithoutRunning()) {
            return Optional.empty();
        }
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ResultSetMetaData md = ps.getMetaData();
            return md == null ? Optional.empty() : Optional.of(DatabaseSession.columns(md, plugin));
        } catch (SQLException | RuntimeException e) {
            // Il piano c'è, quindi la query è valida: il driver può prendere per parametro un operatore con «?».
            LOG.debug("Colonne non lette senza eseguire la query: {}", e.getMessage());
            return Optional.empty();
        }
    }
}
