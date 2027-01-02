package deer.client.driver.sqlserver;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Le parti del {@code CREATE TABLE} di una tabella in memoria: chiave e indici vanno dentro la definizione,
 * con {@code HASH} e numero di bucket, e in coda la durabilità. Un {@code CREATE INDEX} a parte non vale.
 */
final class SqlServerMemoryDdl {
    private SqlServerMemoryDdl() {}

    /**
     * @param lines le righe di chiave e indici da mettere nella definizione
     * @param with la coda {@code WITH (…)}
     */
    record Parts(List<String> lines, String with) {}

    /** Le parti, o {@code null} se la tabella è su disco. */
    static Parts read(SqlServerPlugin plugin, Connection connection, String sys, String object) throws SQLException {
        String durability = null;
        // SELECT *: prima del 2014 le colonne della memoria non ci sono.
        try (PreparedStatement ps = connection.prepareStatement("SELECT * FROM " + sys
                + ".tables WHERE object_id = OBJECT_ID(?)")) {
            ps.setString(1, object);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && SqlServerTables.flag(rs, "is_memory_optimized")) {
                    durability = rs.getString("durability_desc");
                }
            }
        }
        if (durability == null) {
            return null;
        }
        Map<String, String> heads = new LinkedHashMap<>();
        Map<String, List<String>> columns = new LinkedHashMap<>();
        Map<String, String> tails = new LinkedHashMap<>();
        String sql = "SELECT i.name, i.is_primary_key, i.is_unique, i.type, h.bucket_count, c.name, "
                + "ic.is_descending_key, i.is_unique_constraint, k.is_system_named FROM " + sys + ".indexes i "
                + "JOIN " + sys + ".index_columns ic ON ic.object_id = i.object_id AND ic.index_id = i.index_id "
                + "AND ic.key_ordinal > 0 JOIN " + sys + ".columns c ON c.object_id = ic.object_id "
                + "AND c.column_id = ic.column_id "
                + "LEFT JOIN " + sys + ".hash_indexes h ON h.object_id = i.object_id AND h.index_id = i.index_id "
                + "LEFT JOIN " + sys + ".key_constraints k ON k.parent_object_id = i.object_id "
                + "AND k.unique_index_id = i.index_id "
                + "WHERE i.object_id = OBJECT_ID(?) AND i.index_id > 0 AND i.type <> 5 "
                + "ORDER BY i.is_primary_key DESC, i.index_id, ic.key_ordinal";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, object);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString(1);
                    boolean hash = rs.getObject(5) != null;
                    boolean constraint = rs.getBoolean(2) || rs.getBoolean(8);
                    String kind = "NONCLUSTERED" + (hash ? " HASH" : "");
                    String head = constraint
                            ? (rs.getBoolean(9) ? "" : "CONSTRAINT " + plugin.quoteIdentifier(name) + " ")
                                    + (rs.getBoolean(2) ? "PRIMARY KEY " : "UNIQUE ") + kind
                            : "INDEX " + plugin.quoteIdentifier(name) + (rs.getBoolean(3) ? " UNIQUE " : " ") + kind;
                    heads.put(name, head);
                    tails.put(name, hash ? " WITH (BUCKET_COUNT = " + rs.getLong(5) + ")" : "");
                    columns.computeIfAbsent(name, n -> new ArrayList<>()).add(plugin.quoteIdentifier(rs.getString(6))
                            + (!hash && rs.getBoolean(7) ? " DESC" : ""));
                }
            }
        }
        // Il columnstore di una tabella in memoria.
        try (PreparedStatement ps = connection.prepareStatement("SELECT name FROM " + sys
                + ".indexes WHERE object_id = OBJECT_ID(?) AND type = 5")) {
            ps.setString(1, object);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    heads.put(rs.getString(1), "INDEX " + plugin.quoteIdentifier(rs.getString(1))
                            + " CLUSTERED COLUMNSTORE");
                }
            }
        }
        List<String> lines = new ArrayList<>();
        heads.forEach((name, head) -> lines.add(columns.containsKey(name)
                ? head + " (" + String.join(", ", columns.get(name)) + ")" + tails.get(name) : head));
        return new Parts(lines, "WITH (MEMORY_OPTIMIZED = ON, DURABILITY = " + durability + ")");
    }

    /** Aggiunge la coda alla chiusura della definizione, la prima del testo. */
    static String close(String create, String with) {
        return create.replaceFirst("\n\\);\n", "\n)\n" + with + ";\n");
    }
}
