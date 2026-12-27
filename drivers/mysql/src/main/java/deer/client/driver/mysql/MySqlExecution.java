package deer.client.driver.mysql;

import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.ServerMessage;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;

/**
 * Output del server e stime di MySQL e MariaDB: {@code SHOW WARNINGS} dopo
 * ogni istruzione, {@code EXPLAIN} per le righe toccate da una modifica e
 * {@code information_schema.TABLES} per le righe di una tabella.
 */
final class MySqlExecution {
    private MySqlExecution() {}

    /**
     * Il tipo di un messaggio dal livello di {@code SHOW WARNINGS}.
     *
     * @param level {@code Note}, {@code Warning} o {@code Error}
     * @return il tipo
     */
    static ServerMessage.Kind kind(String level) {
        return level != null && level.toLowerCase(Locale.ROOT).equals("note") ? ServerMessage.Kind.NOTICE
                : ServerMessage.Kind.WARNING;
    }

    static List<ServerMessage> showWarnings(Connection connection) throws SQLException {
        List<ServerMessage> out = new ArrayList<>();
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery("SHOW WARNINGS")) {
            while (rs.next() && out.size() < ServerMessage.MAX_WARNINGS) {
                out.add(new ServerMessage(kind(rs.getString(1)), rs.getString(1) + " " + rs.getString(2) + ": "
                        + rs.getString(3)));
            }
        }
        return out;
    }

    /**
     * La stima di una riga di {@code EXPLAIN}: {@code rows} per la
     * percentuale {@code filtered}, se c'è.
     *
     * @param rows le righe esaminate
     * @param filtered la percentuale che resta dopo il filtro, o {@code null}
     * @return le righe stimate
     */
    static long estimate(long rows, Double filtered) {
        if (filtered == null || filtered <= 0 || filtered >= 100) {
            return rows;
        }
        return Math.round(rows * filtered / 100.0);
    }

    static OptionalLong affectedRows(Connection connection, String sql) throws SQLException {
        try (Statement st = connection.createStatement();
                ResultSet rs = st.executeQuery("EXPLAIN " + DatabasePlugin.stripTerminator(sql))) {
            ResultSetMetaData md = rs.getMetaData();
            int rowsColumn = -1;
            int filteredColumn = -1;
            for (int i = 1; i <= md.getColumnCount(); i++) {
                String label = md.getColumnLabel(i).toLowerCase(Locale.ROOT);
                if (label.equals("rows")) {
                    rowsColumn = i;
                } else if (label.equals("filtered")) {
                    filteredColumn = i;
                }
            }
            if (rowsColumn < 0 || !rs.next()) {
                return OptionalLong.empty();
            }
            long rows = rs.getLong(rowsColumn);
            if (rs.wasNull()) {
                return OptionalLong.empty();
            }
            Double filtered = null;
            if (filteredColumn > 0) {
                double f = rs.getDouble(filteredColumn);
                filtered = rs.wasNull() ? null : f;
            }
            return OptionalLong.of(estimate(rows, filtered));
        }
    }

    static OptionalLong tableRows(Connection connection, MetaNode table) throws SQLException {
        String database = MySqlFamilyPlugin.database(table);
        try (PreparedStatement ps = connection.prepareStatement("SELECT TABLE_ROWS FROM information_schema.TABLES "
                + "WHERE TABLE_SCHEMA = COALESCE(?, DATABASE()) AND TABLE_NAME = ?")) {
            ps.setString(1, database == null || database.isEmpty() ? null : database);
            ps.setString(2, table.name());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    long n = rs.getLong(1);
                    return rs.wasNull() ? OptionalLong.empty() : OptionalLong.of(n);
                }
            }
        }
        return OptionalLong.empty();
    }
}
