package deer.client.driver.h2;

import deer.client.db.DatabasePlugin;
import deer.client.db.IndexDef;
import deer.client.db.IndexRows;
import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/** Gli indici di H2 con ordine, colonne incluse, tipo e trattamento dei {@code NULL}. */
final class H2Indexes {
    private static final String SQL = "SELECT i.INDEX_NAME, i.INDEX_TYPE_NAME, i.NULLS_DISTINCT, c.COLUMN_NAME, "
            + "c.ORDERING_SPECIFICATION, c.NULL_ORDERING, c.IS_UNIQUE, "
            + "EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS t WHERE t.INDEX_SCHEMA = i.INDEX_SCHEMA "
            + "AND t.INDEX_NAME = i.INDEX_NAME) FROM INFORMATION_SCHEMA.INDEXES i "
            + "JOIN INFORMATION_SCHEMA.INDEX_COLUMNS c ON c.INDEX_SCHEMA = i.INDEX_SCHEMA "
            + "AND c.INDEX_NAME = i.INDEX_NAME WHERE i.TABLE_SCHEMA = COALESCE(?, CURRENT_SCHEMA) "
            + "AND i.TABLE_NAME = ? ORDER BY CASE WHEN i.INDEX_TYPE_NAME LIKE 'PRIMARY%' THEN 0 "
            + "WHEN i.INDEX_TYPE_NAME LIKE 'UNIQUE%' THEN 1 ELSE 2 END, i.INDEX_NAME, c.ORDINAL_POSITION";

    private H2Indexes() {}

    static List<IndexDef> read(DatabasePlugin plugin, Connection connection, MetaNode table) throws SQLException {
        IndexRows out = new IndexRows(plugin);
        try (PreparedStatement ps = connection.prepareStatement(SQL)) {
            ps.setString(1, table.schema());
            ps.setString(2, table.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String type = rs.getString(2);
                    boolean unique = type.startsWith("PRIMARY") || type.startsWith("UNIQUE");
                    IndexRows.Row row = out.index(rs.getString(1), unique).kind(kind(type, rs.getString(3)))
                            .constraint(rs.getBoolean(8));
                    if (unique && !rs.getBoolean(7)) {
                        row.include(rs.getString(4));
                    } else {
                        column(plugin, row, rs.getString(4), "DESC".equals(rs.getString(5)), rs.getString(6));
                    }
                }
            }
        }
        return out.list();
    }

    /** Le parole tra {@code UNIQUE} e {@code INDEX}: come contano i {@code NULL}, {@code HASH}, {@code SPATIAL}. */
    private static String kind(String type, String nullsDistinct) {
        String nulls = switch (nullsDistinct == null ? "YES" : nullsDistinct) {
            case "YES" -> "";
            case "NO" -> "NULLS NOT DISTINCT ";
            default -> "NULLS ALL DISTINCT ";
        };
        return (nulls + type.replace("PRIMARY KEY", "").replace("UNIQUE", "").replace("INDEX", "").strip()).strip();
    }

    private static void column(DatabasePlugin plugin, IndexRows.Row row, String name, boolean descending,
            String nulls) {
        // In H2 un NULL vale meno di ogni valore, se non è scritto altro.
        String usual = descending ? "LAST" : "FIRST";
        if (nulls == null || nulls.equals(usual)) {
            row.column(name, descending);
        } else {
            row.expression(name, plugin.quoteIdentifier(name) + (descending ? " DESC" : "") + " NULLS " + nulls);
        }
    }
}
