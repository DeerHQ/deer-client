package deer.client.driver.oracle;

import deer.client.db.monitor.ServerMonitor;
import java.util.List;
import java.util.Optional;

/** Lo stato di un server Oracle, solo con viste che non chiedono licenze aggiuntive. */
final class OracleMonitor implements ServerMonitor {
    private static final String CATALOG = "SELECT_CATALOG_ROLE";

    private static Indicator stat(String id, String expression, String names) {
        return new Indicator(id, "SELECT " + expression + " FROM v$sysstat WHERE name IN (" + names + ")", true,
                CATALOG);
    }

    @Override
    public List<Indicator> indicators() {
        return List.of(
                new Indicator("cpu", "SELECT ROUND(value, 1) FROM v$sysmetric WHERE metric_name = "
                        + "'Host CPU Utilization (%)' AND group_id = 2", false, CATALOG),
                new Indicator("sessions_active", "SELECT COUNT(*) FROM v$session WHERE status = 'ACTIVE' "
                        + "AND type = 'USER'", false, CATALOG),
                new Indicator("sessions_waiting", "SELECT COUNT(*) FROM v$session WHERE status = 'ACTIVE' "
                        + "AND type = 'USER' AND wait_class <> 'Idle' AND state = 'WAITING'", false, CATALOG),
                stat("requests", "SUM(value)", "'execute count'"),
                new Indicator("memory_mb", "SELECT ROUND(SUM(value) / 1048576) FROM v$sga", false, CATALOG),
                new Indicator("cache_hit", "SELECT ROUND(value, 2) FROM v$sysmetric WHERE metric_name = "
                        + "'Buffer Cache Hit Ratio' AND group_id = 2", false, CATALOG),
                stat("read_mb", "ROUND(SUM(value) / 1048576)", "'physical read total bytes'"),
                stat("write_mb", "ROUND(SUM(value) / 1048576)", "'physical write total bytes'"),
                stat("redo_mb", "ROUND(SUM(value) / 1048576)", "'redo size'"));
    }

    @Override
    public Optional<Report> waits() {
        return Optional.of(new Report("waits", "SELECT wait_class, ROUND(SUM(time_waited_micro) / 1000), "
                + "(SELECT TO_CHAR(startup_time, 'YYYY-MM-DD HH24:MI:SS') FROM v$instance) FROM v$system_event "
                + "WHERE wait_class <> 'Idle' GROUP BY wait_class", CATALOG));
    }

    @Override
    public List<Check> checks() {
        return List.of(
                new Check("space", "space", "SELECT tablespace_name, TO_CHAR(ROUND(used_percent, 1)) || '%' "
                        + "FROM dba_tablespace_usage_metrics WHERE used_percent > 90", CATALOG),
                new Check("archivelog", "config", "SELECT name, log_mode FROM v$database "
                        + "WHERE log_mode = 'NOARCHIVELOG'", CATALOG),
                new Check("superusers", "security", "SELECT grantee, 'DBA' FROM dba_role_privs WHERE granted_role "
                        + "= 'DBA' AND grantee NOT IN ('SYS', 'SYSTEM')", CATALOG),
                new Check("default_password", "security", "SELECT d.username, 'default password' "
                        + "FROM dba_users_with_defpwd d JOIN dba_users u ON u.username = d.username "
                        + "WHERE u.account_status = 'OPEN'", CATALOG),
                new Check("invalid_objects", "objects", "SELECT owner || '.' || object_name, object_type "
                        + "FROM dba_objects WHERE status <> 'VALID'", CATALOG),
                new Check("backup", "backup", "SELECT 'RMAN', NVL(TO_CHAR(MAX(end_time), 'YYYY-MM-DD'), '-') "
                        + "FROM v$rman_backup_job_details WHERE status LIKE 'COMPLETED%' HAVING MAX(end_time) IS NULL "
                        + "OR MAX(end_time) < SYSDATE - 7", CATALOG),
                new Check("blocked", "performance", "SELECT TO_CHAR(sid), event FROM v$session "
                        + "WHERE blocking_session IS NOT NULL AND seconds_in_wait > 60", CATALOG));
    }

