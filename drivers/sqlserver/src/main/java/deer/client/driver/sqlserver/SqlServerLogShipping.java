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

/** Il log shipping: configurazione, stato e ritardi, errori, passaggio al secondario e rimozione. */
final class SqlServerLogShipping {
    private SqlServerLogShipping() {}

    static ToolArea area(SqlServerPlugin plugin) {
        return new ToolArea("ls", LS.text(), List.of(
                view("ls.primary", LS_PRIMARY, LS_HELP, "SELECT primary_database AS DATABASE_NAME, "
                        + "last_backup_file AS LAST_BACKUP_FILE, last_backup_date AS LAST_BACKUP, "
                        + "DATEDIFF(minute, last_backup_date, GETDATE()) AS LAG_MINUTES, "
                        + "backup_threshold AS THRESHOLD_MINUTES FROM msdb.dbo.log_shipping_monitor_primary "
                        + "ORDER BY 1"),
                view("ls.secondary", LS_SECONDARY, LS_HELP, "SELECT m.secondary_database AS DATABASE_NAME, "
                        + "m.primary_server AS PRIMARY_SERVER, m.primary_database AS PRIMARY_DATABASE, "
                        + "m.last_copied_file AS LAST_COPIED_FILE, m.last_copied_date AS LAST_COPY, "
                        + "DATEDIFF(minute, m.last_copied_date, GETDATE()) AS COPY_LAG_MINUTES, "
                        + "m.last_restored_file AS LAST_RESTORED_FILE, m.last_restored_date AS LAST_RESTORE, "
                        + "DATEDIFF(minute, m.last_restored_date, GETDATE()) AS RESTORE_LAG_MINUTES, "
                        + "m.restore_threshold AS THRESHOLD_MINUTES "
                        + "FROM msdb.dbo.log_shipping_monitor_secondary m ORDER BY 1"),
                view("ls.errors", LS_ERRORS, LS_HELP, "SELECT TOP 500 log_time AS TIME, database_name AS "
                        + "DATABASE_NAME, CASE agent_type WHEN 0 THEN 'backup' WHEN 1 THEN 'copy' ELSE 'restore' END "
                        + "AS STEP, message AS MESSAGE FROM msdb.dbo.log_shipping_monitor_error_detail "
                        + "ORDER BY log_time DESC")),
                SqlServerLogShippingPlans.plans(plugin));
    }

    static List<Explanation> warnings(String viewId, List<Map<String, String>> rows) {
        String lag = viewId.equals("ls.primary") ? "LAG_MINUTES"
                : viewId.equals("ls.secondary") ? "RESTORE_LAG_MINUTES" : null;
        if (lag == null) {
            return List.of();
        }
        return rows.stream().filter(r -> late(r, lag))
                .map(r -> Explanation.of(LS_LATE, r.get("DATABASE_NAME"), r.get(lag), r.get("THRESHOLD_MINUTES")))
                .toList();
    }

    /** Vero se il passo è oltre la soglia, o non è mai avvenuto. */
    static boolean late(Map<String, String> row, String column) {
        String lag = row.getOrDefault(column, "");
        String limit = row.getOrDefault("THRESHOLD_MINUTES", "");
        return !limit.isBlank() && (lag.isBlank() || Double.parseDouble(lag) > Double.parseDouble(limit));
    }

