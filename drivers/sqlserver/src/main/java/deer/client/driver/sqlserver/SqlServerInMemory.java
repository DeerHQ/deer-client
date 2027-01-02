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

    /** Le colonne di una tabella (o di un tipo tabella) come testo T-SQL; {@code %s} è l'object_id. */
    private static final String COLUMNS = "STUFF((SELECT ',' + CHAR(10) + '    ' + QUOTENAME(c.name) + ' ' "
            + "+ TYPE_NAME(c.user_type_id) + CASE WHEN TYPE_NAME(c.user_type_id) IN ('varchar', 'char', "
            + "'varbinary', 'binary') THEN '(' + CASE WHEN c.max_length < 0 THEN 'max' ELSE CAST(c.max_length "
            + "AS varchar) END + ')' WHEN TYPE_NAME(c.user_type_id) IN ('nvarchar', 'nchar') THEN '(' + CASE "
            + "WHEN c.max_length < 0 THEN 'max' ELSE CAST(c.max_length / 2 AS varchar) END + ')' "
            + "WHEN TYPE_NAME(c.user_type_id) IN ('decimal', 'numeric') THEN '(' + CAST(c.precision AS varchar) "
            + "+ ',' + CAST(c.scale AS varchar) + ')' WHEN TYPE_NAME(c.user_type_id) IN ('datetime2', 'time') "
            + "THEN '(' + CAST(c.scale AS varchar) + ')' ELSE '' END + CASE WHEN c.is_identity = 1 "
            + "THEN ' IDENTITY(1,1)' ELSE '' END + CASE WHEN c.is_nullable = 0 THEN ' NOT NULL' ELSE '' END "
            + "FROM sys.columns c WHERE c.object_id = %s AND c.is_computed = 0 ORDER BY c.column_id "
            + "FOR XML PATH(''), TYPE).value('.', 'nvarchar(max)'), 1, 2, '')";

    /** I nomi delle colonne di un indice, o di tutta la tabella. */
    private static final String NAMES = "STUFF((SELECT ', ' + QUOTENAME(c.name) FROM sys.columns c%s "
            + "FOR XML PATH(''), TYPE).value('.', 'nvarchar(max)'), 1, 2, '')";

    private static final String KEY = " JOIN sys.index_columns k ON k.object_id = c.object_id AND k.column_id = "
            + "c.column_id JOIN sys.indexes i ON i.object_id = k.object_id AND i.index_id = k.index_id "
            + "WHERE i.is_primary_key = 1 AND c.object_id = t.object_id ORDER BY k.key_ordinal";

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
                        + "FROM sys.dm_os_sys_info) AS SINCE, "
                        + "(SELECT SUM(row_count) FROM sys.dm_db_partition_stats s WHERE s.object_id = t.object_id "
                        + "AND s.index_id < 2) AS ROW_TOTAL, " + NAMES.formatted(KEY) + " AS KEY_COLUMNS, "
                        + NAMES.formatted(" WHERE c.object_id = t.object_id AND c.is_computed = 0 "
                                + "ORDER BY c.column_id") + " AS COLUMN_NAMES, " + COLUMNS.formatted("t.object_id")
                        + " AS DEFINITION FROM sys.tables t JOIN sys.dm_db_index_usage_stats u "
                        + "ON u.object_id = t.object_id AND u.database_id = DB_ID() WHERE t.is_memory_optimized = 0 "
                        + "GROUP BY t.schema_id, t.name, t.object_id HAVING SUM(u.user_updates) + SUM(u.user_seeks "
                        + "+ u.user_scans + u.user_lookups) > 0 ORDER BY 4 DESC"),
                view("imo.types", IMO_TYPES, IMO_HELP, "SELECT SCHEMA_NAME(t.schema_id) AS SCHEMA_NAME, "
                        + "t.name AS TYPE_NAME, 'CREATE TYPE ' + QUOTENAME(SCHEMA_NAME(t.schema_id)) + '.' "
                        + "+ QUOTENAME(t.name) + ' AS TABLE (' + CHAR(10) + "
                        + COLUMNS.formatted("t.type_table_object_id") + " + ISNULL((SELECT ',' + CHAR(10) "
                        + "+ '    INDEX ' + QUOTENAME(i.name) + ' NONCLUSTERED' + CASE WHEN h.bucket_count IS NULL "
                        + "THEN '' ELSE ' HASH' END + ' (' + STUFF((SELECT ', ' + QUOTENAME(c.name) FROM "
                        + "sys.index_columns k JOIN sys.columns c ON c.object_id = k.object_id AND c.column_id = "
                        + "k.column_id WHERE k.object_id = i.object_id AND k.index_id = i.index_id "
                        + "ORDER BY k.key_ordinal FOR XML PATH(''), TYPE).value('.', 'nvarchar(max)'), 1, 2, '') "
                        + "+ ')' + ISNULL(' WITH (BUCKET_COUNT = ' + CAST(h.bucket_count AS varchar) + ')', '') "
                        + "FROM sys.indexes i LEFT JOIN sys.hash_indexes h ON h.object_id = i.object_id "
                        + "AND h.index_id = i.index_id WHERE i.object_id = t.type_table_object_id AND i.index_id > 0 "
                        + "FOR XML PATH(''), TYPE).value('.', 'nvarchar(max)'), '') + CHAR(10) "
                        + "+ ') WITH (MEMORY_OPTIMIZED = ON);' AS SCRIPT FROM sys.table_types t "
                        + "WHERE t.is_memory_optimized = 1 ORDER BY 1, 2")));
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
            case "imo.candidates" -> List.of(query("imo.convert", IMO_CONVERT, true, (r, v) -> conversion(
                    r.get("SCHEMA_NAME"), r.get("TABLE_NAME"), r.get("DEFINITION"), r.get("COLUMN_NAMES"),
                    r.get("KEY_COLUMNS"), Long.parseLong(r.getOrDefault("ROW_TOTAL", "0").trim()))),
                    query("imo.obstacles", IMO_OBSTACLES, true, (r, v) -> {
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
            case "imo.types" -> List.of(query("imo.type", IMO_TYPE_SCRIPT, true, (r, v) -> r.get("SCRIPT")));
            default -> List.of();
        };
    }

    /**
     * La copia in memoria con la verifica: l'originale non si tocca, lo scambio dei nomi resta commentato.
     */
    static String conversion(String schema, String name, String definition, String names, String key,
            long rows) {
        if (key == null || key.isBlank()) {
            return "-- A primary key is required before converting " + name + ".";
        }
        String source = bracket(schema) + "." + bracket(name);
        String copy = bracket(schema) + "." + bracket(name + "_mem");
        boolean identity = definition.contains(" IDENTITY(1,1)");
        long buckets = Math.max(1024, rows * 2);
        return "CREATE TABLE " + copy + " (\n" + definition + ",\n    PRIMARY KEY NONCLUSTERED HASH (" + key
                + ") WITH (BUCKET_COUNT = " + buckets + ")\n) WITH (MEMORY_OPTIMIZED = ON, "
                + "DURABILITY = SCHEMA_AND_DATA);\n\n"
                + (identity ? "SET IDENTITY_INSERT " + copy + " ON;\n" : "")
                + "INSERT INTO " + copy + " (" + names + ")\nSELECT " + names + " FROM " + source + ";\n"
                + (identity ? "SET IDENTITY_INSERT " + copy + " OFF;\n" : "")
                + "\n-- check: same counts and no rows from the two EXCEPT\n"
                + "SELECT (SELECT COUNT_BIG(*) FROM " + source + ") AS ORIGINAL_ROWS, (SELECT COUNT_BIG(*) FROM "
                + copy + ") AS COPY_ROWS;\n"
                + "SELECT " + names + " FROM " + source + " EXCEPT SELECT " + names + " FROM " + copy + ";\n"
                + "SELECT " + names + " FROM " + copy + " EXCEPT SELECT " + names + " FROM " + source + ";\n"
                + "\n-- only after the check; indexes, constraints and permissions of the original must be redone\n"
                + "-- EXEC sp_rename '" + source.replace("'", "''") + "', '" + (name + "_disk").replace("'", "''")
                + "';\n"
                + "-- EXEC sp_rename '" + copy.replace("'", "''") + "', '" + name.replace("'", "''") + "';\n";
    }

    private static String bracket(String name) {
        return "[" + name.replace("]", "]]") + "]";
    }

    private static String table(SqlServerPlugin plugin, Map<String, String> row) {
        return plugin.quoteIdentifier(row.get("SCHEMA_NAME")) + "." + plugin.quoteIdentifier(row.get("TABLE_NAME"));
    }
}
