package deer.client.driver.sqlserver;

import static deer.client.db.admin.ToolKit.change;
import static deer.client.db.admin.ToolKit.query;
import static deer.client.db.admin.ToolKit.view;
import static deer.client.db.admin.ToolText.*;

import deer.client.core.Explanation;
import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ToolArea;
import java.util.List;
import java.util.Map;

/** Tabelle ottimizzate per la memoria: consumo, indici hash, procedure native, candidati e ostacoli. */
final class SqlServerInMemory {
    private SqlServerInMemory() {}

    static ToolArea area() {
        return new ToolArea("imo", IMO.text(), List.of(
                view("imo.tables", IMO_TABLES, IMO_HELP, "SELECT SCHEMA_NAME(t.schema_id) AS SCHEMA_NAME, "
                        + "t.name AS TABLE_NAME, t.durability_desc AS DURABILITY, "
                        + "m.memory_used_by_table_kb AS TABLE_KB, m.memory_used_by_indexes_kb AS INDEX_KB "
                        + "FROM sys.tables t LEFT JOIN sys.dm_db_xtp_table_memory_stats m ON m.object_id = t.object_id "
                        + "WHERE t.is_memory_optimized = 1 ORDER BY 1, 2"),
                view("imo.hash", IMO_HASH, IMO_HELP, "SELECT OBJECT_SCHEMA_NAME(s.object_id) AS SCHEMA_NAME, "
                        + "OBJECT_NAME(s.object_id) AS TABLE_NAME, i.name AS INDEX_NAME, s.total_bucket_count AS BUCKETS, "
                        + "s.empty_bucket_count AS EMPTY_BUCKETS, s.avg_chain_length AS AVG_CHAIN, "
                        + "s.max_chain_length AS MAX_CHAIN FROM sys.dm_db_xtp_hash_index_stats s JOIN sys.indexes i "
                        + "ON i.object_id = s.object_id AND i.index_id = s.index_id ORDER BY s.avg_chain_length DESC"),
                view("imo.native", IMO_NATIVE, IMO_HELP, "SELECT OBJECT_SCHEMA_NAME(object_id) AS SCHEMA_NAME, "
                        + "OBJECT_NAME(object_id) AS MODULE_NAME, definition AS DEFINITION FROM sys.sql_modules "
                        + "WHERE uses_native_compilation = 1 ORDER BY 1, 2"),
                view("imo.candidates", IMO_CANDIDATES, IMO_CANDIDATES_HELP, "SELECT SCHEMA_NAME(t.schema_id) "
                        + "AS SCHEMA_NAME, t.name AS TABLE_NAME, SUM(u.user_seeks + u.user_scans + u.user_lookups) "
                        + "AS READS, SUM(u.user_updates) AS WRITES, (SELECT sqlserver_start_time "
                        + "FROM sys.dm_os_sys_info) AS SINCE FROM sys.tables t JOIN sys.dm_db_index_usage_stats u "
                        + "ON u.object_id = t.object_id AND u.database_id = DB_ID() WHERE t.is_memory_optimized = 0 "
                        + "GROUP BY t.schema_id, t.name HAVING SUM(u.user_updates) + SUM(u.user_seeks "
                        + "+ u.user_scans + u.user_lookups) > 0 ORDER BY 4 DESC")));
    }

    static List<Explanation> warnings(List<Map<String, String>> rows) {
        long longChains = rows.stream().filter(r -> longChain(r.get("AVG_CHAIN"))).count();
        return longChains == 0 ? List.of() : List.of(Explanation.of(IMO_CHAINS, longChains));
    }

    /** Oltre due righe per catena i bucket sono troppo pochi, o la chiave ha troppi doppioni. */
    static boolean longChain(String average) {
        return average != null && !average.isBlank() && Double.parseDouble(average) > 2;
    }

    static List<InstanceAction> actions(String viewId, SqlServerPlugin plugin) {
        return switch (viewId) {
            case "imo.tables" -> List.of(query("imo.new", IMO_NEW, false, (r, v) -> "CREATE TABLE dbo.NewTable (\n"
                    + "    id int NOT NULL,\n    name nvarchar(100) NOT NULL,\n"
                    + "    PRIMARY KEY NONCLUSTERED HASH (id) WITH (BUCKET_COUNT = 1024)\n"
                    + ") WITH (MEMORY_OPTIMIZED = ON, DURABILITY = SCHEMA_AND_DATA);"));
            case "imo.hash" -> List.of(change("imo.buckets", IMO_BUCKETS, IMO_BUCKETS_NOTE, true, null,
                    (r, v) -> List.of("ALTER TABLE " + table(plugin, r) + " ALTER INDEX "
                            + plugin.quoteIdentifier(r.get("INDEX_NAME")) + " REBUILD WITH (BUCKET_COUNT = "
                            + Long.parseLong(v.get(0).trim()) + ");"), IMO_BUCKET_COUNT));
            case "imo.candidates" -> List.of(query("imo.obstacles", IMO_OBSTACLES, true, (r, v) -> {
                String id = "OBJECT_ID(N'" + table(plugin, r).replace("'", "''") + "')";
                return "SELECT 'column type: ' + c.name + ' ' + TYPE_NAME(c.user_type_id) AS OBSTACLE "
                        + "FROM sys.columns c WHERE c.object_id = " + id + " AND TYPE_NAME(c.system_type_id) IN "
                        + "('xml', 'datetimeoffset', 'sql_variant', 'geography', 'geometry', 'hierarchyid', "
                        + "'text', 'ntext', 'image', 'timestamp')\n"
                        + "UNION ALL SELECT 'trigger (must be natively compiled): ' + name FROM sys.triggers "
                        + "WHERE parent_id = " + id + "\n"
                        + "UNION ALL SELECT 'foreign key to or from a disk table: ' + name FROM sys.foreign_keys "
                        + "WHERE parent_object_id = " + id + " OR referenced_object_id = " + id + "\n"
                        + "UNION ALL SELECT 'index type: ' + name + ' ' + type_desc FROM sys.indexes "
                        + "WHERE object_id = " + id + " AND type IN (3, 4, 6)\n"
                        + "UNION ALL SELECT 'database has no MEMORY_OPTIMIZED_DATA filegroup' WHERE NOT EXISTS "
                        + "(SELECT 1 FROM sys.filegroups WHERE type = 'FX')\n"
                        + "UNION ALL SELECT 'data to load, about ' + CAST(SUM(used_page_count) * 16 / 1024 AS varchar) "
                        + "+ ' MB of memory' FROM sys.dm_db_partition_stats WHERE object_id = " + id + ";";
            }));
            default -> List.of();
        };
    }

    private static String table(SqlServerPlugin plugin, Map<String, String> row) {
        return plugin.quoteIdentifier(row.get("SCHEMA_NAME")) + "." + plugin.quoteIdentifier(row.get("TABLE_NAME"));
    }
}
