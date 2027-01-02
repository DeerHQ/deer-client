package deer.client.driver.sqlserver;

import deer.client.db.RunStatistics;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** I contatori della propria sessione in {@code sys.dm_exec_sessions}; le tabelle da {@code STATISTICS IO}. */
final class SqlServerRunStatistics implements RunStatistics {
    /** I messaggi arrivano nella lingua della sessione: le tre cifre si leggono dal loro ordine. */
    private static final Pattern READS = Pattern.compile(
            "'([^']+)'\\.[^,]*?(\\d+), [^,\\d]*?(\\d+), [^,\\d]*?(\\d+)");

    @Override
    public String permission() {
        return "VIEW SERVER STATE (sys.dm_exec_sessions)";
    }

    @Override
    public Map<Metric, Long> read(Connection c) throws SQLException {
        Map<Metric, Long> out = new EnumMap<>(Metric.class);
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT cpu_time, logical_reads, reads FROM sys.dm_exec_sessions WHERE session_id = @@SPID")) {
            if (rs.next()) {
                out.put(Metric.CPU_MS, rs.getLong(1));
                out.put(Metric.LOGICAL_READS, rs.getLong(2));
                out.put(Metric.PHYSICAL_READS, rs.getLong(3));
            }
        }
        return out;
    }

    @Override
    public List<String> begin() {
        return List.of("SET STATISTICS IO ON");
    }

    @Override
    public List<String> end() {
        return List.of("SET STATISTICS IO OFF");
    }

    /** «Table 'x'. Scan count 1, logical reads 3, physical reads 0, …», anche in altre lingue. */
    @Override
    public List<TableReads> tableReads(List<String> messages) {
        Map<String, TableReads> out = new LinkedHashMap<>();
        for (String message : messages) {
            Matcher m = READS.matcher(message);
            if (m.find()) {
                TableReads reads = new TableReads(m.group(1), Long.parseLong(m.group(3)), Long.parseLong(m.group(4)));
                out.merge(reads.table(), reads, (a, b) -> new TableReads(a.table(), a.logical() + b.logical(),
                        a.physical() + b.physical()));
            }
        }
        return new ArrayList<>(out.values());
    }
}
