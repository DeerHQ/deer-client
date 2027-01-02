package deer.client.driver.oracle;

import deer.client.db.plan.PlanCapture;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Con {@code statistics_level = ALL} il server misura ogni cursore della sessione, anche quelli di una procedura.
 * Le istruzioni appena eseguite sono i cursori aperti dalla sessione il cui conto di esecuzioni è salito: il
 * piano di ciascuno si legge da {@code V$SQL_PLAN_STATISTICS_ALL}.
 */
final class OraclePlanCapture implements PlanCapture {
    /** Interrogazioni e modifiche dell'utente, non le nostre letture sulle viste. */
    private static final String CURSORS = "FROM v$sql q WHERE q.parsing_user_id = SYS_CONTEXT('USERENV', "
            + "'CURRENT_USERID') AND q.command_type IN (2, 3, 6, 7, 189) AND q.sql_text NOT LIKE '%v$%'";

    @Override
    public String enable() {
        return "ALTER SESSION SET statistics_level = ALL";
    }

    @Override
    public String disable() {
        return "ALTER SESSION SET statistics_level = TYPICAL";
    }

    @Override
    public String permissionQuery() {
        return "SELECT COUNT(*) + 1 FROM (SELECT 1 FROM v$sql_plan_statistics_all p, v$sql q, v$open_cursor o, "
                + "v$session s WHERE 1 = 0)";
    }

    @Override
    public String permission() {
        return "SELECT_CATALOG_ROLE (V$SQL, V$SQL_PLAN_STATISTICS_ALL, V$OPEN_CURSOR, V$SESSION)";
    }

    @Override
    public boolean isPlan(List<String> labels) {
        return labels.stream().anyMatch("dc_statement"::equalsIgnoreCase);
    }

    private record Cursor(String id, int child) {}

    @Override
    public Reading start(Connection c) throws SQLException {
        Map<Cursor, Long> before = new HashMap<>();
        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT q.sql_id, q.child_number, q.executions " + CURSORS)) {
            while (rs.next()) {
                before.put(new Cursor(rs.getString(1), rs.getInt(2)), rs.getLong(3));
            }
        }
        return () -> read(c, before);
    }

    private List<Table> read(Connection c, Map<Cursor, Long> before) throws SQLException {
        Map<Cursor, String> ran = new java.util.LinkedHashMap<>();
        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT q.sql_id, q.child_number, q.executions, q.sql_text " + CURSORS
                        + " AND q.sql_id IN (SELECT o.sql_id FROM v$open_cursor o WHERE o.sid = "
                        + "SYS_CONTEXT('USERENV', 'SID')) ORDER BY q.last_active_time")) {
            while (rs.next()) {
                Cursor cursor = new Cursor(rs.getString(1), rs.getInt(2));
                if (rs.getLong(3) > before.getOrDefault(cursor, 0L)) {
                    ran.put(cursor, rs.getString(4));
                }
            }
        }
        String query = OracleMeasuredPlan.QUERY.substring(0, OracleMeasuredPlan.QUERY.indexOf("WHERE"))
                + "WHERE p.sql_id = ? AND p.child_number = ? ORDER BY p.id";
        List<Table> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(query)) {
            for (var entry : ran.entrySet()) {
                ps.setString(1, entry.getKey().id());
                ps.setInt(2, entry.getKey().child());
                try (ResultSet rs = ps.executeQuery()) {
                    List<String> labels = new ArrayList<>();
                    for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                        labels.add(rs.getMetaData().getColumnLabel(i));
                    }
                    labels.add("dc_statement");
                    List<List<Object>> rows = new ArrayList<>();
                    while (rs.next()) {
                        List<Object> row = new ArrayList<>();
                        for (int i = 1; i < labels.size(); i++) {
                            row.add(rs.getString(i));
                        }
                        row.add(entry.getValue());
                        rows.add(row);
                    }
                    if (!rows.isEmpty()) {
                        out.add(new Table(labels, rows));
                    }
                }
            }
        }
        return out;
    }

    /** La radice è la prima riga; il tempo vero può stare solo nel passo sotto. */
    @Override
    public Optional<Summary> summary(List<String> labels, List<List<Object>> rows) {
        List<String> names = labels.stream().map(l -> l.toLowerCase(java.util.Locale.ROOT)).toList();
        int statement = names.indexOf("dc_statement");
        if (statement < 0 || rows.isEmpty()) {
            return Optional.empty();
        }
        Double micros = largest(rows, names.indexOf("dc_micros"));
        Double actual = rows.stream().map(r -> number(r, names.indexOf("dc_actual")))
                .filter(java.util.Objects::nonNull).findFirst().orElse(null);
        return Optional.of(new Summary(micros == null ? null : micros / 1000,
                actual == null ? null : actual.longValue(), String.valueOf(rows.getFirst().get(statement))));
    }

    private static Double largest(List<List<Object>> rows, int column) {
        return rows.stream().map(r -> number(r, column)).filter(java.util.Objects::nonNull)
                .max(Double::compare).orElse(null);
    }

    private static Double number(List<Object> row, int column) {
        Object value = column < 0 ? null : row.get(column);
        return value == null ? null : Double.valueOf(value.toString());
    }
}
