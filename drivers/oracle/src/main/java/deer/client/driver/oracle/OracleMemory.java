package deer.client.driver.oracle;

import static deer.client.db.admin.ToolKit.change;
import static deer.client.db.admin.ToolKit.query;
import static deer.client.db.admin.ToolKit.view;
import static deer.client.db.admin.ToolText.*;

import deer.client.core.Explanation;
import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ToolKit;
import deer.client.db.admin.ToolArea;
import java.util.List;
import java.util.Map;

/** Aree SGA e PGA, contenuto di buffer cache e shared pool e viste di consiglio. */
final class OracleMemory {
    private OracleMemory() {}

    static ToolArea area() {
        return new ToolArea("mem", MEM.text(), List.of(
                view("mem.sga", MEM_COMPONENTS, MEM_ORA_HELP, "SELECT name AS COMPONENT, ROUND(bytes / 1048576) AS MB, "
                        + "resizeable AS RESIZEABLE FROM v$sgainfo"),
                view("mem.pga", MEM_PGA, MEM_ORA_HELP, "SELECT name AS ITEM, value AS VALUE, unit AS UNIT FROM v$pgastat"),
                view("mem.objects", MEM_OBJECTS, MEM_HEAVY, "SELECT o.owner AS OWNER, o.object_name AS OBJECT_NAME, "
                        + "COUNT(*) AS BLOCKS FROM v$bh b JOIN dba_objects o ON o.data_object_id = b.objd "
                        + "WHERE b.status <> 'free' GROUP BY o.owner, o.object_name ORDER BY 3 DESC "
                        + "FETCH FIRST 200 ROWS ONLY"),
                view("mem.pool", MEM_POOL, MEM_ORA_HELP, "SELECT name AS ITEM, ROUND(bytes / 1048576, 1) AS MB "
                        + "FROM v$sgastat WHERE pool = 'shared pool' ORDER BY bytes DESC FETCH FIRST 100 ROWS ONLY"),
                view("mem.poolobjects", MEM_POOL_OBJECTS, MEM_HEAVY, "SELECT owner AS OWNER, name AS OBJECT_NAME, "
                        + "type AS KIND, ROUND(sharable_mem / 1024) AS KB, loads AS LOADS, executions AS EXECUTIONS "
                        + "FROM v$db_object_cache WHERE owner IS NOT NULL AND sharable_mem > 0 "
                        + "ORDER BY sharable_mem DESC FETCH FIRST 200 ROWS ONLY"),
                view("mem.sgaadvice", MEM_SGA_ADVICE, MEM_ADVICE_HELP, "SELECT sga_size AS SIZE_MB, "
                        + "sga_size_factor AS FACTOR, estd_db_time AS ESTIMATED_DB_TIME FROM v$sga_target_advice ORDER BY 1"),
                view("mem.pgaadvice", MEM_PGA_ADVICE, MEM_ADVICE_HELP, "SELECT ROUND(pga_target_for_estimate / 1048576) "
                        + "AS SIZE_MB, pga_target_factor AS FACTOR, advice_status AS STATUS, "
                        + "estd_pga_cache_hit_percentage AS ESTIMATED_HIT, estd_overalloc_count AS OVERALLOC "
                        + "FROM v$pga_target_advice ORDER BY 1"),
                view("mem.cacheadvice", MEM_CACHE_ADVICE, MEM_ADVICE_HELP, "SELECT name AS POOL, size_for_estimate "
                        + "AS SIZE_MB, size_factor AS FACTOR, advice_status AS STATUS, estd_physical_reads "
                        + "AS ESTIMATED_READS FROM v$db_cache_advice ORDER BY 1, 2"),
                view("mem.pooladvice", MEM_POOL_ADVICE, MEM_ADVICE_HELP, "SELECT shared_pool_size_for_estimate AS SIZE_MB, "
                        + "shared_pool_size_factor AS FACTOR, estd_lc_time_saved AS ESTIMATED_SAVED "
                        + "FROM v$shared_pool_advice ORDER BY 1"),
                view("mem.settings", MEM_SETTINGS, MEM_ORA_HELP, "SELECT name AS PARAMETER, value AS VALUE, "
                        + "CASE WHEN issys_modifiable = 'FALSE' THEN 'YES' ELSE 'NO' END AS RESTART FROM v$system_parameter "
                        + "WHERE name IN ('memory_target', 'sga_target', 'sga_max_size', 'pga_aggregate_target', "
                        + "'db_cache_size', 'shared_pool_size') ORDER BY 1")));
    }

    static List<InstanceAction> actions(String viewId) {
        return switch (viewId) {
            case "mem.settings" -> List.of(change("mem.set", MEM_CHANGE, MEM_CHANGE_NOTE, true, null, (r, v) -> List.of(
                    "-- undo: " + alter(r, r.get("VALUE")) + "\n" + alter(r, v.get(0))), MEM_VALUE_BYTES));
            case "mem.objects" -> List.of(query("mem.open", MEM_OPEN, true, (r, v) ->
                    "SELECT * FROM \"" + r.get("OWNER").replace("\"", "\"\"") + "\".\""
                            + r.get("OBJECT_NAME").replace("\"", "\"\"") + "\" FETCH FIRST 100 ROWS ONLY"));
            case "mem.poolobjects" -> List.of(query("mem.open", MEM_OPEN, true, (r, v) ->
                    "TABLE".equals(r.get("KIND")) || "VIEW".equals(r.get("KIND"))
                            ? "SELECT * FROM \"" + r.get("OWNER").replace("\"", "\"\"") + "\".\""
                                    + r.get("OBJECT_NAME").replace("\"", "\"\"") + "\" FETCH FIRST 100 ROWS ONLY"
                            : "SELECT type, line, text FROM dba_source WHERE owner = " + ToolKit.literal(r.get("OWNER"))
                                    + " AND name = " + ToolKit.literal(r.get("OBJECT_NAME")) + " ORDER BY type, line"));
            default -> List.of();
        };
    }

    /** Senza raccolta le viste di consiglio sono vuote o spente: lo si dice invece di mostrare una curva. */
    static List<Explanation> warnings(String viewId, List<Map<String, String>> rows) {
        boolean off = viewId.endsWith("advice")
                && (rows.isEmpty() || rows.stream().anyMatch(r -> "OFF".equalsIgnoreCase(r.get("STATUS"))));
        return off ? List.of(MEM_ADVICE_OFF.text()) : List.of();
    }

    private static String alter(Map<String, String> row, String value) {
        if (!value.trim().matches("\\d+[KMGkmg]?") || !row.get("PARAMETER").matches("[a-z_]+")) {
            throw new IllegalArgumentException(value);
        }
        return "ALTER SYSTEM SET " + row.get("PARAMETER") + " = " + value.trim() + " SCOPE = "
                + ("YES".equals(row.get("RESTART")) ? "SPFILE" : "BOTH");
    }
}
