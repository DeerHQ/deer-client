package deer.client.driver.oracle;

import deer.client.db.SessionTrace;
import deer.client.db.admin.AdminStatement;
import java.util.List;

/** La traccia con {@code DBMS_MONITOR}, che vale sul nodo a cui si è collegati. */
final class OracleSessionTrace implements SessionTrace {

    private record Id(String sid, String serial, String node) {
        static Id of(String text) {
            String[] parts = OraclePlugin.sessionId(text).split(",");
            return new Id(parts[0], parts[1], parts.length > 2 ? parts[2].substring(1) : "1");
        }

        String where(String alias) {
            return alias + "sid = " + sid + " AND " + alias + "serial# = " + serial + " AND " + alias + "inst_id = "
                    + node;
        }
    }

    @Override
    public List<AdminStatement> start(String sessionId, boolean waits, boolean binds) {
        Id id = Id.of(sessionId);
        return List.of(AdminStatement.of("BEGIN DBMS_MONITOR.SESSION_TRACE_ENABLE(session_id => " + id.sid()
                + ", serial_num => " + id.serial() + ", waits => " + (waits ? "TRUE" : "FALSE") + ", binds => "
                + (binds ? "TRUE" : "FALSE") + "); END;"));
    }

    @Override
    public List<AdminStatement> stop(String sessionId) {
        Id id = Id.of(sessionId);
        return List.of(AdminStatement.of("BEGIN DBMS_MONITOR.SESSION_TRACE_DISABLE(session_id => " + id.sid()
                + ", serial_num => " + id.serial() + "); END;"));
    }

    @Override
    public String tracedSql() {
        return "SELECT sid || ',' || serial# || ',@' || inst_id FROM gv$session WHERE sql_trace = 'ENABLED'";
    }

    @Override
    public String fileSql(String sessionId) {
        return "SELECT p.tracefile FROM gv$session s JOIN gv$process p ON p.inst_id = s.inst_id "
                + "AND p.addr = s.paddr WHERE " + Id.of(sessionId).where("s.");
    }

    @Override
    public String contentSql(String file) {
        String name = file.substring(Math.max(file.lastIndexOf('/'), file.lastIndexOf('\\')) + 1);
        return "SELECT payload FROM v$diag_trace_file_contents WHERE trace_filename = '" + name.replace("'", "''")
                + "' ORDER BY line_number";
    }

    @Override
    public String followSql(String sessionId) {
        String where = Id.of(sessionId).where("s.");
        return "SELECT TO_CHAR(s.prev_exec_start, 'HH24:MI:SS') AS started, s.prev_sql_id || ':' || "
                + "s.prev_exec_id AS execution, q.sql_text FROM gv$session s JOIN gv$sqlarea q ON q.inst_id = "
                + "s.inst_id AND q.sql_id = s.prev_sql_id WHERE " + where + " UNION ALL SELECT "
                + "TO_CHAR(s.sql_exec_start, 'HH24:MI:SS'), s.sql_id || ':' || s.sql_exec_id, q.sql_text "
                + "FROM gv$session s JOIN gv$sqlarea q ON q.inst_id = s.inst_id AND q.sql_id = s.sql_id WHERE "
                + where;
    }

    @Override
    public String permissions() {
        return "EXECUTE ON DBMS_MONITOR, SELECT ON GV$SESSION, GV$PROCESS, GV$SQLAREA, V$DIAG_TRACE_FILE_CONTENTS";
    }
}
