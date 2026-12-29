package deer.client.driver.oracle;

import deer.client.db.DatabasePlugin;
import deer.client.db.IndexDef;
import deer.client.db.IndexRows;
import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/**
 * Gli indici di Oracle da {@code ALL_INDEXES}, con le espressioni di quelli su
 * funzione: è anche il modo in cui Oracle scrive una colonna discendente e un
 * vincolo che vale solo per alcune righe.
 */
final class OracleIndexes {
    private static final String SQL = "SELECT i.index_name, i.uniqueness, i.index_type, i.visibility, "
            + "c.column_name, c.descend, CASE WHEN EXISTS (SELECT 1 FROM all_constraints k "
            + "WHERE k.owner = i.table_owner AND k.table_name = i.table_name AND k.index_name = i.index_name "
            + "AND k.constraint_type IN ('P', 'U')) THEN 1 ELSE 0 END, e.column_expression FROM all_indexes i "
            + "JOIN all_ind_columns c ON c.index_owner = i.owner AND c.index_name = i.index_name "
            + "LEFT JOIN all_ind_expressions e ON e.index_owner = i.owner AND e.index_name = i.index_name "
            + "AND e.column_position = c.column_position "
            + "WHERE i.table_owner = NVL(?, SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA')) AND i.table_name = ? "
            + "ORDER BY CASE i.uniqueness WHEN 'UNIQUE' THEN 0 ELSE 1 END, i.index_name, c.column_position";

    private OracleIndexes() {}

    static List<IndexDef> read(DatabasePlugin plugin, Connection connection, MetaNode table) throws SQLException {
        IndexRows out = new IndexRows(plugin);
        try (PreparedStatement ps = connection.prepareStatement(SQL)) {
            ps.setString(1, table.schema());
            ps.setString(2, table.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    IndexRows.Row row = out.index(rs.getString(1), "UNIQUE".equals(rs.getString(2)));
                    type(row, rs.getString(3), "INVISIBLE".equals(rs.getString(4)));
                    String column = rs.getString(5);
                    boolean descending = "DESC".equals(rs.getString(6));
                    row.constraint(rs.getInt(7) == 1);
                    // L'ultima: è una colonna LONG, che il driver dà solo in ordine.
                    String expression = rs.getString(8);
                    if (expression == null) {
                        row.column(column, descending);
                    } else if (simpleName(expression)) {
                        row.column(expression.substring(1, expression.length() - 1), descending);
                    } else {
                        row.expression(expression, expression + (descending ? " DESC" : ""));
                    }
                }
            }
        }
        return out.list();
    }

    private static void type(IndexRows.Row row, String type, boolean invisible) {
        boolean reverse = type.endsWith("/REV");
        row.options(((reverse ? "REVERSE" : "") + (invisible ? " INVISIBLE" : "")).strip());
        String base = type.replace("FUNCTION-BASED ", "").replace("/REV", "");
        switch (base) {
            case "NORMAL", "IOT - TOP" -> { }
            case "BITMAP" -> row.kind(base);
            default -> row.kind(base).notWritable();
        }
    }

    /** Vero per {@code "NOME"}: una colonna discendente è un'espressione fatta del suo nome. */
    private static boolean simpleName(String expression) {
        return expression.length() > 2 && expression.startsWith("\"")
                && expression.indexOf('"', 1) == expression.length() - 1;
    }
}
