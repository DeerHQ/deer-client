package deer.client.driver.sqlserver;

import deer.client.db.monitor.ServerMonitor;
import java.util.List;
import java.util.Optional;

/** Lo stato di un server SQL Server. */
final class SqlServerMonitor implements ServerMonitor {
    private static final String STATE = "VIEW SERVER STATE";

    private static String counter(String name, String instance) {
        return "SELECT SUM(cntr_value) FROM sys.dm_os_performance_counters WHERE counter_name = '" + name + "'"
                + (instance == null ? "" : " AND instance_name = '" + instance + "'");
    }

    private static Indicator file(String id, String column) {
        return new Indicator(id, "SELECT SUM(" + column + ") / 1048576 FROM sys.dm_io_virtual_file_stats(NULL, NULL)",
                true, STATE);
    }

    @Override
    public List<Indicator> indicators() {
        return List.of(
                new Indicator("cpu", "SELECT TOP 1 CONVERT(xml, record).value("
                        + "'(./Record/SchedulerMonitorEvent/SystemHealth/ProcessUtilization)[1]', 'int') "
                        + "FROM sys.dm_os_ring_buffers WHERE ring_buffer_type = N'RING_BUFFER_SCHEDULER_MONITOR' "
                        + "AND record LIKE N'%<SystemHealth>%' ORDER BY timestamp DESC", false, STATE),
                new Indicator("sessions_active", "SELECT COUNT(*) FROM sys.dm_exec_requests r "
                        + "JOIN sys.dm_exec_sessions s ON s.session_id = r.session_id WHERE s.is_user_process = 1 "
                        + "AND r.session_id <> @@SPID", false, STATE),
                new Indicator("sessions_waiting", "SELECT COUNT(*) FROM sys.dm_exec_requests r "
                        + "JOIN sys.dm_exec_sessions s ON s.session_id = r.session_id WHERE s.is_user_process = 1 "
                        + "AND r.wait_type IS NOT NULL AND r.session_id <> @@SPID", false, STATE),
                new Indicator("requests", counter("Batch Requests/sec", null), true, STATE),
                new Indicator("memory_mb", "SELECT physical_memory_in_use_kb / 1024 FROM sys.dm_os_process_memory",
                        false, STATE),
                new Indicator("cache_hit", "SELECT CAST(100.0 * a.cntr_value / NULLIF(b.cntr_value, 0) "
                        + "AS decimal(6, 2)) FROM sys.dm_os_performance_counters a "
                        + "JOIN sys.dm_os_performance_counters b ON a.object_name = b.object_name "
                        + "WHERE a.counter_name = 'Buffer cache hit ratio' "
                        + "AND b.counter_name = 'Buffer cache hit ratio base'", false, STATE),
                file("read_mb", "num_of_bytes_read"),
                file("write_mb", "num_of_bytes_written"));
    }

    @Override
    public Optional<Report> waits() {
        String start = "(SELECT CONVERT(varchar(30), sqlserver_start_time, 126) FROM sys.dm_os_sys_info)";
        return Optional.of(new Report("waits", "SELECT category, SUM(ms), " + start + " FROM ("
                + "SELECT CASE WHEN wait_type LIKE 'LCK%' THEN 'Lock' WHEN wait_type LIKE 'PAGEIOLATCH%' "
                + "THEN 'Buffer I/O' WHEN wait_type LIKE 'PAGELATCH%' THEN 'Buffer latch' "
                + "WHEN wait_type LIKE 'LATCH%' THEN 'Latch' WHEN wait_type IN ('WRITELOG', 'LOGBUFFER') THEN 'Log' "
                + "WHEN wait_type LIKE 'CX%' THEN 'Parallelism' WHEN wait_type = 'SOS_SCHEDULER_YIELD' THEN 'CPU' "
                + "WHEN wait_type LIKE 'RESOURCE_SEMAPHORE%' THEN 'Memory' WHEN wait_type LIKE '%IO%' THEN 'I/O' "
                + "WHEN wait_type = 'ASYNC_NETWORK_IO' THEN 'Network' ELSE 'Other' END AS category, "
                + "wait_time_ms AS ms FROM sys.dm_os_wait_stats WHERE wait_time_ms > 0 "
                + "AND wait_type NOT LIKE '%SLEEP%' AND wait_type NOT LIKE '%IDLE%' AND wait_type NOT LIKE "
                + "'%QUEUE%' AND wait_type NOT LIKE 'BROKER%' AND wait_type NOT LIKE 'XE%' AND wait_type NOT LIKE "
                + "'QDS%' AND wait_type NOT LIKE 'HADR%' AND wait_type NOT LIKE 'SQLTRACE%' AND wait_type NOT IN "
                + "('WAITFOR', 'CHECKPOINT_QUEUE', 'LAZYWRITER_SLEEP', 'LOGMGR_QUEUE', "
                + "'REQUEST_FOR_DEADLOCK_SEARCH', 'SP_SERVER_DIAGNOSTICS_SLEEP', 'DIRTY_PAGE_POLL', "
                + "'CLR_AUTO_EVENT', 'CLR_MANUAL_EVENT', 'DISPATCHER_QUEUE_SEMAPHORE', 'SOS_WORK_DISPATCHER') "
                + "UNION ALL SELECT 'latch: ' + latch_class, wait_time_ms FROM sys.dm_os_latch_stats "
                + "WHERE wait_time_ms > 0 AND latch_class <> 'BUFFER') w GROUP BY category", STATE));
    }

