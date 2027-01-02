package deer.client.driver.oracle;

import static deer.client.db.admin.ToolKit.change;
import static deer.client.db.admin.ToolKit.view;
import static deer.client.db.admin.ToolText.*;

import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ToolArea;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Area in memoria a colonne: tabelle, stato di caricamento e candidati dall'uso osservato. */
final class OracleInMemory {
    private static final Set<String> PRIORITIES = Set.of("NONE", "LOW", "MEDIUM", "HIGH", "CRITICAL");

    private OracleInMemory() {}

    static ToolArea area() {
        return new ToolArea("inm", IMO.text(), List.of(
                view("inm.tables", IMO_TABLES, IMO_ORA_HELP, "SELECT owner AS OWNER, table_name AS TABLE_NAME, "
                        + "inmemory AS INMEMORY, inmemory_priority AS PRIORITY, inmemory_compression AS COMPRESSION "
                        + "FROM all_tables WHERE inmemory = 'ENABLED' ORDER BY 1, 2"),
                view("inm.segments", IMO_SEGMENTS, IMO_ORA_HELP, "SELECT owner AS OWNER, segment_name AS SEGMENT_NAME, "
                        + "partition_name AS PARTITION_NAME, populate_status AS STATUS, inmemory_priority AS PRIORITY, "
                        + "inmemory_compression AS COMPRESSION, ROUND(inmemory_size / 1048576) AS MEMORY_MB, "
                        + "bytes_not_populated AS NOT_POPULATED FROM v$im_segments ORDER BY 1, 2"),
                view("inm.candidates", IMO_CANDIDATES, IMO_CANDIDATES_HELP, "SELECT s.owner AS OWNER, "
                        + "s.object_name AS TABLE_NAME, SUM(s.value) AS PHYSICAL_READS, (SELECT startup_time "
                        + "FROM v$instance) AS SINCE FROM v$segment_statistics s JOIN all_tables t ON t.owner = s.owner "
                        + "AND t.table_name = s.object_name WHERE s.statistic_name = 'physical reads' "
                        + "AND s.value > 0 AND t.inmemory = 'DISABLED' AND s.owner NOT IN ('SYS', 'SYSTEM') "
                        + "GROUP BY s.owner, s.object_name ORDER BY 3 DESC FETCH FIRST 100 ROWS ONLY")));
    }

    static List<InstanceAction> actions(String viewId, OraclePlugin plugin) {
        return switch (viewId) {
            case "inm.candidates", "inm.tables" -> List.of(
                    change("inm.add", IMO_ADD, IMO_ADD_NOTE, true, null, (r, v) -> List.of(
                            "ALTER TABLE " + table(plugin, r) + " INMEMORY PRIORITY " + priority(v.get(0))), IMO_PRIORITY),
                    change("inm.remove", IMO_REMOVE, IMO_REMOVE_NOTE, true, null, (r, v) -> List.of(
                            "ALTER TABLE " + table(plugin, r) + " NO INMEMORY")));
            default -> List.of();
        };
    }

    static String priority(String text) {
        String p = text.trim().toUpperCase(java.util.Locale.ROOT);
        if (!PRIORITIES.contains(p)) {
            throw new IllegalArgumentException(text);
        }
        return p;
    }

    private static String table(OraclePlugin plugin, Map<String, String> row) {
        return plugin.quoteIdentifier(row.get("OWNER")) + "." + plugin.quoteIdentifier(row.get("TABLE_NAME"));
    }
}
