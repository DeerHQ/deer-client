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

/** Le modifiche ai dati: cattura (CDC) e tracciamento (change tracking). */
final class SqlServerChanges {
    private SqlServerChanges() {}

    static ToolArea area() {
        return new ToolArea("cdc", CDC.text(), List.of(
                view("cdc.databases", CDC_DATABASES, CDC_HELP, "SELECT d.name AS DATABASE_NAME, "
                        + "CAST(d.is_cdc_enabled AS int) AS CDC, CASE WHEN t.database_id IS NULL THEN 0 ELSE 1 END "
                        + "AS CHANGE_TRACKING, t.retention_period AS CT_RETENTION, "
                        + "t.retention_period_units_desc AS CT_UNIT, d.log_reuse_wait_desc AS LOG_REUSE_WAIT, "
                        + "(SELECT SUM(CAST(f.size AS bigint)) * 8 / 1024 FROM sys.master_files f "
                        + "WHERE f.database_id = d.database_id AND f.type = 1) AS LOG_MB FROM sys.databases d "
                        + "LEFT JOIN sys.change_tracking_databases t ON t.database_id = d.database_id "
                        + "WHERE d.database_id > 4 ORDER BY 1"),
                view("cdc.tables", CDC_TABLES, CDC_HELP, "SELECT SCHEMA_NAME(t.schema_id) AS SCHEMA_NAME, "
                        + "t.name AS TABLE_NAME, CAST(t.is_tracked_by_cdc AS int) AS CDC, "
                        + "CASE WHEN c.object_id IS NULL THEN 0 ELSE 1 END AS CHANGE_TRACKING, "
                        + "CHANGE_TRACKING_MIN_VALID_VERSION(t.object_id) AS CT_MIN_VERSION, "
                        + "CHANGE_TRACKING_CURRENT_VERSION() AS CT_CURRENT_VERSION FROM sys.tables t "
                        + "LEFT JOIN sys.change_tracking_tables c ON c.object_id = t.object_id "
                        + "WHERE t.is_ms_shipped = 0 ORDER BY 1, 2"),
                view("cdc.instances", CDC_INSTANCES, CDC_ENABLE_FIRST, "SELECT c.capture_instance AS "
                        + "CAPTURE_INSTANCE, OBJECT_SCHEMA_NAME(c.source_object_id) AS SCHEMA_NAME, "
                        + "OBJECT_NAME(c.source_object_id) AS TABLE_NAME, "
                        + "sys.fn_cdc_map_lsn_to_time(sys.fn_cdc_get_min_lsn(c.capture_instance)) AS AVAILABLE_FROM, "
                        + "(SELECT COUNT(*) FROM cdc.ddl_history h WHERE h.source_object_id = c.source_object_id) "
                        + "AS DDL_CHANGES, c.role_name AS ROLE_NAME FROM cdc.change_tables c ORDER BY 2, 3"),
                view("cdc.jobs", CDC_JOBS, CDC_ENABLE_FIRST, "SELECT c.job_type AS JOB_TYPE, j.name AS JOB, "
                        + "CASE WHEN EXISTS (SELECT 1 FROM msdb.dbo.sysjobactivity a WHERE a.job_id = c.job_id "
                        + "AND a.start_execution_date IS NOT NULL AND a.stop_execution_date IS NULL AND "
                        + "a.session_id = (SELECT MAX(session_id) FROM msdb.dbo.syssessions)) THEN 1 ELSE 0 END "
                        + "AS RUNNING, DATEDIFF(minute, sys.fn_cdc_map_lsn_to_time(sys.fn_cdc_get_max_lsn()), "
                        + "GETDATE()) AS LAG_MINUTES, c.retention AS RETENTION_MINUTES FROM msdb.dbo.cdc_jobs c "
                        + "JOIN msdb.dbo.sysjobs j ON j.job_id = c.job_id WHERE c.database_id = DB_ID() ORDER BY 1"),
                view("cdc.errors", CDC_ERRORS, CDC_HELP, "SELECT TOP 200 entry_time AS TIME, error_number AS "
                        + "ERROR_NUMBER, error_message AS MESSAGE FROM sys.dm_cdc_errors ORDER BY entry_time DESC")));
    }

