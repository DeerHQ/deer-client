package deer.client.driver.sqlserver;

import deer.client.core.Explanation;
import deer.client.db.DatabasePlugin;
import deer.client.db.IndexDef;
import deer.client.db.IndexDetail;
import deer.client.db.MetaNode;
import deer.client.db.advisor.MissingIndex;
import deer.client.db.advisor.PlanStep;
import deer.client.db.advisor.QueryPlans;
import deer.client.db.advisor.StructureAdvice;
import deer.client.db.advisor.ServerMissingIndexes;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;

/**
 * I piani in XML per il consigliere: {@code SET SHOWPLAN_XML ON} non esegue
 * l'istruzione, {@code SET STATISTICS XML ON} la esegue e la transazione si
 * annulla.
 */
final class SqlServerPlans implements QueryPlans {
    private static final int PLAN_SECONDS = 60;

    private final DatabasePlugin plugin;

    SqlServerPlans(DatabasePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public List<Hinted> hintVariants(String sql) {
        String text = sql.strip().replaceAll("[;\\s]+$", "");
        if (java.util.regex.Pattern.compile("(?i)\\bOPTION\\s*\\(").matcher(text).find()) {
            return List.of();
        }
        return java.util.stream.Stream.of("HASH JOIN", "LOOP JOIN", "MERGE JOIN", "FORCE ORDER")
                .map(h -> new Hinted(h, text + "\nOPTION (" + h + ")")).toList();
    }

    @Override
    public java.util.Optional<String> structureScript(StructureAdvice.Kind kind, String table, String query) {
        return java.util.Optional.of(switch (kind) {
            case COLUMNSTORE -> "CREATE NONCLUSTERED COLUMNSTORE INDEX ix_columnstore ON " + table + " (<columns>);";
            case SUMMARY_VIEW -> "CREATE VIEW dbo.v_summary WITH SCHEMABINDING AS\n" + query + ";\nGO\n"
                    + "CREATE UNIQUE CLUSTERED INDEX ix_summary ON dbo.v_summary (<group by columns>);";
            case PARTITION -> "CREATE PARTITION FUNCTION pf_range (date) AS RANGE RIGHT FOR VALUES (<boundaries>);\n"
                    + "CREATE PARTITION SCHEME ps_range AS PARTITION pf_range ALL TO ([PRIMARY]);\n"
                    + "CREATE CLUSTERED INDEX cix_range ON " + table + " (<column>) ON ps_range(<column>);";
        });
    }

    @Override
    public PlanStep plan(Connection connection, String sql, boolean measure) throws SQLException {
        boolean auto = connection.getAutoCommit();
        if (auto && measure) {
            connection.setAutoCommit(false);
        }
        String setting = measure ? "SET STATISTICS XML " : "SET SHOWPLAN_XML ";
        String xml = null;
        try (Statement st = connection.createStatement()) {
            st.setEscapeProcessing(false);
            st.setQueryTimeout(PLAN_SECONDS);
            st.execute(setting + "ON");
            try {
                boolean rows = st.execute(SqlServerExecution.terminated(DatabasePlugin.stripTerminator(sql)));
                // Misurando, il piano arriva dopo i risultati dell'istruzione.
                while (rows || st.getUpdateCount() != -1) {
                    if (rows) {
                        try (ResultSet rs = st.getResultSet()) {
                            if (rs.getMetaData().getColumnLabel(1).contains("Showplan") && rs.next()) {
                                xml = rs.getString(1);
                            }
                        }
                    }
                    rows = st.getMoreResults();
                }
            } finally {
                st.execute(setting + "OFF");
            }
        } finally {
            if (auto && measure) {
                try {
                    connection.rollback();
                } finally {
                    connection.setAutoCommit(true);
                }
            }
        }
        if (xml == null) {
            throw new SQLException("SHOWPLAN: no plan");
        }
        return SqlServerAdvisorPlan.read(xml);
    }

    @Override
    public OptionalLong tableRows(Connection connection, MetaNode table) throws SQLException {
        return SqlServerExecution.tableRows(connection, plugin.qualified(table));
    }

    @Override
    public String refreshStatisticsSql(MetaNode table) {
        return "UPDATE STATISTICS " + plugin.qualified(table) + ";";
    }

    @Override
    public boolean reportsExpensiveOperators() {
        return true;
    }

    @Override
    public boolean readsMissingIndexes() {
        return true;
    }

    @Override
    public Explanation missingIndexesPermission() {
        return SqlServerText.SLOW_PERMISSION.text();
    }

    @Override
    public ServerMissingIndexes missingIndexes(Connection connection) throws SQLException {
        String since = "";
        List<MissingIndex> out = new ArrayList<>();
        try (Statement st = connection.createStatement()) {
            st.setQueryTimeout(PLAN_SECONDS);
            try (ResultSet rs = st.executeQuery(
                    "SELECT CONVERT(varchar(19), sqlserver_start_time, 120) FROM sys.dm_os_sys_info")) {
                if (rs.next()) {
                    since = rs.getString(1);
                }
            }
            try (ResultSet rs = st.executeQuery("SELECT OBJECT_SCHEMA_NAME(d.object_id), OBJECT_NAME(d.object_id), "
                    + "d.equality_columns, d.inequality_columns, d.included_columns, s.user_seeks + s.user_scans, "
                    + "s.avg_user_impact FROM sys.dm_db_missing_index_details d "
                    + "JOIN sys.dm_db_missing_index_groups g ON g.index_handle = d.index_handle "
                    + "JOIN sys.dm_db_missing_index_group_stats s ON s.group_handle = g.index_group_handle "
                    + "WHERE d.database_id = DB_ID()")) {
                while (rs.next()) {
                    out.add(new MissingIndex(SqlServerAdvisorPlan.table(rs.getString(1), rs.getString(2)),
                            SqlServerAdvisorPlan.names(rs.getString(3)), SqlServerAdvisorPlan.names(rs.getString(4)),
                            SqlServerAdvisorPlan.names(rs.getString(5)), rs.getLong(6), rs.getDouble(7)));
                }
            }
        }
        return new ServerMissingIndexes(since, out);
    }

    @Override
    public String missingIndexSql(DatabasePlugin target, MetaNode table, String name, List<String> keys,
            List<String> included, boolean replace) {
        if (included.isEmpty() && !replace) {
            return target.createIndexSql(table, new IndexDef(name, false, keys));
        }
        String body = "(" + quoted(target, keys) + ")"
                + (included.isEmpty() ? "" : " INCLUDE (" + quoted(target, included) + ")")
                + (replace ? " WITH (DROP_EXISTING = ON)" : "");
        return target.createIndexSql(table,
                new IndexDef(name, false, keys, new IndexDetail(target.id(), "", body, "")));
    }

    private static String quoted(DatabasePlugin target, List<String> columns) {
        return String.join(", ", columns.stream().map(target::quoteIdentifier).toList());
    }
}
