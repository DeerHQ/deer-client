package deer.client.driver.postgresql;

import deer.client.db.TableInfo;
import deer.client.db.admin.SizeSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.Map;

/** Lunghezze da {@code pg_stats}. */
final class PostgresSizes implements SizeSource {
    @Override
    public Lengths lengths(Connection connection, TableInfo table) throws SQLException {
        Map<String, Double> average = new LinkedHashMap<>();
        try (PreparedStatement st = connection.prepareStatement(
                "SELECT attname, avg_width FROM pg_stats WHERE schemaname = ? AND tablename = ?")) {
            st.setString(1, table.table().schema());
            st.setString(2, table.table().name());
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    average.put(rs.getString(1), rs.getDouble(2));
                }
            }
        }
        long rows = -1;
        Timestamp analyzed = null;
        try (PreparedStatement st = connection.prepareStatement("SELECT c.reltuples, "
                + "greatest(s.last_analyze, s.last_autoanalyze) FROM pg_class c "
                + "JOIN pg_namespace n ON n.oid = c.relnamespace "
                + "LEFT JOIN pg_stat_all_tables s ON s.relid = c.oid WHERE n.nspname = ? AND c.relname = ?")) {
            st.setString(1, table.table().schema());
            st.setString(2, table.table().name());
            try (ResultSet rs = st.executeQuery()) {
                if (rs.next()) {
                    rows = (long) rs.getDouble(1);
                    analyzed = rs.getTimestamp(2);
                }
            }
        }
        return new Lengths(average, Origin.STATISTICS, rows,
                analyzed == null ? null : analyzed.toLocalDateTime().toLocalDate());
    }

    @Override
    public Layout layout() {
        return new Layout(8192, 24, 28, 12);
    }
}
