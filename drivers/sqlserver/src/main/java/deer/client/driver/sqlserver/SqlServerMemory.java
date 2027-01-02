package deer.client.driver.sqlserver;

import static deer.client.db.admin.ToolKit.change;
import static deer.client.db.admin.ToolKit.query;
import static deer.client.db.admin.ToolKit.view;
import static deer.client.db.admin.ToolText.*;

import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ToolArea;
import java.util.List;
import java.util.Map;

/** Chi usa la memoria dell'istanza: componenti, database, oggetti, piani usa e getta e concessioni. */
final class SqlServerMemory {
    private SqlServerMemory() {}

    static ToolArea area() {
        return new ToolArea("mem", MEM.text(), List.of(
                view("mem.clerks", MEM_COMPONENTS, MEM_HELP, "SELECT type AS COMPONENT, SUM(pages_kb) / 1024 AS MB "
                        + "FROM sys.dm_os_memory_clerks GROUP BY type HAVING SUM(pages_kb) >= 1024 ORDER BY 2 DESC"),
                view("mem.databases", MEM_DATABASES, MEM_HEAVY, "SELECT COALESCE(DB_NAME(database_id), 'resource') "
                        + "AS DATABASE_NAME, COUNT_BIG(*) * 8 / 1024 AS MB FROM sys.dm_os_buffer_descriptors "
                        + "GROUP BY database_id ORDER BY 2 DESC"),
                view("mem.objects", MEM_OBJECTS, MEM_HEAVY, "SELECT TOP 200 OBJECT_SCHEMA_NAME(p.object_id) "
                        + "AS SCHEMA_NAME, OBJECT_NAME(p.object_id) AS OBJECT_NAME, COUNT_BIG(*) * 8 / 1024.0 AS MB "
                        + "FROM sys.dm_os_buffer_descriptors b JOIN sys.allocation_units a "
                        + "ON a.allocation_unit_id = b.allocation_unit_id JOIN sys.partitions p "
                        + "ON p.hobt_id = a.container_id WHERE b.database_id = DB_ID() "
                        + "AND OBJECTPROPERTY(p.object_id, 'IsUserTable') = 1 GROUP BY p.object_id ORDER BY 3 DESC"),
                view("mem.plans", MEM_PLANS, MEM_HEAVY, "SELECT TOP 200 p.size_in_bytes / 1024 AS KB, "
                        + "p.objtype AS KIND, LEFT(t.text, 400) AS SQL_TEXT FROM sys.dm_exec_cached_plans p "
                        + "CROSS APPLY sys.dm_exec_sql_text(p.plan_handle) t WHERE p.usecounts = 1 "
                        + "ORDER BY p.size_in_bytes DESC"),
                view("mem.grants", MEM_GRANTS, MEM_HELP, "SELECT session_id AS SESSION_ID, "
                        + "CASE WHEN grant_time IS NULL THEN 'WAITING' ELSE 'GRANTED' END AS STATE, "
                        + "requested_memory_kb / 1024 AS REQUESTED_MB, granted_memory_kb / 1024 AS GRANTED_MB, "
                        + "wait_time_ms AS WAIT_MS FROM sys.dm_exec_query_memory_grants ORDER BY 2 DESC, 3 DESC"),
                view("mem.settings", MEM_SETTINGS, MEM_HELP, "SELECT name AS PARAMETER, "
                        + "CAST(value AS bigint) AS VALUE, CAST(value_in_use AS bigint) AS IN_USE, "
                        + "CASE WHEN is_dynamic = 1 THEN 'NO' ELSE 'YES' END AS RESTART FROM sys.configurations "
                        + "WHERE name IN ('min server memory (MB)', 'max server memory (MB)', "
                        + "'optimize for ad hoc workloads') ORDER BY 1")));
    }

    static List<InstanceAction> actions(String viewId) {
        return switch (viewId) {
            case "mem.settings" -> List.of(change("mem.set", MEM_CHANGE, MEM_CHANGE_NOTE, true, null, (r, v) -> List.of(
                    "-- undo: " + configure(r, r.get("VALUE")) + "\n" + configure(r, v.get(0))), MEM_VALUE));
            case "mem.grants" -> List.of(query("mem.session", MEM_OPEN, true, (r, v) ->
                    "SELECT r.session_id, r.status, r.wait_type, t.text FROM sys.dm_exec_requests r "
                            + "CROSS APPLY sys.dm_exec_sql_text(r.sql_handle) t WHERE r.session_id = "
                            + Long.parseLong(r.get("SESSION_ID")) + ";"));
            case "mem.objects" -> List.of(query("mem.open", MEM_OPEN, true, (r, v) ->
                    "SELECT TOP 100 * FROM " + bracket(r.get("SCHEMA_NAME")) + "." + bracket(r.get("OBJECT_NAME")) + ";"));
            case "mem.plans" -> List.of(query("mem.query", MEM_OPEN_QUERY, true, (r, v) -> r.get("SQL_TEXT")));
            default -> List.of();
        };
    }

    private static String bracket(String name) {
        return "[" + name.replace("]", "]]") + "]";
    }

    private static String configure(Map<String, String> row, String value) {
        return "EXEC sp_configure 'show advanced options', 1; RECONFIGURE; EXEC sp_configure '"
                + row.get("PARAMETER").replace("'", "''") + "', " + Long.parseLong(value.trim()) + "; RECONFIGURE;";
    }
}
