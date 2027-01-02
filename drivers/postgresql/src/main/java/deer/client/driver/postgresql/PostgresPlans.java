package deer.client.driver.postgresql;

import deer.client.core.ExplainedSQLException;
import deer.client.core.Explanation;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.advisor.HypotheticalPlan;
import deer.client.db.advisor.PlanStep;
import deer.client.db.advisor.QueryPlans;
import deer.client.db.advisor.StructureAdvice;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * I piani di PostgreSQL per il consigliere: {@code EXPLAIN (VERBOSE, FORMAT
 * JSON)}, con {@code ANALYZE, BUFFERS} per misurare davvero, dentro una
 * transazione che viene sempre annullata. Una query con i segnaposto
 * {@code $1}, come quelle di {@code pg_stat_statements}, si prepara e se ne
 * legge il piano generico ({@code plan_cache_mode = force_generic_plan}, da
 * PostgreSQL 12): vale per qualunque valore, e non si può misurare.
 *
 * <p>La prova ipotetica usa l'estensione {@code hypopg}, se è installata nel
 * database: l'indice esiste solo per questa connessione e solo per
 * {@code EXPLAIN}, non occupa spazio e non blocca nessuno; viene tolto alla
 * fine in ogni caso.
 */
final class PostgresPlans implements QueryPlans {
    private static final int PLAN_SECONDS = 30;
    private static final int MEASURE_SECONDS = 120;
    /** Il nome dell'istruzione preparata che serve a spiegare una query con i segnaposto. */
    private static final String PREPARED = "deer_client_consigliere";

    private final PostgresPlugin plugin;

