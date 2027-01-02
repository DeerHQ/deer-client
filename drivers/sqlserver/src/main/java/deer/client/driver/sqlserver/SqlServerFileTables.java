package deer.client.driver.sqlserver;

import static deer.client.db.admin.ToolKit.change;
import static deer.client.db.admin.ToolKit.query;
import static deer.client.db.admin.ToolKit.view;
import static deer.client.db.admin.ToolText.*;

import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ToolArea;
import java.util.List;
import java.util.Map;

/** FileTable: requisiti, tabelle, albero dei file, spazio e file aperti. */
final class SqlServerFileTables {
    private SqlServerFileTables() {}

    static ToolArea area() {
        return new ToolArea("ft", FT.text(), List.of(
                view("ft.status", FT_STATUS, FT_HELP, "SELECT 'instance: FILESTREAM access level (needs 2)' AS REQUIREMENT, "
                        + "CAST(SERVERPROPERTY('FilestreamEffectiveLevel') AS nvarchar(200)) AS VALUE\n"
                        + "UNION ALL SELECT 'database: FILESTREAM filegroup', (SELECT TOP 1 name FROM sys.filegroups "
                        + "WHERE type = 'FD')\n"
                        + "UNION ALL SELECT 'database: directory name', directory_name "
                        + "FROM sys.database_filestream_options WHERE database_id = DB_ID()\n"
                        + "UNION ALL SELECT 'database: non transacted access', non_transacted_access_desc "
                        + "FROM sys.database_filestream_options WHERE database_id = DB_ID()"),
                view("ft.tables", FT_TABLES, FT_HELP, "SELECT SCHEMA_NAME(t.schema_id) AS SCHEMA_NAME, "
                        + "t.name AS TABLE_NAME, f.directory_name AS DIRECTORY, f.is_enabled AS ENABLED, "
                        + "(SELECT SUM(used_page_count) * 8 FROM sys.dm_db_partition_stats s "
                        + "WHERE s.object_id = t.object_id) AS TABLE_KB FROM sys.filetables f "
                        + "JOIN sys.tables t ON t.object_id = f.object_id ORDER BY 1, 2"),
                view("ft.handles", FT_HANDLES, FT_HELP, "SELECT OBJECT_NAME(object_id) AS TABLE_NAME, "
                        + "correlation_process_id AS PROCESS_ID, state_desc AS STATE, open_time AS OPENED "
                        + "FROM sys.dm_filestream_non_transacted_handles WHERE database_id = DB_ID()")));
    }

    static List<InstanceAction> actions(String viewId, SqlServerPlugin plugin) {
        return switch (viewId) {
            case "ft.status" -> List.of(change("ft.enable", FT_ENABLE, FT_ENABLE_NOTE, false, null, (r, v) -> List.of(
                    "ALTER DATABASE CURRENT SET FILESTREAM (NON_TRANSACTED_ACCESS = FULL, DIRECTORY_NAME = "
                            + n(v.get(0)) + ");"), FT_DIRECTORY));
            case "ft.tables" -> List.of(
                    change("ft.create", FT_CREATE, FT_CREATE_NOTE, false, null, (r, v) -> List.of(
                            "CREATE TABLE " + plugin.quoteIdentifier(v.get(0)) + "." + plugin.quoteIdentifier(v.get(1))
                                    + " AS FILETABLE WITH (FILETABLE_DIRECTORY = " + n(v.get(2)) + ");"),
                            SCHEMA, TABLE, FT_DIRECTORY),
                    query("ft.tree", FT_TREE, true, (r, v) -> "SELECT file_stream.GetFileNamespacePath() AS path, "
                            + "is_directory, cached_file_size, creation_time, last_write_time\nFROM " + table(plugin, r)
                            + "\nORDER BY path_locator;"),
                    change("ft.rename", FT_RENAME, FT_FILE_NOTE, true, null, (r, v) -> List.of(
                            "UPDATE " + table(plugin, r) + " SET name = " + n(v.get(1)) + " WHERE name = "
                                    + n(v.get(0)) + ";"), FT_FILE, FT_NEW_NAME),
                    change("ft.delete", FT_DELETE, FT_FILE_NOTE, true, "TABLE_NAME", (r, v) -> List.of(
                            "DELETE FROM " + table(plugin, r) + " WHERE name = " + n(v.get(0)) + ";"), FT_FILE));
            default -> List.of();
        };
    }

    private static String table(SqlServerPlugin plugin, Map<String, String> row) {
        return plugin.quoteIdentifier(row.get("SCHEMA_NAME")) + "." + plugin.quoteIdentifier(row.get("TABLE_NAME"));
    }

    private static String n(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }
}