    @Override
    public List<Report> parameters() {
        return List.of(
                new Report("parameters", "SELECT name, value, CASE WHEN isdefault = 'TRUE' THEN 0 ELSE 1 END "
                        + "FROM v$parameter ORDER BY name", CATALOG),
                new Report("nls", "SELECT parameter, value, 1 FROM nls_database_parameters ORDER BY parameter",
                        CATALOG));
    }

    @Override
    public List<Report> reports() {
        return List.of(
                new Report("disk", "SELECT tablespace_name, file_name, ROUND(bytes / 1048576) AS mb, autoextensible "
                        + "FROM dba_data_files ORDER BY bytes DESC", CATALOG),
                new Report("files", "SELECT d.name, f.phyrds, f.phywrts, "
                        + "ROUND(10 * f.readtim / NULLIF(f.phyrds, 0), 2) AS read_ms, "
                        + "ROUND(10 * f.writetim / NULLIF(f.phywrts, 0), 2) AS write_ms "
                        + "FROM v$filestat f JOIN v$datafile d ON d.file# = f.file#", CATALOG),
                new Report("transactions", "SELECT s.sid, s.username, t.start_time, t.used_ublk "
                        + "FROM v$transaction t JOIN v$session s ON s.taddr = t.addr ORDER BY t.start_date", CATALOG),
                new Report("objects", "SELECT owner, object_name, statistic_name, value FROM v$segment_statistics "
                        + "WHERE value > 0 ORDER BY value DESC FETCH FIRST 200 ROWS ONLY", CATALOG),
                new Report("statements", "SELECT module, SUM(executions) AS executions, "
                        + "ROUND(SUM(cpu_time) / 1000) AS cpu_ms, SUM(buffer_gets) AS buffer_gets FROM v$sqlarea "
                        + "GROUP BY module ORDER BY 3 DESC FETCH FIRST 100 ROWS ONLY", CATALOG),
                new Report("backups", "SELECT input_type, status, start_time, end_time "
                        + "FROM v$rman_backup_job_details ORDER BY start_time DESC", CATALOG),
                new Report("changes", "SELECT owner || '.' || object_name AS object, object_type, last_ddl_time "
                        + "FROM dba_objects WHERE oracle_maintained = 'N' ORDER BY last_ddl_time DESC "
                        + "FETCH FIRST 500 ROWS ONLY", CATALOG));
    }

    @Override
    public List<Report> comparisons() {
        return List.of(
                new Report("space", "SELECT tablespace_name, TO_CHAR(ROUND(SUM(bytes) / 1048576)) "
                        + "FROM dba_data_files GROUP BY tablespace_name ORDER BY 1", CATALOG),
                new Report("users", "SELECT username, account_status FROM dba_users WHERE oracle_maintained = 'N' "
                        + "ORDER BY 1", CATALOG),
                new Report("roles", "SELECT grantee || ' / ' || granted_role, admin_option FROM dba_role_privs "
                        + "ORDER BY 1", CATALOG));
    }

    @Override
    public List<ErrorLog> errorLogs() {
        return List.of(new ErrorLog("server", "SELECT TO_CHAR(originating_timestamp, 'YYYY-MM-DD HH24:MI:SS'), "
                + "CASE WHEN message_level = 1 OR REGEXP_LIKE(message_text, 'ORA-[0-9]') THEN 'ERROR' "
                + "ELSE 'INFO' END, message_text FROM v$diag_alert_ext "
                + "WHERE originating_timestamp > SYSTIMESTAMP - INTERVAL '30' DAY "
                + "ORDER BY originating_timestamp DESC", 0, Optional.empty(), CATALOG));
    }

    @Override
    public Optional<Report> instanceStatus() {
        return Optional.of(new Report("instance", "SELECT status || ' / ' || database_status FROM v$instance",
                CATALOG));
    }

    @Override
    public State classify(String sqlState, int vendorCode) {
        return switch (vendorCode) {
            // Password scaduta.
            case 28001 -> State.PASSWORD_EXPIRED;
            case 1017, 28000 -> State.LOGIN_REFUSED;
            // Il listener risponde ma il servizio o l'istanza no.
            case 1033, 1034, 12505, 12514, 12528 -> State.SERVICE_UNAVAILABLE;
            case 12541, 12170, 17002 -> State.DOWN;
            default -> ServerMonitor.super.classify(sqlState, vendorCode);
        };
    }
}
