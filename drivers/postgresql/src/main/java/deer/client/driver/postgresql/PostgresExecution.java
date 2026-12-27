package deer.client.driver.postgresql;

import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.OptionalLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Le stime di PostgreSQL per l'editor: righe toccate da una modifica, dal
 * piano in JSON, e righe di una tabella, dalle statistiche di {@code pg_class}.
 */
final class PostgresExecution {
    private static final Pattern NODE_TYPE = Pattern.compile("\"Node Type\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern PLAN_ROWS = Pattern.compile("\"Plan Rows\"\\s*:\\s*([0-9.eE+]+)");

    private PostgresExecution() {}

    /**
     * Le righe stimate di un piano {@code EXPLAIN (FORMAT JSON)}. Il nodo in
     * cima a una modifica è {@code ModifyTable}, che dice 0 righe: conta
     * quello sotto, che legge le righe da modificare.
     *
     * @param json il piano
     * @return la stima, vuota se il piano non la contiene
     */
    static OptionalLong estimatedRows(String json) {
        if (json == null) {
            return OptionalLong.empty();
        }
        Matcher type = NODE_TYPE.matcher(json);
        boolean modify = type.find() && type.group(1).equals("ModifyTable");
        Matcher rows = PLAN_ROWS.matcher(json);
        if (!rows.find()) {
            return OptionalLong.empty();
        }
        if (modify && !rows.find()) {
            return OptionalLong.empty();
        }
        try {
            return OptionalLong.of(Math.round(Double.parseDouble(rows.group(1))));
        } catch (NumberFormatException e) {
            return OptionalLong.empty();
        }
    }

    static OptionalLong affectedRows(Connection connection, String sql) throws SQLException {
        try (Statement st = connection.createStatement();
                ResultSet rs = st.executeQuery("EXPLAIN (FORMAT JSON) " + DatabasePlugin.stripTerminator(sql))) {
            StringBuilder json = new StringBuilder();
            while (rs.next()) {
                json.append(rs.getString(1));
            }
            return estimatedRows(json.toString());
        }
    }

    static OptionalLong tableRows(Connection connection, MetaNode table, String qualified) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT c.reltuples::bigint FROM pg_class c WHERE c.oid = to_regclass(?)")) {
            ps.setString(1, qualified);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    long n = rs.getLong(1);
                    // -1: la tabella non è mai stata analizzata.
                    return rs.wasNull() || n < 0 ? OptionalLong.empty() : OptionalLong.of(n);
                }
            }
        }
        return OptionalLong.empty();
    }
}
