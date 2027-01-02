package deer.client.driver.sqlserver;

import deer.client.db.DatabasePlugin;
import deer.client.db.ServerActivity;
import java.util.List;

/** Le viste a gestione dinamica ({@code sys.dm_exec_*}). */
final class SqlServerActivity implements ServerActivity {

    @Override
    public String sessionsSql() {
        return "SELECT CAST(s.session_id AS varchar(10)) AS id, s.login_name AS user_name, "
                + "DB_NAME(s.database_id) AS database_name, COALESCE(r.status, s.status) AS state, t.text AS query, "
                + "COALESCE(r.start_time, s.login_time) AS started_at, "
                + "CASE WHEN r.blocking_session_id > 0 THEN CONCAT(r.wait_type, ' bloccata da ', r.blocking_session_id) "
                + "ELSE COALESCE(r.wait_type, '') END AS waiting, "
                + "s.program_name, s.host_name, s.cpu_time, s.memory_usage * 8, s.logical_reads, s.reads, s.writes, "
                + "s.open_transaction_count, lt.text AS last_statement, s.login_time "
                + "FROM sys.dm_exec_sessions s LEFT JOIN sys.dm_exec_requests r ON r.session_id = s.session_id "
                + "OUTER APPLY sys.dm_exec_sql_text(r.sql_handle) t "
                + "OUTER APPLY (SELECT TOP (1) c.most_recent_sql_handle AS handle FROM sys.dm_exec_connections c "
                + "WHERE c.session_id = s.session_id) h "
                + "OUTER APPLY sys.dm_exec_sql_text(h.handle) lt WHERE s.is_user_process = 1 ORDER BY s.session_id";
    }

    @Override
    public List<SessionColumn> sessionColumns() {
        return List.of(SessionColumn.PROGRAM, SessionColumn.HOST, SessionColumn.CPU_MS, SessionColumn.MEMORY_KB,
                SessionColumn.READS, SessionColumn.PHYSICAL_READS, SessionColumn.WRITES,
                SessionColumn.OPEN_TRANSACTIONS, SessionColumn.LAST_STATEMENT, SessionColumn.SINCE);
    }

    @Override
    public String sessionPlanSql(String id) {
        return "SELECT CAST(p.query_plan AS nvarchar(max)) AS piano FROM sys.dm_exec_requests r "
                + "CROSS APPLY sys.dm_exec_query_plan(r.plan_handle) p WHERE r.session_id = "
                + DatabasePlugin.numericSessionId(id);
    }

    @Override
    public String blockingSql() {
        return "SELECT CAST(s.session_id AS varchar(10)) AS id, "
                + "CAST(NULLIF(r.blocking_session_id, 0) AS varchar(10)) AS blocked_by, s.login_name, "
                + "s.program_name, DATEDIFF(second, tx.started, GETDATE()) AS tx_seconds "
                + "FROM sys.dm_exec_sessions s LEFT JOIN sys.dm_exec_requests r ON r.session_id = s.session_id "
                + "OUTER APPLY (SELECT MIN(a.transaction_begin_time) AS started "
                + "FROM sys.dm_tran_session_transactions x JOIN sys.dm_tran_active_transactions a "
                + "ON a.transaction_id = x.transaction_id WHERE x.session_id = s.session_id) tx "
                + "WHERE r.blocking_session_id > 0 OR s.session_id IN (SELECT blocking_session_id "
                + "FROM sys.dm_exec_requests WHERE blocking_session_id > 0)";
    }

    @Override
    public String costlySql() {
        return "SELECT TOP (200) CONVERT(varchar(130), s.plan_handle, 1) AS piano, "
                + "s.total_worker_time / 1000 AS cpu_ms, s.total_logical_reads AS letture, "
                + "s.total_logical_writes AS scritture, s.total_elapsed_time / 1000 AS durata_ms, "
                + "s.execution_count AS esecuzioni, s.last_execution_time AS ultima, "
                + "SUBSTRING(t.text, (s.statement_start_offset / 2) + 1, ((CASE s.statement_end_offset "
                + "WHEN -1 THEN DATALENGTH(t.text) ELSE s.statement_end_offset END - s.statement_start_offset) "
                + "/ 2) + 1) AS istruzione FROM sys.dm_exec_query_stats s "
                + "CROSS APPLY sys.dm_exec_sql_text(s.sql_handle) t "
                + "ORDER BY s.total_worker_time + s.total_logical_reads DESC";
    }

    @Override
    public String statementPlanSql(String planId) {
        if (planId == null || !planId.matches("0x[0-9A-Fa-f]{1,128}")) {
            throw new IllegalArgumentException(planId);
        }
        return "SELECT CAST(query_plan AS nvarchar(max)) AS piano FROM sys.dm_exec_query_plan(" + planId + ")";
    }

    @Override
    public String permissions() {
        return "VIEW SERVER STATE";
    }
}
