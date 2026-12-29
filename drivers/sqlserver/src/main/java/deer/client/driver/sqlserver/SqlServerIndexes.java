package deer.client.driver.sqlserver;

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
 * Gli indici di SQL Server da {@code sys.indexes}: il driver non dice il
 * filtro, le colonne incluse e se una chiave ripetuta si scarta senza errore.
 */
final class SqlServerIndexes {
    private SqlServerIndexes() {}

    static List<IndexDef> read(DatabasePlugin plugin, Connection connection, MetaNode table) throws SQLException {
        String database = table.catalog() == null || table.catalog().isEmpty() ? ""
                : plugin.quoteIdentifier(table.catalog()) + ".";
        String schema = table.schema() == null || table.schema().isEmpty() ? (database.isEmpty() ? "" : ".")
                : plugin.quoteIdentifier(table.schema()) + ".";
        String sql = "SELECT i.name, i.is_unique, i.is_primary_key, i.type_desc, i.filter_definition, i.is_disabled, "
                + "i.ignore_dup_key, c.name, ic.is_descending_key, ic.is_included_column, "
                + "CASE WHEN i.is_primary_key = 1 OR i.is_unique_constraint = 1 OR EXISTS (SELECT 1 FROM " + database
                + "sys.foreign_keys f WHERE f.referenced_object_id = i.object_id AND f.key_index_id = i.index_id) "
                + "THEN 1 ELSE 0 END "
                + "FROM " + database + "sys.indexes i JOIN " + database + "sys.index_columns ic "
                + "ON ic.object_id = i.object_id AND ic.index_id = i.index_id "
                + "JOIN " + database + "sys.columns c ON c.object_id = ic.object_id AND c.column_id = ic.column_id "
                + "WHERE i.object_id = OBJECT_ID(?) AND i.type > 0 AND i.is_hypothetical = 0 "
                + "ORDER BY i.is_unique DESC, i.name, ic.is_included_column, ic.key_ordinal, ic.index_column_id";
        IndexRows out = new IndexRows(plugin);
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, database + schema + plugin.quoteIdentifier(table.name()));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    IndexRows.Row row = out.index(rs.getString(1), rs.getBoolean(2)).predicate(rs.getString(5))
                            .constraint(rs.getBoolean(11));
                    if (!rs.getBoolean(3)) {
                        type(row, rs.getString(4));
                    }
                    if (rs.getBoolean(6)) {
                        row.unknown();
                    }
                    if (rs.getBoolean(7)) {
                        row.options("WITH (IGNORE_DUP_KEY = ON)");
                    }
                    if (rs.getBoolean(10)) {
                        row.include(rs.getString(8));
                    } else {
                        row.column(rs.getString(8), rs.getBoolean(9));
                    }
                }
            }
        }
        return out.list();
    }

    /** Un indice a colonne, XML o spaziale vuole opzioni che qui non si leggono: si descrive e basta. */
    private static void type(IndexRows.Row row, String type) {
        switch (type) {
            case "NONCLUSTERED" -> { }
            case "CLUSTERED" -> row.kind(type);
            default -> row.kind(type).notWritable();
        }
    }
}
