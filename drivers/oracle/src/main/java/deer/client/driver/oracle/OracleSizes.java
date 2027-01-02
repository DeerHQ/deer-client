package deer.client.driver.oracle;

import deer.client.db.TableInfo;
import deer.client.db.admin.SizeSource;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalLong;

/**
 * Lunghezze dalle statistiche e stime di {@code DBMS_SPACE}, che non creano oggetti; quella di un indice
 * scrive solo nella tabella temporanea dei piani.
 */
final class OracleSizes implements SizeSource {
    @Override
    public Lengths lengths(Connection connection, TableInfo table) throws SQLException {
        Map<String, Double> average = new LinkedHashMap<>();
        long rows = -1;
        Date analyzed = null;
        try (PreparedStatement st = connection.prepareStatement("SELECT c.column_name, c.avg_col_len, t.num_rows, "
                + "t.last_analyzed FROM all_tables t JOIN all_tab_columns c ON c.owner = t.owner "
                + "AND c.table_name = t.table_name WHERE t.owner = ? AND t.table_name = ? ORDER BY c.column_id")) {
            st.setString(1, table.table().schema());
            st.setString(2, table.table().name());
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    double length = rs.getDouble(2);
                    if (!rs.wasNull()) {
                        average.put(rs.getString(1), length);
                    }
                    long count = rs.getLong(3);
                    rows = rs.wasNull() ? -1 : count;
                    analyzed = rs.getDate(4);
                }
            }
        }
        return new Lengths(average, Origin.STATISTICS, rows, analyzed == null ? null : analyzed.toLocalDate());
    }

    @Override
    public Layout layout() {
        return new Layout(8192, 120, 5, 10);
    }

    @Override
    public OptionalLong serverIndexBytes(Connection connection, TableInfo table, java.util.List<String> columns)
            throws SQLException {
        String target = quoted(table.table().schema()) + "." + quoted(table.table().name());
        String list = String.join(", ", columns.stream().map(OracleSizes::quoted).toList());
        try {
            return indexCost(connection, "CREATE INDEX deer_client_est ON " + target + " (" + list + ")");
        } catch (SQLException e) {
            if (e.getErrorCode() != 1408) {
                throw e;
            }
            // Colonne già indicizzate: la costante in coda le rende un elenco nuovo, di poco più largo.
            return indexCost(connection, "CREATE INDEX deer_client_est ON " + target + " (" + list + ", 0)");
        }
    }

    private static String quoted(String name) {
        return '"' + name.replace("\"", "\"\"") + '"';
    }

    private static OptionalLong indexCost(Connection connection, String ddl) throws SQLException {
        try (CallableStatement st = connection.prepareCall("DECLARE used NUMBER; allocated NUMBER; "
                + "BEGIN DBMS_SPACE.CREATE_INDEX_COST(?, used, allocated); ? := allocated; END;")) {
            st.setString(1, ddl);
            st.registerOutParameter(2, Types.NUMERIC);
            st.execute();
            return OptionalLong.of(st.getLong(2));
        }
    }

    @Override
    public OptionalLong serverTableBytes(Connection connection, long rows, int rowBytes, int fillPercent)
            throws SQLException {
        try (CallableStatement st = connection.prepareCall("DECLARE used NUMBER; allocated NUMBER; space VARCHAR2(128); "
                + "BEGIN SELECT default_tablespace INTO space FROM user_users; "
                + "DBMS_SPACE.CREATE_TABLE_COST(space, ?, ?, ?, used, allocated); ? := allocated; END;")) {
            st.setInt(1, Math.max(1, rowBytes));
            st.setLong(2, rows);
            st.setInt(3, Math.max(0, 100 - fillPercent));
            st.registerOutParameter(4, Types.NUMERIC);
            st.execute();
            return OptionalLong.of(st.getLong(4));
        }
    }
}
