package deer.client.driver.oracle;

import deer.client.core.ExplainedSQLException;
import deer.client.core.Explanation;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.advisor.InvisibleIndexes;
import deer.client.db.advisor.PlanStep;
import deer.client.db.advisor.QueryPlans;
import deer.client.db.advisor.StructureAdvice;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * I piani di Oracle per il consigliere: {@code EXPLAIN PLAN} e poi le righe di
 * {@code PLAN_TABLE}, che ogni utente ha senza permessi in più. La query non
 * viene eseguita e i segnaposto ({@code :1}) non chiedono un valore.
 *
 * <p>{@code EXPLAIN PLAN} scrive in {@code PLAN_TABLE}: la transazione si
 * annulla alla fine, e con lei le righe scritte.
 */
final class OraclePlans implements QueryPlans {
    private static final int PLAN_SECONDS = 30;
    private static final int MEASURE_SECONDS = 300;
    /** Il piano dell'ultima istruzione di questa sessione, con i numeri veri. */
    private static final String MEASURED = "SELECT p.id, p.parent_id, p.operation, p.options, p.object_owner, "
            + "p.object_name, p.object_alias, p.cost, p.cardinality, p.access_predicates, p.filter_predicates, "
            + "p.other_xml, p.last_output_rows, p.last_starts, p.last_elapsed_time, p.last_execution, "
            + "p.last_memory_used FROM v$sql_plan_statistics_all p WHERE (p.sql_id, p.child_number) = "
            + "(SELECT prev_sql_id, prev_child_number FROM v$session WHERE sid = SYS_CONTEXT('USERENV', 'SID')) "
            + "ORDER BY p.id";

    private final OraclePlugin plugin;