    PostgresPlans(PostgresPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public java.util.Optional<String> structureScript(StructureAdvice.Kind kind, String table, String query) {
        return java.util.Optional.ofNullable(switch (kind) {
            case SUMMARY_VIEW -> "CREATE MATERIALIZED VIEW mv_summary AS\n" + query + ";";
            case PARTITION -> "CREATE TABLE " + table + "_partitioned (LIKE " + table
                    + " INCLUDING ALL) PARTITION BY RANGE (<column>);";
            case COLUMNSTORE -> null;
        });
    }

    @Override
    public PlanStep plan(Connection connection, String sql, boolean measure) throws SQLException {
        return inRollback(connection, () -> explain(connection, sql, measure));
    }

    private PlanStep explain(Connection connection, String sql, boolean measure) throws SQLException {
        String statement = DatabasePlugin.stripTerminator(sql);
        if (!hasPlaceholders(statement)) {
            return read(connection, "EXPLAIN (VERBOSE, FORMAT JSON" + (measure ? ", ANALYZE, BUFFERS" : "") + ") "
                    + statement, measure);
        }
        if (measure) {
            throw new ExplainedSQLException(Explanation.of(PgProblem.PLACEHOLDERS));
        }
        // Senza valori il piano è quello generico di un'istruzione preparata: vale per qualunque valore.
        try (Statement st = connection.createStatement()) {
            st.execute("PREPARE " + PREPARED + " AS " + statement);
            int parameters = 0;
            try (ResultSet rs = st.executeQuery("SELECT cardinality(parameter_types) FROM pg_prepared_statements "
                    + "WHERE name = '" + PREPARED + "'")) {
                if (rs.next()) {
                    parameters = rs.getInt(1);
                }
            }
            st.execute("SET LOCAL plan_cache_mode = force_generic_plan");
            String values = parameters == 0 ? "" : "(" + String.join(", ", java.util.Collections.nCopies(parameters,
                    "NULL")) + ")";
            return read(connection, "EXPLAIN (VERBOSE, FORMAT JSON) EXECUTE " + PREPARED + values, false);
        } finally {
            // L'istruzione preparata vive nella connessione, non nella transazione: si toglie a parte.
            connection.rollback();
            try (Statement st = connection.createStatement()) {
                st.execute("DEALLOCATE " + PREPARED);
            } catch (SQLException notPrepared) {
                connection.rollback();
            }
        }
    }

    private static PlanStep read(Connection connection, String explain, boolean measure) throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.setQueryTimeout(measure ? MEASURE_SECONDS : PLAN_SECONDS);
            try (ResultSet rs = st.executeQuery(explain)) {
                StringBuilder json = new StringBuilder();
                while (rs.next()) {
                    json.append(rs.getString(1));
                }
                return PostgresPlanReader.read(json.toString());
            }
        }
    }

    @Override
    public OptionalLong tableRows(Connection connection, MetaNode table) throws SQLException {
        return PostgresExecution.tableRows(connection, table, plugin.qualified(table));
    }

    @Override
    public Optional<HypotheticalPlan> planWithIndex(Connection connection, String sql, String createIndexSql)
            throws SQLException {
        if (!hypopgInstalled(connection)) {
            return Optional.empty();
        }
        try {
            return Optional.of(inRollback(connection, () -> {
                long oid;
                String name;
                try (PreparedStatement ps = connection.prepareStatement(
                        "SELECT indexrelid, indexname FROM hypopg_create_index(?)")) {
                    ps.setString(1, DatabasePlugin.stripTerminator(createIndexSql));
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new ExplainedSQLException(Explanation.of(PgProblem.NO_HYPOTHETICAL_INDEX));
                        }
                        oid = rs.getLong(1);
                        name = rs.getString(2);
                    }
                }
                PlanStep plan = explain(connection, sql, false);
                long bytes = -1;
                try (PreparedStatement ps = connection.prepareStatement("SELECT hypopg_relation_size(?::oid)")) {
                    ps.setLong(1, oid);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            bytes = rs.getLong(1);
                        }
                    }
                }
                return new HypotheticalPlan(plan, uses(plan, name), bytes);
            }));
        } finally {
            // Gli indici ipotetici vivono nella connessione, non nella transazione: si tolgono a parte.
            inRollback(connection, () -> {
                try (Statement st = connection.createStatement()) {
                    st.execute("SELECT hypopg_reset()");
                }
                return null;
            });
        }
    }

    @Override
    public String hypotheticalHelp() {
        return "Per provare un indice senza crearlo serve l'estensione hypopg: va installata sul server (il "
                + "pacchetto si chiama di solito postgresql-<versione>-hypopg) e accesa in questo database con "
                + "CREATE EXTENSION hypopg;";
    }

    @Override
    public String refreshStatisticsSql(MetaNode table) {
        return "ANALYZE " + plugin.qualified(table) + ";";
    }

    @Override
    public String sortMemoryHelp() {
        return "La memoria di un ordinamento è work_mem: si alza per la sola sessione con SET work_mem = '64MB'; "
                + "e vale per ogni ordinamento di ogni connessione, quindi sul server va alzata con prudenza.";
    }

    private static boolean hypopgInstalled(Connection connection) throws SQLException {
        return inRollback(connection, () -> {
            try (Statement st = connection.createStatement();
                    ResultSet rs = st.executeQuery("SELECT 1 FROM pg_extension WHERE extname = 'hypopg'")) {
                return rs.next();
            }
        });
    }

    private static boolean uses(PlanStep step, String index) {
        return step.index().equals(index) || step.children().stream().anyMatch(c -> uses(c, index));
    }

    /** Vero se l'istruzione ha segnaposto {@code $n} fuori da testi e commenti. */
    static boolean hasPlaceholders(String sql) {
        for (Token t : new SqlLexer(SqlFlavor.POSTGRESQL).tokenize(sql)) {
            if (t.type() != TokenType.STRING && t.type() != TokenType.COMMENT
                    && t.type() != TokenType.QUOTED_IDENTIFIER && t.text().matches("\\$\\d+")) {
                return true;
            }
        }
        return false;
    }

    @FunctionalInterface
    private interface Work<T> {
        T run() throws SQLException;
    }

    /** Esegue il lavoro in una transazione che viene annullata, e lascia la connessione com'era. */
    private static <T> T inRollback(Connection connection, Work<T> work) throws SQLException {
        boolean auto = connection.getAutoCommit();
        if (auto) {
            connection.setAutoCommit(false);
        }
        try {
            return work.run();
        } finally {
            try {
                connection.rollback();
            } finally {
                if (auto) {
                    connection.setAutoCommit(true);
                }
            }
        }
    }
}
