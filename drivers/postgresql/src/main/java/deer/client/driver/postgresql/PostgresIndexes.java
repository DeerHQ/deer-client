package deer.client.driver.postgresql;

import deer.client.db.DatabasePlugin;
import deer.client.db.IndexDef;
import deer.client.db.IndexDef.PrimaryKeyStatus;
import deer.client.db.IndexDetail;
import deer.client.db.MetaNode;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Gli indici da {@code pg_index}, con il testo che ne scrive il server: il
 * driver dice colonne e condizione, ma non le classi di operatori, le
 * collazioni, {@code NULLS NOT DISTINCT} o se l'indice è valido, e conta le
 * colonne di {@code INCLUDE} fra quelle dell'indice.
 */
final class PostgresIndexes {
    /** Le colonne della chiave, senza quelle di {@code INCLUDE}: il conto c'è da PostgreSQL 11. */
    private static final int KEY_COUNT_SINCE = 11;

    private PostgresIndexes() {}

    static List<IndexDef> read(DatabasePlugin plugin, Connection connection, MetaNode table) throws SQLException {
        String keys = connection.getMetaData().getDatabaseMajorVersion() >= KEY_COUNT_SINCE ? "i.indnkeyatts"
                : "i.indnatts";
        String sql = "SELECT c.relname, i.indisunique, i.indisvalid, i.indisexclusion, i.indimmediate, "
                + "pg_get_indexdef(i.indexrelid), ARRAY(SELECT COALESCE(a.attname::text, "
                + "pg_get_indexdef(i.indexrelid, k.n, false)) FROM generate_series(1, " + keys + "::int) AS k(n) "
                + "LEFT JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = i.indkey[k.n - 1] "
                + "ORDER BY k.n), EXISTS (SELECT 1 FROM pg_constraint o WHERE o.conindid = i.indexrelid), i.indisprimary "
                + "FROM pg_index i JOIN pg_class t ON t.oid = i.indrelid "
                + "JOIN pg_namespace n ON n.oid = t.relnamespace JOIN pg_class c ON c.oid = i.indexrelid "
                + "WHERE t.relname = ? AND n.nspname = COALESCE(?, current_schema()) "
                + "ORDER BY i.indisunique DESC, c.relname";
        List<IndexDef> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, table.name());
            ps.setString(2, table.schema());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    List<String> columns = strings(rs.getArray(7));
                    // Un indice non valido, rimasto da un CREATE INDEX CONCURRENTLY fallito, non garantisce niente.
                    IndexDetail detail = rs.getBoolean(3)
                            ? IndexDetail.parse(plugin.id(), plugin.flavor(), rs.getString(6), columns.size(), "btree")
                            : null;
                    if (detail != null && (rs.getBoolean(4) || rs.getBoolean(2) && !rs.getBoolean(5))) {
                        // Lo impone il vincolo che lo possiede: un CREATE INDEX non lo rifarebbe.
                        detail = new IndexDetail("", rs.getBoolean(4) ? "EXCLUDE" : "DEFERRABLE", detail.body(),
                                detail.predicate());
                    }
                    PrimaryKeyStatus primary = rs.getBoolean(9) ? PrimaryKeyStatus.PRIMARY : PrimaryKeyStatus.OTHER;
                    out.add(new IndexDef(rs.getString(1), rs.getBoolean(2), columns, detail, rs.getBoolean(8), primary));
                }
            }
        }
        return out;
    }

    private static List<String> strings(Array array) throws SQLException {
        return Arrays.stream((Object[]) array.getArray()).map(String::valueOf).toList();
    }
}
