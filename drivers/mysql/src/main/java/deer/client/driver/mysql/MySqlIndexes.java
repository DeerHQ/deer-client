package deer.client.driver.mysql;

import deer.client.db.DatabasePlugin;
import deer.client.db.IndexDef;
import deer.client.db.IndexRows;
import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * Gli indici da {@code SHOW INDEX}, la stessa domanda che fa il driver, con
 * ciò che il driver tralascia: la lunghezza dei prefissi, l'ordine, le
 * espressioni, il tipo e gli indici nascosti all'ottimizzatore.
 */
final class MySqlIndexes {
    private MySqlIndexes() {}

    static List<IndexDef> read(DatabasePlugin plugin, Connection connection, MetaNode table) throws SQLException {
        IndexRows out = new IndexRows(plugin);
        try (Statement st = connection.createStatement();
                ResultSet rs = st.executeQuery("SHOW INDEX FROM " + plugin.qualified(table))) {
            Set<String> present = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            ResultSetMetaData md = rs.getMetaData();
            for (int i = 1; i <= md.getColumnCount(); i++) {
                present.add(md.getColumnLabel(i));
            }
            while (rs.next()) {
                String name = rs.getString("Key_name");
                // Il nome PRIMARY è riservato. Gli altri vincoli sono indici come tutti, e si tolgono con DROP INDEX.
                IndexRows.Row row = out.index(name, rs.getInt("Non_unique") == 0).constraint(name.equals("PRIMARY"));
                String type = rs.getString("Index_type").toUpperCase(Locale.ROOT);
                switch (type) {
                    case "BTREE" -> { }
                    case "FULLTEXT" -> row.kind(type);
                    case "SPATIAL", "RTREE" -> row.kind("SPATIAL");
                    case "HASH" -> row.options("USING HASH");
                    default -> row.kind(type).notWritable();
                }
                if (present.contains("Visible") && "NO".equalsIgnoreCase(rs.getString("Visible"))) {
                    row.options("INVISIBLE");
                }
                if (present.contains("Ignored") && "YES".equalsIgnoreCase(rs.getString("Ignored"))) {
                    row.options("IGNORED");
                }
                boolean descending = "D".equalsIgnoreCase(rs.getString("Collation"));
                String column = rs.getString("Column_name");
                String prefix = type.equals("BTREE") || type.equals("HASH") ? rs.getString("Sub_part") : null;
                if (column == null) {
                    String expression = unescape(present.contains("Expression") ? rs.getString("Expression") : "");
                    row.expression(expression, "(" + expression + ")" + (descending ? " DESC" : ""));
                } else if (prefix != null) {
                    row.expression(column, plugin.quoteIdentifier(column) + "(" + prefix + ")"
                            + (descending ? " DESC" : ""));
                } else {
                    row.column(column, descending);
                }
            }
        }
        return out.list();
    }

    /** MySQL mostra il testo di un'espressione con gli apici preceduti da una barra rovesciata. */
    static String unescape(String expression) {
        return expression == null ? "" : expression.replace("\\'", "'");
    }
}
