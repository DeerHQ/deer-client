package deer.client.driver.oracle;

import deer.client.db.ServerActivity;
import java.util.List;
import java.util.Optional;

/** Le viste {@code gv$}: tutti i nodi del cluster, con il nodo sempre indicato. */
final class OracleActivity implements ServerActivity {

    @Override
    public Optional<deer.client.db.SessionTrace> trace() {
        return Optional.of(new OracleSessionTrace());
    }

    @Override
    public String sessionsSql() {
        return "SELECT s.sid || ',' || s.serial# || ',@' || s.inst_id AS id, s.username, s.schemaname, s.status, "
                + "q.sql_text, s.logon_time, s.event || CASE WHEN s.blocking_session IS NOT NULL "
                + "THEN ' (bloccata da ' || s.blocking_session || '@' || s.blocking_instance || ')' END AS waiting, "
                + "s.inst_id, s.program, s.machine, s.module, ROUND(tm.value / 1000), ROUND(m.pga / 1024), "
                + "io.consistent_gets + io.block_gets, io.physical_reads, m.writes, m.redo, "
                + "ROUND(NVL(tu.blocks, 0) * (SELECT TO_NUMBER(value) FROM v$parameter "
                + "WHERE name = 'db_block_size') / 1024), m.cursors, t.used_ublk, t.start_time, p.sql_text, "
                + "s.logon_time "
                + "FROM gv$session s "
                + "LEFT JOIN gv$sqlarea q ON q.inst_id = s.inst_id AND q.sql_id = s.sql_id "
                + "LEFT JOIN gv$sqlarea p ON p.inst_id = s.inst_id AND p.sql_id = s.prev_sql_id "
                + "LEFT JOIN gv$sess_io io ON io.inst_id = s.inst_id AND io.sid = s.sid "
                + "LEFT JOIN gv$sess_time_model tm ON tm.inst_id = s.inst_id AND tm.sid = s.sid "
                + "AND tm.stat_name = 'DB CPU' "
                + "LEFT JOIN (SELECT st.inst_id, st.sid, "
                + "MAX(CASE n.name WHEN 'session pga memory' THEN st.value END) AS pga, "
                + "MAX(CASE n.name WHEN 'physical writes' THEN st.value END) AS writes, "
                + "MAX(CASE n.name WHEN 'redo size' THEN st.value END) AS redo, "
                + "MAX(CASE n.name WHEN 'opened cursors current' THEN st.value END) AS cursors "
                + "FROM gv$sesstat st JOIN gv$statname n ON n.inst_id = st.inst_id "
                + "AND n.statistic# = st.statistic# WHERE n.name IN ('session pga memory', 'physical writes', "
                + "'redo size', 'opened cursors current') GROUP BY st.inst_id, st.sid) m "
                + "ON m.inst_id = s.inst_id AND m.sid = s.sid "
                + "LEFT JOIN (SELECT inst_id, session_addr, SUM(blocks) AS blocks FROM gv$tempseg_usage "
                + "GROUP BY inst_id, session_addr) tu ON tu.inst_id = s.inst_id AND tu.session_addr = s.saddr "
                + "LEFT JOIN gv$transaction t ON t.inst_id = s.inst_id AND t.ses_addr = s.saddr "
                + "WHERE s.type = 'USER' ORDER BY s.inst_id, s.sid";
    }

    @Override
    public List<SessionColumn> sessionColumns() {
        return List.of(SessionColumn.NODE, SessionColumn.PROGRAM, SessionColumn.HOST, SessionColumn.MODULE,
                SessionColumn.CPU_MS, SessionColumn.MEMORY_KB, SessionColumn.READS, SessionColumn.PHYSICAL_READS,
                SessionColumn.WRITES, SessionColumn.REDO_BYTES, SessionColumn.TEMP_KB, SessionColumn.OPEN_CURSORS,
                SessionColumn.UNDO_BLOCKS, SessionColumn.TRANSACTION_START, SessionColumn.PREVIOUS,
                SessionColumn.SINCE);
    }

    @Override
    public String sessionPlanSql(String id) {
        String[] parts = OraclePlugin.sessionId(id).split(",");
        String node = parts.length > 2 ? parts[2].substring(1) : "1";
        return plan("(inst_id, sql_id, child_number) IN (SELECT inst_id, sql_id, sql_child_number "
                + "FROM gv$session WHERE sid = " + parts[0] + " AND serial# = " + parts[1]
                + " AND inst_id = " + node + ")");
    }

    private static String plan(String where) {
        return "SELECT LPAD(' ', 2 * depth) || operation || ' ' || options AS operazione, "
                + "object_owner || '.' || object_name AS oggetto, cost, cardinality FROM gv$sql_plan WHERE "
                + where + " ORDER BY id";
    }

    @Override
    public String blockingSql() {
        return "SELECT s.sid || '@' || s.inst_id AS id, CASE WHEN s.blocking_session IS NOT NULL "
                + "THEN s.blocking_session || '@' || s.blocking_instance END AS blocked_by, s.username, s.program, "
                + "ROUND((SYSDATE - t.start_date) * 86400) AS tx_seconds FROM gv$session s "
                + "LEFT JOIN gv$transaction t ON t.inst_id = s.inst_id AND t.ses_addr = s.saddr "
                + "WHERE s.blocking_session IS NOT NULL OR (s.sid, s.inst_id) IN (SELECT blocking_session, "
                + "blocking_instance FROM gv$session WHERE blocking_session IS NOT NULL)";
    }

    @Override
    public String costlySql() {
        return "SELECT sql_id || ':' || child_number || ':' || inst_id AS piano, ROUND(cpu_time / 1000) AS cpu_ms, "
                + "buffer_gets AS letture, direct_writes AS scritture, ROUND(elapsed_time / 1000) AS durata_ms, "
                + "executions AS esecuzioni, last_active_time AS ultima, sql_text AS istruzione FROM gv$sql "
                + "ORDER BY cpu_time DESC FETCH FIRST 200 ROWS ONLY";
    }

    @Override
    public String statementPlanSql(String planId) {
        if (planId == null || !planId.matches("[0-9a-z]{1,13}:[0-9]{1,6}:[0-9]{1,3}")) {
            throw new IllegalArgumentException(planId);
        }
        String[] p = planId.split(":");
        return plan("sql_id = '" + p[0] + "' AND child_number = " + p[1] + " AND inst_id = " + p[2]);
    }

    @Override
    public Optional<String> longOperationsSql() {
        return Optional.of("SELECT inst_id AS nodo, sid || ',' || serial# AS sessione, username AS utente, "
                + "opname AS operazione, target AS oggetto, ROUND(sofar * 100 / totalwork) AS avanzamento, "
                + "elapsed_seconds AS durata, time_remaining AS rimanente FROM gv$session_longops "
                + "WHERE totalwork > 0 AND sofar < totalwork ORDER BY start_time");
    }

    @Override
    public String permissions() {
        return "SELECT_CATALOG_ROLE (GV_$SESSION, GV_$SQL, GV_$SESSTAT, GV_$SQL_PLAN)";
    }
}