    @Override
    public List<Check> checks() {
        return List.of(
                new Check("space", "space", "SELECT DISTINCT v.volume_mount_point, CAST(CAST(100.0 * "
                        + "v.available_bytes / v.total_bytes AS decimal(5, 1)) AS varchar(10)) + '%' FROM "
                        + "sys.master_files f CROSS APPLY sys.dm_os_volume_stats(f.database_id, f.file_id) v "
                        + "WHERE v.available_bytes < 0.1 * v.total_bytes", STATE),
                new Check("shrink", "config", "SELECT name, 'auto_shrink / auto_close' FROM sys.databases "
                        + "WHERE is_auto_shrink_on = 1 OR is_auto_close_on = 1", "VIEW ANY DATABASE"),
                new Check("superusers", "security", "SELECT name, 'sysadmin' FROM sys.server_principals "
                        + "WHERE IS_SRVROLEMEMBER('sysadmin', name) = 1 AND type IN ('S', 'U') AND is_disabled = 0 "
                        + "AND name NOT LIKE 'NT %' AND name <> 'sa'", "VIEW ANY DEFINITION"),
                new Check("password_policy", "security", "SELECT name, 'CHECK_POLICY = OFF' FROM sys.sql_logins "
                        + "WHERE is_policy_checked = 0 AND is_disabled = 0", "VIEW ANY DEFINITION"),
                new Check("invalid_objects", "objects", "SELECT OBJECT_SCHEMA_NAME(referencing_id) + '.' + "
                        + "OBJECT_NAME(referencing_id), referenced_entity_name FROM sys.sql_expression_dependencies "
                        + "WHERE referenced_id IS NULL AND referenced_database_name IS NULL "
                        + "AND is_ambiguous = 0 AND referenced_class = 1", "VIEW DEFINITION"),
                new Check("backup", "backup", "SELECT d.name, ISNULL(CONVERT(varchar(20), MAX(b.backup_finish_date), "
                        + "120), '-') FROM sys.databases d LEFT JOIN msdb.dbo.backupset b ON b.database_name = d.name "
                        + "AND b.type = 'D' WHERE d.name <> 'tempdb' GROUP BY d.name HAVING MAX(b.backup_finish_date) "
                        + "IS NULL OR MAX(b.backup_finish_date) < DATEADD(day, -7, GETDATE())", "SELECT msdb"),
                new Check("blocked", "performance", "SELECT CAST(session_id AS varchar(10)), wait_type "
                        + "FROM sys.dm_exec_requests WHERE blocking_session_id <> 0 AND wait_time > 60000", STATE));
    }

    @Override
    public List<Report> parameters() {
        return List.of(new Report("parameters", "SELECT name, CAST(value_in_use AS nvarchar(200)), CASE WHEN "
                + "CAST(value_in_use AS nvarchar(200)) IN ('0') THEN 0 ELSE 1 END FROM sys.configurations "
                + "ORDER BY name", STATE));
    }