    static List<InstanceAction> actions(String viewId, SqlServerPlugin plugin) {
        return switch (viewId) {
            case "ls.primary" -> List.of(
                    query("ls.folder", LS_CHECK_FOLDER, false, (r, v) -> "SELECT file_exists, "
                            + "file_is_a_directory, parent_directory_exists FROM sys.dm_os_file_exists("
                            + n(v.get(0)) + ");", FOLDER),
                    change("ls.addprimary", LS_ADD_PRIMARY, LS_ADD_PRIMARY_NOTE, false, null, (r, v) -> List.of(
                            "IF ISNULL((SELECT file_is_a_directory FROM sys.dm_os_file_exists("
                                    + n(v.get(1)) + ")), 0) <> 1\n    THROW 50000, "
                                    + "N'Cartella non raggiungibile / folder not reachable', 1;",
                            "EXEC master.dbo.sp_add_log_shipping_primary_database @database = " + n(v.get(0))
                                    + ", @backup_directory = " + n(v.get(1)) + ", @backup_share = " + n(v.get(2))
                                    + ", @backup_job_name = " + n("LSBackup_" + v.get(0))
                                    + ", @backup_retention_period = " + SqlServerAvailability.number(v.get(3)) * 60
                                    + ", @backup_threshold = " + SqlServerAvailability.number(v.get(4)) + ";",
                            schedule("LSBackup_" + v.get(0), v.get(5))),
                            DATABASE, FOLDER, SHARE, RETENTION_HOURS, THRESHOLD_MINUTES, EVERY_MINUTES),
                    change("ls.register", LS_REGISTER, LS_REGISTER_NOTE, true, null, (r, v) -> List.of(
                            "EXEC master.dbo.sp_add_log_shipping_primary_secondary @primary_database = "
                                    + n(r.get("DATABASE_NAME")) + ", @secondary_server = " + n(v.get(0))
                                    + ", @secondary_database = " + n(v.get(1)) + ";"), SECONDARY, SUBSCRIBER_DB),
                    change("ls.tail", LS_TAIL, LS_TAIL_NOTE, true, "DATABASE_NAME", (r, v) -> List.of(
                            "BACKUP LOG " + plugin.quoteIdentifier(r.get("DATABASE_NAME")) + " TO DISK = "
                                    + n(v.get(0)) + " WITH NORECOVERY;"), FILE),
                    change("ls.dropprimary", LS_REMOVE_PRIMARY, LS_REMOVE_NOTE, true, "DATABASE_NAME",
                            (r, v) -> List.of("EXEC master.dbo.sp_delete_log_shipping_primary_secondary "
                                    + "@primary_database = " + n(r.get("DATABASE_NAME")) + ", @secondary_server = "
                                    + n(v.get(0)) + ", @secondary_database = " + n(v.get(1)) + ";",
                                    "EXEC master.dbo.sp_delete_log_shipping_primary_database @database = "
                                            + n(r.get("DATABASE_NAME")) + ";"), SECONDARY, SUBSCRIBER_DB));
            case "ls.secondary" -> List.of(
                    change("ls.addsecondary", LS_ADD_SECONDARY, LS_ADD_SECONDARY_NOTE, false, null, (r, v) -> List.of(
                            "DECLARE @copy uniqueidentifier, @restore uniqueidentifier;\n"
                                    + "EXEC master.dbo.sp_add_log_shipping_secondary_primary @primary_server = "
                                    + n(v.get(0)) + ", @primary_database = " + n(v.get(1))
                                    + ", @backup_source_directory = " + n(v.get(2))
                                    + ", @backup_destination_directory = " + n(v.get(3)) + ", @copy_job_name = "
                                    + n("LSCopy_" + v.get(4)) + ", @restore_job_name = " + n("LSRestore_" + v.get(4))
                                    + ", @copy_job_id = @copy OUTPUT, @restore_job_id = @restore OUTPUT;",
                            "EXEC master.dbo.sp_add_log_shipping_secondary_database @secondary_database = "
                                    + n(v.get(4)) + ", @primary_server = " + n(v.get(0)) + ", @primary_database = "
                                    + n(v.get(1)) + ", @restore_mode = 0, @restore_threshold = "
                                    + SqlServerAvailability.number(v.get(5)) + ";",
                            schedule("LSCopy_" + v.get(4), v.get(6)), schedule("LSRestore_" + v.get(4), v.get(6))),
                            PRIMARY_SERVER, DATABASE, SHARE, FOLDER, SUBSCRIBER_DB, THRESHOLD_MINUTES,
                            EVERY_MINUTES),
                    query("ls.missing", LS_MISSING, true, (r, v) -> "SELECT b.physical_device_name, s.first_lsn, "
                            + "s.last_lsn, s.backup_finish_date\nFROM msdb.dbo.backupset s JOIN "
                            + "msdb.dbo.backupmediafamily b ON b.media_set_id = s.media_set_id\n"
                            + "-- da eseguire sul primario / run on the primary\n"
                            + "WHERE s.type = 'L' AND s.database_name = " + n(r.get("PRIMARY_DATABASE"))
                            + " AND s.backup_finish_date > (SELECT MAX(x.backup_finish_date) FROM msdb.dbo.backupset "
                            + "x JOIN msdb.dbo.backupmediafamily y ON y.media_set_id = x.media_set_id "
                            + "WHERE y.physical_device_name LIKE N'%' + "
                            + n(fileName(r.get("LAST_RESTORED_FILE"))) + ")\nORDER BY s.first_lsn;"),
                    change("ls.switch", LS_SWITCH, LS_SWITCH_NOTE, true, "DATABASE_NAME", (r, v) -> List.of(
                            "EXEC msdb.dbo.sp_start_job @job_name = " + n("LSCopy_" + r.get("DATABASE_NAME")) + ";",
                            "RESTORE LOG " + plugin.quoteIdentifier(r.get("DATABASE_NAME")) + " FROM DISK = "
                                    + n(v.get(0)) + " WITH NORECOVERY;",
                            "RESTORE DATABASE " + plugin.quoteIdentifier(r.get("DATABASE_NAME"))
                                    + " WITH RECOVERY;"), FILE),
                    change("ls.dropsecondary", LS_REMOVE_SECONDARY, LS_REMOVE_NOTE, true, "DATABASE_NAME",
                            (r, v) -> List.of("EXEC master.dbo.sp_delete_log_shipping_secondary_database "
                                    + "@secondary_database = " + n(r.get("DATABASE_NAME")) + ";")));
            default -> List.of();
        };
    }

    static String schedule(String job, String minutes) {
        return "EXEC msdb.dbo.sp_add_jobschedule @job_name = " + n(job) + ", @name = " + n(job)
                + ", @freq_type = 4, @freq_interval = 1, @freq_subday_type = 4, @freq_subday_interval = "
                + SqlServerAvailability.number(minutes) + ";";
    }

    static String fileName(String path) {
        String p = path == null ? "" : path;
        return p.substring(Math.max(p.lastIndexOf('/'), p.lastIndexOf('\\')) + 1);
    }

    private static String n(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }
}
