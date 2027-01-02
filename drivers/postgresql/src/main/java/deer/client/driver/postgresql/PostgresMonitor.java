package deer.client.driver.postgresql;

import deer.client.db.monitor.ServerMonitor;
import java.util.List;
import java.util.Optional;

/** Lo stato di un server PostgreSQL. */
final class PostgresMonitor implements ServerMonitor {
    private static final String MONITOR = "pg_monitor";

    @Override
    public List<Indicator> indicators() {
        return List.of(
                new Indicator("sessions_active", "SELECT count(*) FROM pg_stat_activity WHERE state = 'active' "
                        + "AND pid <> pg_backend_pid()", false, MONITOR),
                new Indicator("sessions_waiting", "SELECT count(*) FROM pg_stat_activity WHERE state = 'active' "
                        + "AND wait_event_type NOT IN ('Activity', 'Client', 'Timeout')", false, MONITOR),
                new Indicator("requests", "SELECT sum(xact_commit + xact_rollback) FROM pg_stat_database", true,
                        MONITOR),
                new Indicator("cache_hit", "SELECT round(100.0 * sum(blks_hit) / nullif(sum(blks_hit + blks_read), 0), "
                        + "2) FROM pg_stat_database", false, MONITOR),
                new Indicator("memory_mb", "SELECT pg_size_bytes(current_setting('shared_buffers')) / 1048576", false,
                        MONITOR),
                new Indicator("read_mb", "SELECT sum(blks_read) * current_setting('block_size')::bigint / 1048576 "
                        + "FROM pg_stat_database", true, MONITOR));
    }

    @Override
    public Optional<Report> waits() {
        return Optional.of(new Report("waits", "SELECT wait_event_type, count(*) * 1000, "
                + "pg_postmaster_start_time()::text FROM pg_stat_activity WHERE state = 'active' "
                + "AND pid <> pg_backend_pid() AND wait_event_type NOT IN ('Activity', 'Client', 'Timeout') "
                + "GROUP BY wait_event_type", MONITOR));
    }

    @Override
    public boolean sampledWaits() {
        return true;
    }

    @Override
    public List<Check> checks() {
        return List.of(
                new Check("connections", "space", "SELECT 'max_connections', count(*)::text FROM pg_stat_activity "
                        + "HAVING count(*) > 0.8 * current_setting('max_connections')::int", MONITOR),
                new Check("autovacuum", "config", "SELECT name, setting FROM pg_settings WHERE name IN "
                        + "('autovacuum', 'fsync', 'full_page_writes') AND setting = 'off'", MONITOR),
                new Check("superusers", "security", "SELECT rolname, 'superuser' FROM pg_roles WHERE rolsuper "
                        + "AND rolcanlogin AND rolname <> 'postgres'", MONITOR),
                new Check("password_encryption", "security", "SELECT name, setting FROM pg_settings "
                        + "WHERE name = 'password_encryption' AND setting <> 'scram-sha-256'", MONITOR),
                new Check("invalid_objects", "objects", "SELECT indexrelid::regclass::text, 'INVALID' FROM pg_index "
                        + "WHERE NOT indisvalid", MONITOR),
                new Check("backup", "backup", "SELECT 'archive_mode', current_setting('archive_mode') "
                        + "WHERE current_setting('archive_mode') = 'off'", MONITOR),
                new Check("blocked", "performance", "SELECT pid::text, wait_event FROM pg_stat_activity "
                        + "WHERE wait_event_type = 'Lock' AND now() - query_start > interval '1 minute'", MONITOR));
    }

    @Override
    public List<Report> parameters() {
        return List.of(new Report("parameters", "SELECT name, setting, CASE WHEN source IN ('default', "
                + "'override') THEN 0 ELSE 1 END FROM pg_settings ORDER BY name", MONITOR));
    }

    @Override
    public List<Report> reports() {
        return List.of(
                new Report("disk", "SELECT datname, pg_database_size(datname) / 1048576 AS mb FROM pg_database "
                        + "WHERE NOT datistemplate ORDER BY 2 DESC", MONITOR),
                new Report("objects", "SELECT schemaname || '.' || relname AS object, seq_scan, idx_scan, "
                        + "n_tup_ins, n_tup_upd, n_tup_del FROM pg_stat_user_tables ORDER BY seq_scan DESC LIMIT 200",
                        MONITOR),
                new Report("transactions", "SELECT pid, usename, datname, (now() - xact_start)::text AS duration, "
                        + "state FROM pg_stat_activity WHERE xact_start IS NOT NULL ORDER BY xact_start", MONITOR),
                new Report("statements", "SELECT left(query, 200) AS statement, calls, "
                        + "round(total_exec_time::numeric) AS total_ms, rows, shared_blks_read "
                        + "FROM pg_stat_statements ORDER BY total_exec_time DESC LIMIT 200",
                        "CREATE EXTENSION pg_stat_statements, " + MONITOR),
                new Report("backups", "SELECT last_archived_wal, last_archived_time::text, failed_count "
                        + "FROM pg_stat_archiver", MONITOR));
    }

    @Override
    public List<Report> comparisons() {
        return List.of(
                new Report("space", "SELECT datname, (pg_database_size(datname) / 1048576)::text FROM pg_database "
                        + "WHERE NOT datistemplate ORDER BY 1", MONITOR),
                new Report("users", "SELECT rolname, concat_ws(' ', CASE WHEN rolsuper THEN 'superuser' END, "
                        + "CASE WHEN rolcreatedb THEN 'createdb' END, CASE WHEN rolcreaterole THEN 'createrole' END) "
                        + "FROM pg_roles WHERE rolcanlogin ORDER BY 1", MONITOR),
                new Report("roles", "SELECT r.rolname, coalesce(string_agg(m.rolname, ', ' ORDER BY m.rolname), '') "
                        + "FROM pg_roles r LEFT JOIN pg_auth_members a ON a.roleid = r.oid LEFT JOIN pg_roles m "
                        + "ON m.oid = a.member WHERE NOT r.rolcanlogin AND r.rolname NOT LIKE 'pg\\_%' "
                        + "GROUP BY r.rolname ORDER BY 1", MONITOR));
    }

    @Override
    public List<ErrorLog> errorLogs() {
        return List.of(new ErrorLog("server", "SELECT pg_read_file(pg_current_logfile(), "
                + "greatest(0, (pg_stat_file(pg_current_logfile())).size - 2000000), 2000000)", 0,
                Optional.of("SELECT pg_rotate_logfile()"), "pg_read_server_files, logging_collector = on"));
    }

    @Override
    public State classify(String sqlState, int vendorCode) {
        // Database inesistente o server in avvio e arresto: il server risponde, il servizio no.
        if ("3D000".equals(sqlState) || "57P03".equals(sqlState) || "57P01".equals(sqlState)) {
            return State.SERVICE_UNAVAILABLE;
        }
        return ServerMonitor.super.classify(sqlState, vendorCode);
    }
}