    @Override
    public List<Report> reports() {
        return List.of(
                new Report("disk", "SELECT DB_NAME(database_id) AS db, name, type_desc, CAST(size * 8 / 1024 "
                        + "AS bigint) AS mb, physical_name FROM sys.master_files ORDER BY 4 DESC",
                        "VIEW ANY DEFINITION"),
                new Report("files", "SELECT DB_NAME(s.database_id) AS db, f.physical_name, "
                        + "s.num_of_bytes_read / 1048576 AS read_mb, s.num_of_bytes_written / 1048576 AS write_mb, "
                        + "s.io_stall_read_ms / NULLIF(s.num_of_reads, 0) AS read_ms, "
                        + "s.io_stall_write_ms / NULLIF(s.num_of_writes, 0) AS write_ms "
                        + "FROM sys.dm_io_virtual_file_stats(NULL, NULL) s JOIN sys.master_files f "
                        + "ON f.database_id = s.database_id AND f.file_id = s.file_id", STATE),
                new Report("transactions", "SELECT t.session_id, a.transaction_begin_time, a.name "
                        + "FROM sys.dm_tran_session_transactions t JOIN sys.dm_tran_active_transactions a "
                        + "ON a.transaction_id = t.transaction_id ORDER BY 2", STATE),
                new Report("objects", "SELECT TOP 200 OBJECT_SCHEMA_NAME(object_id, database_id) + '.' + "
                        + "OBJECT_NAME(object_id, database_id) AS object, execution_count, total_worker_time / 1000 "
                        + "AS cpu_ms, total_elapsed_time / 1000 AS elapsed_ms, total_logical_reads "
                        + "FROM sys.dm_exec_procedure_stats ORDER BY total_worker_time DESC", STATE),
                new Report("statements", "SELECT TOP 100 execution_count, total_worker_time / 1000 AS cpu_ms, "
                        + "total_logical_reads, LEFT(t.text, 400) AS batch FROM sys.dm_exec_query_stats q "
                        + "CROSS APPLY sys.dm_exec_sql_text(q.sql_handle) t ORDER BY total_worker_time DESC", STATE),
                new Report("backups", "SELECT TOP 500 database_name, CASE type WHEN 'D' THEN 'full' WHEN 'I' THEN "
                        + "'diff' ELSE 'log' END AS kind, backup_finish_date FROM msdb.dbo.backupset "
                        + "ORDER BY backup_finish_date DESC", "SELECT msdb"),
                new Report("restores", "SELECT TOP 500 destination_database_name, restore_date, user_name "
                        + "FROM msdb.dbo.restorehistory ORDER BY restore_date DESC", "SELECT msdb"),
                new Report("changes", "SELECT TOP 500 SCHEMA_NAME(schema_id) + '.' + name AS object, type_desc, "
                        + "modify_date FROM sys.objects WHERE is_ms_shipped = 0 ORDER BY modify_date DESC",
                        "VIEW DEFINITION"));
    }

    @Override
    public List<Report> comparisons() {
        return List.of(
                new Report("space", "SELECT DB_NAME(database_id), CAST(SUM(CAST(size AS bigint)) * 8 / 1024 "
                        + "AS varchar(20)) FROM sys.master_files GROUP BY database_id ORDER BY 1",
                        "VIEW ANY DEFINITION"),
                new Report("users", "SELECT name, type_desc + CASE WHEN is_disabled = 1 THEN ' disabled' ELSE '' END "
                        + "FROM sys.server_principals WHERE type IN ('S', 'U', 'G') ORDER BY name",
                        "VIEW ANY DEFINITION"),
                new Report("roles", "SELECT r.name + ' / ' + m.name, 'member' FROM sys.server_role_members x "
                        + "JOIN sys.server_principals r ON r.principal_id = x.role_principal_id "
                        + "JOIN sys.server_principals m ON m.principal_id = x.member_principal_id ORDER BY 1",
                        "VIEW ANY DEFINITION"));
    }

    @Override
    public List<ErrorLog> errorLogs() {
        return List.of(
                new ErrorLog("server", "EXEC sys.xp_readerrorlog {archive}, 1", 6,
                        Optional.of("EXEC sys.sp_cycle_errorlog"), "securityadmin"),
                new ErrorLog("jobs", "EXEC sys.xp_readerrorlog {archive}, 2", 6,
                        Optional.of("EXEC msdb.dbo.sp_cycle_agent_errorlog"), "securityadmin"));
    }

    @Override
    public State classify(String sqlState, int vendorCode) {
        return switch (vendorCode) {
            case 18487, 18488 -> State.PASSWORD_EXPIRED;
            case 18456 -> State.LOGIN_REFUSED;
            case 4060 -> State.SERVICE_UNAVAILABLE;
            default -> ServerMonitor.super.classify(sqlState, vendorCode);
        };
    }
}
