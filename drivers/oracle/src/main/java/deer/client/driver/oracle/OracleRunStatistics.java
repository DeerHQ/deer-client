package deer.client.driver.oracle;

import deer.client.db.RunStatistics;
import deer.client.db.plan.PlanNode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Da {@code V$MYSTAT}, {@code DBMS_SESSION} e {@code V$SQL}: nulla che richieda il Tuning Pack. */
final class OracleRunStatistics implements RunStatistics {
    @Override
    public String permission() {
        return "SELECT_CATALOG_ROLE (V$MYSTAT, V$STATNAME, V$SQL)";
    }

    @Override
    public Map<Metric, Long> read(Connection c) throws SQLException {
        Map<Metric, Long> out = new EnumMap<>(Metric.class);
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT n.name, s.value "
                + "FROM v$mystat s JOIN v$statname n ON n.statistic# = s.statistic# WHERE n.name IN "
                + "('CPU used by this session', 'session logical reads', 'physical reads', 'redo size', "
                + "'sorts (memory)', 'sorts (disk)', 'SQL*Net roundtrips to/from client', "
                + "'bytes sent via SQL*Net to client', 'bytes received via SQL*Net from client')")) {
            while (rs.next()) {
                long value = rs.getLong(2);
                switch (rs.getString(1)) {
                    // Il server conta in centesimi di secondo.
                    case "CPU used by this session" -> out.put(Metric.CPU_MS, value * 10);
                    case "session logical reads" -> out.put(Metric.LOGICAL_READS, value);
                    case "physical reads" -> out.put(Metric.PHYSICAL_READS, value);
                    case "redo size" -> out.put(Metric.REDO_BYTES, value);
                    case "sorts (memory)", "sorts (disk)" -> out.merge(Metric.SORTS, value, Long::sum);
                    case "SQL*Net roundtrips to/from client" -> out.put(Metric.ROUNDTRIPS, value);
                    case "bytes sent via SQL*Net to client" -> out.put(Metric.BYTES_SENT, value);
                    default -> out.put(Metric.BYTES_RECEIVED, value);
                }
            }
        }
        return out;
    }

    @Override
    public boolean traces() {
        return true;
    }

    private static void call(Connection c, String block) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(block);
        }
    }

    @Override
    public void startTrace(Connection c) throws SQLException {
        call(c, "BEGIN DBMS_SESSION.session_trace_enable(waits => TRUE, binds => FALSE); END;");
    }

    @Override
    public void stopTrace(Connection c) throws SQLException {
        call(c, "BEGIN DBMS_SESSION.session_trace_disable; END;");
    }

    @Override
    public String traceFile(Connection c) {
        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("SELECT value FROM v$diag_info WHERE name = 'Default Trace File'")) {
            return rs.next() ? rs.getString(1) : "";
        } catch (SQLException e) {
            return "";
        }
    }

    @Override
    public boolean cachesPlans() {
        return true;
    }

    @Override
    public List<CachedStatement> cached(Connection c, String search) throws SQLException {
        List<CachedStatement> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT sql_id, child_number, SUBSTR(sql_text, 1, 200) "
                + "FROM v$sql WHERE (sql_id = ? OR INSTR(UPPER(sql_text), UPPER(?)) > 0) "
                + "AND sql_text NOT LIKE '%v$sql%' ORDER BY last_active_time DESC FETCH FIRST 50 ROWS ONLY")) {
            ps.setString(1, search);
            ps.setString(2, search);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new CachedStatement(rs.getString(1), rs.getInt(2), rs.getString(3)));
                }
            }
        }
        return out;
    }

    @Override
    public List<PlanNode> cachedPlan(Connection c, CachedStatement statement) throws SQLException {
        String query = OracleMeasuredPlan.QUERY.substring(0, OracleMeasuredPlan.QUERY.indexOf("WHERE"))
                + "WHERE p.sql_id = ? AND p.child_number = ? ORDER BY p.id";
        try (PreparedStatement ps = c.prepareStatement(query)) {
            ps.setString(1, statement.id());
            ps.setInt(2, statement.child());
            try (ResultSet rs = ps.executeQuery()) {
                List<String> labels = new ArrayList<>();
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    labels.add(rs.getMetaData().getColumnLabel(i));
                }
                List<List<Object>> rows = new ArrayList<>();
                while (rs.next()) {
                    List<Object> row = new ArrayList<>();
                    for (int i = 1; i <= labels.size(); i++) {
                        row.add(rs.getString(i));
                    }
                    rows.add(row);
                }
                return new OracleMeasuredPlan().read(labels, rows).orElse(List.of());
            }
        }
    }
}