    static List<Explanation> warnings(String viewId, List<Map<String, String>> rows) {
        return rows.stream().flatMap(r -> {
            if (viewId.equals("cdc.instances") && !r.getOrDefault("DDL_CHANGES", "0").equals("0")) {
                return java.util.stream.Stream.of(Explanation.of(CDC_STRUCTURE, r.get("TABLE_NAME")));
            }
            if (viewId.equals("cdc.jobs") && r.getOrDefault("JOB_TYPE", "").equals("capture")
                    && r.getOrDefault("RUNNING", "").equals("0")) {
                return java.util.stream.Stream.of(Explanation.of(CDC_STOPPED, r.getOrDefault("LAG_MINUTES", "?")));
            }
            return java.util.stream.Stream.empty();
        }).toList();
    }

    static List<InstanceAction> actions(String viewId, SqlServerPlugin plugin) {
        return switch (viewId) {
            case "cdc.databases" -> List.of(
                    change("cdc.on", CDC_ENABLE, CDC_ENABLE_NOTE, true, null, (r, v) -> List.of(
                            "EXEC " + plugin.quoteIdentifier(r.get("DATABASE_NAME")) + ".sys.sp_cdc_enable_db;")),
                    change("cdc.off", CDC_DISABLE, CDC_DISABLE_NOTE, true, "DATABASE_NAME", (r, v) -> List.of(
                            "EXEC " + plugin.quoteIdentifier(r.get("DATABASE_NAME")) + ".sys.sp_cdc_disable_db;")),
                    change("ct.on", CT_ENABLE, CT_ENABLE_NOTE, true, null, (r, v) -> List.of(
                            "ALTER DATABASE " + plugin.quoteIdentifier(r.get("DATABASE_NAME"))
                                    + " SET CHANGE_TRACKING = ON (CHANGE_RETENTION = "
                                    + SqlServerAvailability.number(v.get(0)) + " DAYS, AUTO_CLEANUP = ON);"),
                            RETENTION_DAYS),
                    change("ct.off", CT_DISABLE, CT_DISABLE_NOTE, true, "DATABASE_NAME", (r, v) -> List.of(
                            "ALTER DATABASE " + plugin.quoteIdentifier(r.get("DATABASE_NAME"))
                                    + " SET CHANGE_TRACKING = OFF;")));
            case "cdc.tables" -> List.of(
                    change("cdc.tableOn", CDC_ENABLE, CDC_TABLE_NOTE, true, null, (r, v) -> List.of(
                            "EXEC sys.sp_cdc_enable_table @source_schema = " + n(r.get("SCHEMA_NAME"))
                                    + ", @source_name = " + n(r.get("TABLE_NAME")) + ", @role_name = "
                                    + (v.get(0).isBlank() ? "NULL" : n(v.get(0)))
                                    + (v.get(1).isBlank() ? "" : ", @captured_column_list = " + n(v.get(1))) + ";"),
                            ROLE_OPT, COLUMNS_OPT),
                    change("cdc.tableOff", CDC_DISABLE, CDC_DISABLE_NOTE, true, "TABLE_NAME", (r, v) -> List.of(
                            "EXEC sys.sp_cdc_disable_table @source_schema = " + n(r.get("SCHEMA_NAME"))
                                    + ", @source_name = " + n(r.get("TABLE_NAME"))
                                    + ", @capture_instance = N'all';")),
                    change("ct.tableOn", CT_ENABLE, CT_TABLE_NOTE, true, null, (r, v) -> List.of(
                            "ALTER TABLE " + table(plugin, r)
                                    + " ENABLE CHANGE_TRACKING WITH (TRACK_COLUMNS_UPDATED = ON);")),
                    change("ct.tableOff", CT_DISABLE, CT_DISABLE_NOTE, true, "TABLE_NAME", (r, v) -> List.of(
                            "ALTER TABLE " + table(plugin, r) + " DISABLE CHANGE_TRACKING;")),
                    query("ct.read", CT_CHANGES, true, (r, v) -> trackedChanges(table(plugin, r),
                            SqlServerAvailability.number(v.get(0))), FROM_VERSION));
            case "cdc.instances" -> List.of(query("cdc.read", CDC_CHANGES, true, (r, v) -> capturedChanges(
                    plugin.quoteIdentifier("fn_cdc_get_all_changes_" + r.get("CAPTURE_INSTANCE")),
                    r.get("CAPTURE_INSTANCE"), v.get(0), v.get(1)), FROM_TIME_OPT, TO_TIME_OPT));
            case "cdc.jobs" -> List.of(
                    change("cdc.start", CDC_START, CDC_JOB_NOTE, true, null, (r, v) -> List.of(
                            "EXEC sys.sp_cdc_start_job @job_type = " + n(r.get("JOB_TYPE")) + ";")),
                    change("cdc.stop", CDC_STOP, CDC_JOB_NOTE, true, null, (r, v) -> List.of(
                            "EXEC sys.sp_cdc_stop_job @job_type = " + n(r.get("JOB_TYPE")) + ";")));
            default -> List.of();
        };
    }

