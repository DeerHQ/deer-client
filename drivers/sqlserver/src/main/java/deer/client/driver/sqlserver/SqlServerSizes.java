package deer.client.driver.sqlserver;

import deer.client.db.ColumnDef;
import deer.client.db.TableInfo;
import deer.client.db.admin.SizeSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/** Lunghezze misurate su un campione delle righe: le statistiche del motore non le tengono per colonna. */
final class SqlServerSizes implements SizeSource {
    private static final int SAMPLE = 10_000;

    @Override
    public Lengths lengths(Connection connection, TableInfo table) throws SQLException {
        String name = quote(table.table().schema()) + "." + quote(table.table().name());
        String columns = table.columns().stream()
                .map(c -> "AVG(CAST(COALESCE(DATALENGTH(" + quote(c.name()) + "), 0) AS float))")
                .collect(Collectors.joining(", "));
        Map<String, Double> average = new LinkedHashMap<>();
        long rows = -1;
        try (Statement st = connection.createStatement()) {
            try (ResultSet rs = st.executeQuery("SELECT " + columns + " FROM (SELECT TOP " + SAMPLE + " * FROM "
                    + name + ") s")) {
                if (rs.next()) {
                    int i = 1;
                    for (ColumnDef c : table.columns()) {
                        double length = rs.getDouble(i++);
                        if (!rs.wasNull()) {
                            average.put(c.name(), length);
                        }
                    }
                }
            }
            try (ResultSet rs = st.executeQuery("SELECT SUM(rows) FROM sys.partitions WHERE object_id = OBJECT_ID(N'"
                    + name.replace("'", "''") + "') AND index_id IN (0, 1)")) {
                if (rs.next()) {
                    long count = rs.getLong(1);
                    rows = rs.wasNull() ? -1 : count;
                }
            }
        }
        return new Lengths(average, Origin.SAMPLE, rows, null);
    }

    @Override
    public Layout layout() {
        return new Layout(8192, 96, 7, 9);
    }

    private static String quote(String name) {
        return "[" + name.replace("]", "]]") + "]";
    }
}
