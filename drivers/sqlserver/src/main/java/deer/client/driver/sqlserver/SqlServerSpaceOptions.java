package deer.client.driver.sqlserver;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Compressione e fattore di riempimento di una tabella e dei suoi indici, come istruzioni di ricostruzione. */
final class SqlServerSpaceOptions {
    private SqlServerSpaceOptions() {}

    static String script(Connection connection, String sys, String objectName) throws SQLException {
        List<String> out = new ArrayList<>();
        // Solo la prima partizione: la compressione diversa fra partizioni non si ricostruisce.
        String sql = "SELECT i.name, i.fill_factor, p.data_compression_desc FROM " + sys + "indexes i "
                + "JOIN " + sys + "partitions p ON p.object_id = i.object_id AND p.index_id = i.index_id "
                + "WHERE i.object_id = OBJECT_ID(?) AND i.is_hypothetical = 0 AND p.partition_number = 1 "
                + "AND (i.fill_factor NOT IN (0, 100) OR p.data_compression_desc IN ('ROW', 'PAGE')) "
                + "ORDER BY i.index_id";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, objectName);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(statement(objectName, rs.getString(1), rs.getInt(2), rs.getString(3)));
                }
            }
        }
        return out.isEmpty() ? "" : "\n" + String.join("\n", out) + "\n";
    }

    static String statement(String table, String index, int fill, String compression) {
        List<String> options = new ArrayList<>();
        if (fill > 0 && fill < 100) {
            options.add("FILLFACTOR = " + fill);
        }
        if (compression.equals("ROW") || compression.equals("PAGE")) {
            options.add("DATA_COMPRESSION = " + compression);
        }
        String what = index == null ? "ALTER TABLE " + table
                : "ALTER INDEX [" + index.replace("]", "]]") + "] ON " + table;
        return what + " REBUILD WITH (" + String.join(", ", options) + ");";
    }
}