    /** Le chiavi e l'operazione: il tracciamento non conserva i valori. Se la versione è troppo vecchia si ferma. */
    static String trackedChanges(String table, long from) {
        return "IF " + from + " < CHANGE_TRACKING_MIN_VALID_VERSION(OBJECT_ID(" + n(table) + "))\n"
                + "    THROW 50000, N'Intervallo non piu disponibile / range no longer available', 1;\n"
                + "SELECT * FROM CHANGETABLE(CHANGES " + table + ", " + from + ") AS c ORDER BY SYS_CHANGE_VERSION;";
    }

    /** I valori prima e dopo; un inizio più vecchio di quanto conservato è un errore, non un elenco parziale. */
    static String capturedChanges(String function, String instance, String from, String to) {
        return "DECLARE @from binary(10) = sys.fn_cdc_get_min_lsn(" + n(instance) + ");\n"
                + "DECLARE @to binary(10) = sys.fn_cdc_get_max_lsn();\n"
                + (from.isBlank() ? "" : "IF " + n(from) + " < sys.fn_cdc_map_lsn_to_time(@from)\n"
                        + "    THROW 50000, N'Intervallo non piu disponibile / range no longer available', 1;\n"
                        + "SET @from = sys.fn_cdc_map_time_to_lsn(N'smallest greater than or equal', " + n(from)
                        + ");\n")
                + (to.isBlank() ? "" : "SET @to = sys.fn_cdc_map_time_to_lsn(N'largest less than or equal', "
                        + n(to) + ");\n")
                + maskedColumns(instance)
                + "DECLARE @sql nvarchar(max) = N'SELECT CASE __$operation WHEN 1 THEN ''delete'' "
                + "WHEN 2 THEN ''insert'' WHEN 3 THEN ''before update'' ELSE ''after update'' END AS operation, "
                + "sys.fn_cdc_map_lsn_to_time(__$start_lsn) AS changed_at, __$start_lsn, __$seqval, ' + @columns\n"
                + "    + N' FROM cdc." + quoted(function) + "(@from, @to, N''all update old'') "
                + "ORDER BY __$start_lsn, __$seqval;';\n"
                + "EXEC sys.sp_executesql @sql, N'@from binary(10), @to binary(10)', @from, @to;";
    }

    /** Le colonne catturate: quelle mascherate nella tabella restano mascherate per chi non ha UNMASK. */
    static String maskedColumns(String instance) {
        return "DECLARE @columns nvarchar(max) = (SELECT STRING_AGG(CAST(CASE WHEN m.column_id IS NULL "
                + "OR HAS_PERMS_BY_NAME(DB_NAME(), 'DATABASE', 'UNMASK') = 1 THEN QUOTENAME(c.column_name)\n"
                + "        ELSE N'CASE WHEN ' + QUOTENAME(c.column_name) + N' IS NULL THEN NULL ELSE ''xxxx'' END "
                + "AS ' + QUOTENAME(c.column_name) END AS nvarchar(max)), N', ') "
                + "WITHIN GROUP (ORDER BY c.column_ordinal)\n"
                + "    FROM cdc.captured_columns c JOIN cdc.change_tables t ON t.object_id = c.object_id\n"
                + "    LEFT JOIN sys.masked_columns m ON m.object_id = t.source_object_id "
                + "AND m.name = c.column_name WHERE t.capture_instance = " + n(instance) + ");\n";
    }

    private static String quoted(String function) {
        return function.replace("'", "''");
    }

    private static String table(SqlServerPlugin plugin, Map<String, String> row) {
        return plugin.quoteIdentifier(row.get("SCHEMA_NAME")) + "." + plugin.quoteIdentifier(row.get("TABLE_NAME"));
    }

    private static String n(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }
}