    OraclePlans(OraclePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public List<Hinted> hintVariants(String sql) {
        var select = java.util.regex.Pattern.compile("(?i)^\\s*select\\b").matcher(sql);
        if (!select.find() || sql.contains("/*+")) {
            return List.of();
        }
        return java.util.stream.Stream.of("FIRST_ROWS(100)", "ALL_ROWS", "ORDERED", "NO_QUERY_TRANSFORMATION",
                        "OPT_PARAM('optimizer_index_cost_adj' 10)")
                .map(h -> new Hinted(h, sql.substring(0, select.end()) + " /*+ " + h + " */"
                        + sql.substring(select.end())))
                .toList();
    }

    @Override
    public java.util.Optional<String> structureScript(StructureAdvice.Kind kind, String table, String query) {
        return java.util.Optional.ofNullable(switch (kind) {
            case SUMMARY_VIEW -> "CREATE MATERIALIZED VIEW mv_summary\nREFRESH COMPLETE ON DEMAND AS\n" + query + ";";
            case PARTITION -> "ALTER TABLE " + table
                    + " MODIFY\n  PARTITION BY RANGE (<column>) INTERVAL (NUMTOYMINTERVAL(1, 'MONTH'))\n"
                    + "  (PARTITION p0 VALUES LESS THAN (<first value>)) ONLINE;";
            case COLUMNSTORE -> null;
        });
    }

    @Override
    public boolean structureLicensed(StructureAdvice.Kind kind) {
        return kind == StructureAdvice.Kind.PARTITION;
    }

    @Override
    public PlanStep plan(Connection connection, String sql, boolean measure) throws SQLException {
        if (measure) {
            return measured(connection, DatabasePlugin.stripTerminator(sql));
        }
        boolean auto = connection.getAutoCommit();
        if (auto) {
            connection.setAutoCommit(false);
        }
        try {
            return explain(connection, DatabasePlugin.stripTerminator(sql));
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

    private static PlanStep explain(Connection connection, String sql) throws SQLException {
        // STATEMENT_ID ha 30 caratteri; un nome nuovo ogni volta, per non leggere il piano di qualcun altro.
        String id = "DC" + UUID.randomUUID().toString().replace("-", "").substring(0, 28);
        try (Statement st = connection.createStatement()) {
            // Senza: il driver tratterebbe le graffe dentro la query come sintassi sua.
            st.setEscapeProcessing(false);
            st.setQueryTimeout(PLAN_SECONDS);
            st.execute("EXPLAIN PLAN SET STATEMENT_ID = '" + id + "' FOR " + sql);
        }
        List<OraclePlanReader.Row> rows = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT id, parent_id, operation, options, "
                + "object_owner, object_name, object_alias, cost, cardinality, access_predicates, "
                + "filter_predicates, other_xml FROM plan_table WHERE statement_id = ? ORDER BY id")) {
            ps.setQueryTimeout(PLAN_SECONDS);
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(new OraclePlanReader.Row(rs.getInt(1), (int) number(rs, 2), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), number(rs, 8),
                            number(rs, 9), rs.getString(10), rs.getString(11), rs.getString(12)));
                }
            }
        }
        PlanStep plan = OraclePlanReader.read(rows);
        if (plan == null) {
            throw new ExplainedSQLException(Explanation.of(OracleProblem.NO_PLAN));
        }
        return plan;
    }

    private static double number(ResultSet rs, int column) throws SQLException {
        double n = rs.getDouble(column);
        return rs.wasNull() ? -1 : n;
    }

    /** Esegue una query di sola lettura leggendone tutte le righe, poi legge i numeri veri del suo piano. */
    private static PlanStep measured(Connection connection, String sql) throws SQLException {
        Optional<String> hinted = OracleMeasuredPlan.hinted(sql);
        if (hinted.isEmpty() || !sql.strip().matches("(?is)^(\\s|\\(|--[^\\n]*\\n|/\\*.*?\\*/)*(select|with)\\b.*")) {
            throw new ExplainedSQLException(Explanation.of(OracleProblem.NO_MEASURE));
        }
        List<OraclePlanReader.Row> rows = new ArrayList<>();
        try (Statement st = connection.createStatement()) {
            st.setEscapeProcessing(false);
            st.setQueryTimeout(MEASURE_SECONDS);
            // Prima i permessi: senza, la query non si esegue per niente.
            try {
                st.execute(OracleMeasuredPlan.CHECK);
            } catch (SQLException e) {
                throw new ExplainedSQLException(Explanation.of(OracleProblem.NO_MEASURE_GRANT));
            }
            try (ResultSet rs = st.executeQuery(hinted.get())) {
                while (rs.next()) {
                    // Le righe si leggono tutte e si scartano: senza, i numeri restano a metà.
                }
            }
            try (ResultSet rs = st.executeQuery(MEASURED)) {
                while (rs.next()) {
                    rows.add(new OraclePlanReader.Row(rs.getInt(1), (int) number(rs, 2), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), number(rs, 8),
                            number(rs, 9), rs.getString(10), rs.getString(11), rs.getString(12),
                            new OraclePlanReader.Actual(number(rs, 13), number(rs, 14), number(rs, 15),
                                    rs.getString(16), number(rs, 17))));
                }
            }
        }
        PlanStep plan = OraclePlanReader.read(rows);
        if (plan == null) {
            throw new ExplainedSQLException(Explanation.of(OracleProblem.NO_PLAN));
        }
        return plan;
    }

    @Override
    public Optional<InvisibleIndexes> invisibleIndexes() {
        return Optional.of(new OracleInvisibleIndexes());
    }

    @Override
    public OptionalLong tableRows(Connection connection, MetaNode table) throws SQLException {
        return OracleServerOutput.tableRows(connection, table);
    }

    @Override
    public String refreshStatisticsSql(MetaNode table) {
        return "BEGIN\n  DBMS_STATS.GATHER_TABLE_STATS(ownname => " + plugin.stringLiteral("\"" + table.schema()
                + "\"") + ", tabname => " + plugin.stringLiteral("\"" + table.name() + "\"") + ");\nEND;\n/";
    }
}
