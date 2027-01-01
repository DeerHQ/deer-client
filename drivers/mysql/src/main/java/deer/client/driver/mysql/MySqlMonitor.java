package deer.client.driver.mysql;

import deer.client.db.monitor.ServerMonitor;
import java.util.List;
import java.util.Optional;

/** Lo stato di un server MySQL o MariaDB; {@code status} è la tabella delle variabili di stato. */
final class MySqlMonitor implements ServerMonitor {
    private static final String PROCESS = "PROCESS, SELECT performance_schema";

    private final String status;
    private final boolean errorLogTable;

    MySqlMonitor(String status, boolean errorLogTable) {
        this.status = status;
        this.errorLogTable = errorLogTable;
    }

    private String value(String name) {
        return "(SELECT VARIABLE_VALUE FROM " + status + " WHERE VARIABLE_NAME = '" + name + "')";
    }

    private Indicator indicator(String id, String expression, boolean counter) {
        return new Indicator(id, "SELECT " + expression, counter, PROCESS);
    }

    @Override
    public List<Indicator> indicators() {
        return List.of(
                indicator("sessions_active", value("Threads_running"), false),
                indicator("sessions_waiting", value("Innodb_row_lock_current_waits"), false),
                indicator("requests", value("Questions"), true),
                indicator("cache_hit", "ROUND(100 - 100 * " + value("Innodb_buffer_pool_reads") + " / NULLIF("
                        + value("Innodb_buffer_pool_read_requests") + ", 0), 2)", false),
                indicator("memory_mb", "ROUND(" + value("Innodb_buffer_pool_bytes_data") + " / 1048576)", false),
                indicator("read_mb", "ROUND(" + value("Innodb_data_read") + " / 1048576)", true),
                indicator("write_mb", "ROUND(" + value("Innodb_data_written") + " / 1048576)", true));
    }

    // Senza momento di avvio: calcolato da Uptime oscilla, e un riavvio si vede dai totali che scendono.
    @Override
    public Optional<Report> waits() {
        return Optional.of(new Report("waits", "SELECT category, ROUND(SUM(ms)), '' FROM ("
                + "SELECT SUBSTRING_INDEX(EVENT_NAME, '/', 3) AS category, SUM_TIMER_WAIT / 1000000000 AS ms "
                + "FROM performance_schema.events_waits_summary_global_by_event_name WHERE EVENT_NAME <> 'idle' "
                + "AND SUM_TIMER_WAIT > 0 UNION ALL SELECT 'lock/row', " + value("Innodb_row_lock_time") + ") w "
                + "GROUP BY category", PROCESS));
    }

    @Override
    public List<Check> checks() {
        return List.of(
                new Check("connections", "space", "SELECT 'max_connections', " + value("Max_used_connections")
                        + " FROM DUAL WHERE " + value("Max_used_connections") + " > 0.8 * @@max_connections",
                        PROCESS),
                new Check("durability", "config", "SELECT 'innodb_flush_log_at_trx_commit', "
                        + "@@innodb_flush_log_at_trx_commit FROM DUAL WHERE @@innodb_flush_log_at_trx_commit <> 1",
                        PROCESS),
                new Check("superusers", "security", "SELECT CONCAT(User, '@', Host), 'SUPER' FROM mysql.user "
                        + "WHERE Super_priv = 'Y' AND User NOT IN ('root', 'mysql.session', 'mariadb.sys')",
                        "SELECT mysql.user"),
                new Check("anonymous", "security", "SELECT CONCAT('''''@', Host), '-' FROM mysql.user "
                        + "WHERE User = ''", "SELECT mysql.user"),
                new Check("backup", "backup", "SELECT 'log_bin', 'OFF' FROM DUAL WHERE @@log_bin = 0", PROCESS),
                new Check("blocked", "performance", "SELECT ID, STATE FROM information_schema.PROCESSLIST "
                        + "WHERE TIME > 60 AND STATE LIKE '%lock%'", PROCESS));
    }

    @Override
    public List<Report> parameters() {
        String variables = errorLogTable ? "performance_schema.global_variables"
                : "information_schema.GLOBAL_VARIABLES";
        String nonDefault = errorLogTable ? "CASE WHEN i.VARIABLE_SOURCE = 'COMPILED' THEN 0 ELSE 1 END" : "1";
        String join = errorLogTable
                ? " JOIN performance_schema.variables_info i ON i.VARIABLE_NAME = v.VARIABLE_NAME" : "";
        return List.of(new Report("parameters", "SELECT v.VARIABLE_NAME, v.VARIABLE_VALUE, " + nonDefault
                + " FROM " + variables + " v" + join + " ORDER BY 1", PROCESS));
    }

    @Override
    public List<Report> reports() {
        return List.of(
                new Report("disk", "SELECT TABLE_SCHEMA, ROUND(SUM(DATA_LENGTH + INDEX_LENGTH) / 1048576) AS mb "
                        + "FROM information_schema.TABLES GROUP BY TABLE_SCHEMA ORDER BY 2 DESC", PROCESS),
                new Report("transactions", "SELECT trx_mysql_thread_id, trx_started, trx_state, trx_rows_locked "
                        + "FROM information_schema.INNODB_TRX ORDER BY trx_started", PROCESS),
                new Report("changes", "SELECT CONCAT(TABLE_SCHEMA, '.', TABLE_NAME) AS object, CREATE_TIME, "
                        + "UPDATE_TIME FROM information_schema.TABLES WHERE TABLE_SCHEMA NOT IN ('mysql', 'sys', "
                        + "'information_schema', 'performance_schema') ORDER BY CREATE_TIME DESC LIMIT 500", PROCESS));
    }

    @Override
    public List<Report> comparisons() {
        return List.of(
                new Report("space", "SELECT TABLE_SCHEMA, ROUND(SUM(DATA_LENGTH + INDEX_LENGTH) / 1048576) "
                        + "FROM information_schema.TABLES GROUP BY TABLE_SCHEMA ORDER BY 1", PROCESS),
                new Report("users", "SELECT CONCAT(User, '@', Host), CONCAT('super=', Super_priv, ' grant=', "
                        + "Grant_priv) FROM mysql.user ORDER BY 1", "SELECT mysql.user"));
    }

    @Override
    public List<ErrorLog> errorLogs() {
        return errorLogTable ? List.of(new ErrorLog("server", "SELECT LOGGED, UPPER(PRIO), DATA "
                + "FROM performance_schema.error_log ORDER BY LOGGED DESC LIMIT 5000", 0,
                Optional.of("FLUSH ERROR LOGS"), "SELECT performance_schema.error_log")) : List.of();
    }

    @Override
    public State classify(String sqlState, int vendorCode) {
        return switch (vendorCode) {
            case 1820, 1862 -> State.PASSWORD_EXPIRED;
            case 1045 -> State.LOGIN_REFUSED;
            case 1049 -> State.SERVICE_UNAVAILABLE;
            default -> ServerMonitor.super.classify(sqlState, vendorCode);
        };
    }
}
