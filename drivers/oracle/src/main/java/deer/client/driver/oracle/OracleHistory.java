package deer.client.driver.oracle;

import deer.client.core.Explanation;
import deer.client.db.history.Interval;
import deer.client.db.history.PerformanceHistory;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** AWR, ASH e ADDM (Diagnostics Pack), oppure Statspack, che non chiede licenze aggiuntive. */
final class OracleHistory implements PerformanceHistory {
    private static final String TS = "'YYYY-MM-DD HH24:MI:SS'";
    private static final String LOAD_NAMES = "('user commits', 'user calls', 'execute count', "
            + "'parse count (total)', 'physical reads', 'physical writes', 'redo size', 'session logical reads')";

    private final Function<String, String> literal;

    OracleHistory(Function<String, String> literal) {
        this.literal = literal;
    }

    @Override
    public Explanation name(Source source) {
        return (source == Source.LICENSED ? OracleText.HISTORY_LICENSED : OracleText.HISTORY_FREE).text();
    }

    @Override
    public Explanation licenseQuestion() {
        return OracleText.HISTORY_QUESTION.text();
    }

    @Override
    public Explanation missing(Source source) {
        return (source == Source.LICENSED ? OracleText.HISTORY_LICENSED_MISSING : OracleText.HISTORY_FREE_MISSING)
                .text();
    }

    @Override
    public String snapshotsSql(Source source) {
        boolean awr = source == Source.LICENSED;
        String snap = awr ? "dba_hist_snapshot" : "perfstat.stats$snapshot";
        String time = awr ? "s.end_interval_time" : "s.snap_time";
        String model = awr
                ? "SELECT m.value FROM dba_hist_sys_time_model m WHERE m.stat_name = 'DB time' AND "
                : "SELECT m.value FROM perfstat.stats$sys_time_model m JOIN perfstat.stats$time_model_statname n "
                        + "ON n.stat_id = m.stat_id WHERE n.stat_name = 'DB time' AND ";
        // Le ultime in ordine di numero: oltre il limite si perdono le più vecchie, non quelle di oggi.
        return "SELECT * FROM (SELECT s.snap_id, s.dbid, s.instance_number, TO_CHAR(" + time + ", " + TS
                + "), TO_CHAR(s.startup_time, " + TS + "), (" + model + "m.snap_id = s.snap_id AND m.dbid = s.dbid "
                + "AND m.instance_number = s.instance_number) FROM " + snap + " s "
                + "WHERE s.dbid = (SELECT dbid FROM v$database) "
                + "AND s.instance_number = (SELECT instance_number FROM v$instance) "
                + "ORDER BY s.snap_id DESC FETCH FIRST 1000 ROWS ONLY) ORDER BY 1";
    }

    @Override
    public String metricsSql(Source source, Interval i) {
        boolean awr = source == Source.LICENSED;
        String model = awr ? "dba_hist_sys_time_model" : "(SELECT m.*, n.stat_name FROM perfstat.stats$sys_time_model m "
                + "JOIN perfstat.stats$time_model_statname n ON n.stat_id = m.stat_id)";
        String events = awr ? "dba_hist_system_event" : "perfstat.stats$system_event";
        String stats = awr ? "dba_hist_sysstat" : "perfstat.stats$sysstat";
        String name = awr ? "stat_name" : "name";
        String waitClass = awr ? "e.wait_class <> 'Idle'"
                : "e.event NOT IN (SELECT name FROM v$event_name WHERE wait_class = 'Idle')";
        String event = awr ? "event_name" : "event";
        String sql = awr
                ? "SELECT 'SQL', sql_id, SUM(elapsed_time_delta) / 1e6 FROM dba_hist_sqlstat WHERE "
                        + range(i, "") + " GROUP BY sql_id"
                : "SELECT 'SQL', e.sql_id, SUM(e.elapsed_time - NVL(b.elapsed_time, 0)) / 1e6 "
                        + "FROM perfstat.stats$sql_summary e LEFT JOIN perfstat.stats$sql_summary b ON " + at("b", i, true)
                        + " AND b.old_hash_value = e.old_hash_value AND b.text_subset = e.text_subset WHERE "
                        + at("e", i, false) + " GROUP BY e.sql_id";
        return "SELECT 'TIME', e.stat_name, (e.value - NVL(b.value, 0)) / 1e6 FROM " + model + " e LEFT JOIN " + model
                + " b ON " + at("b", i, true) + " AND b.stat_id = e.stat_id WHERE " + at("e", i, false)
                + " UNION ALL SELECT 'WAIT', e." + event + ", (e.time_waited_micro - NVL(b.time_waited_micro, 0)) / 1e6 "
                + "FROM " + events + " e LEFT JOIN " + events + " b ON " + at("b", i, true) + " AND b." + event + " = e."
                + event + " WHERE " + at("e", i, false) + " AND " + waitClass
                + " UNION ALL SELECT 'LOAD', e." + name + ", e.value - NVL(b.value, 0) FROM " + stats + " e LEFT JOIN "
                + stats + " b ON " + at("b", i, true) + " AND b." + name + " = e." + name + " WHERE " + at("e", i, false)
                + " AND e." + name + " IN " + LOAD_NAMES
                + " UNION ALL " + sql + " ORDER BY 1, 3 DESC";
    }

    /** Le righe della fotografia iniziale o finale dell'intervallo. */
    private static String at(String alias, Interval i, boolean begin) {
        return alias + ".snap_id = " + (begin ? i.begin() : i.end()).id() + " AND " + alias + ".dbid = "
                + i.begin().dbid() + " AND " + alias + ".instance_number = " + i.begin().instance();
    }

    /** Le righe delle fotografie dentro l'intervallo: la prima segna solo l'inizio. */
    private static String range(Interval i, String prefix) {
        return prefix + "snap_id > " + i.begin().id() + " AND " + prefix + "snap_id <= " + i.end().id() + " AND "
                + prefix + "dbid = " + i.begin().dbid() + " AND " + prefix + "instance_number = "
                + i.begin().instance();
    }

    @Override
    public String reportSql(Source source, Interval i) {
        // Il rapporto di Statspack è uno script di SQL*Plus: da qui non si può eseguire.
        return source == Source.FREE ? ""
                : "SELECT output FROM TABLE(DBMS_WORKLOAD_REPOSITORY.AWR_REPORT_TEXT(" + i.begin().dbid() + ", "
                        + i.begin().instance() + ", " + i.begin().id() + ", " + i.end().id() + "))";
    }

    @Override
    public String activitySql(Source source, Interval i, Dimension dimension, Map<Dimension, String> filters) {
        licensed(source);
        StringBuilder where = new StringBuilder(range(i, "h."));
        filters.forEach((d, value) -> where.append(" AND ").append(key(d)).append(" = ").append(literal.apply(value)));
        String label = switch (dimension) {
            case QUERY -> "(SELECT DBMS_LOB.SUBSTR(t.sql_text, 300, 1) FROM dba_hist_sqltext t WHERE t.sql_id = "
                    + "MIN(h.sql_id) AND t.dbid = " + i.begin().dbid() + " AND ROWNUM = 1)";
            case USER -> "(SELECT u.username FROM all_users u WHERE u.user_id = MIN(h.user_id))";
            case OBJECT -> "(SELECT o.owner || '.' || o.object_name FROM all_objects o WHERE o.object_id = "
                    + "MIN(h.current_obj#) AND ROWNUM = 1)";
            default -> "NULL";
        };
        return "SELECT " + key(dimension) + ", " + label + ", COUNT(*) FROM dba_hist_active_sess_history h WHERE "
                + where + " GROUP BY " + key(dimension) + " ORDER BY COUNT(*) DESC FETCH FIRST 100 ROWS ONLY";
    }

    private static String key(Dimension d) {
        return switch (d) {
            case WAIT -> "NVL(h.event, 'ON CPU')";
            case QUERY -> "NVL(h.sql_id, '-') || '/' || NVL(h.sql_plan_hash_value, 0)";
            case USER -> "TO_CHAR(h.user_id)";
            case PROGRAM -> "NVL(h.program, '-')";
            case OBJECT -> "TO_CHAR(h.current_obj#)";
        };
    }

    @Override
    public String planSql(Source source, Interval i, String queryKey) {
        licensed(source);
        int slash = queryKey.lastIndexOf('/');
        return "SELECT plan_table_output FROM TABLE(DBMS_XPLAN.DISPLAY_AWR("
                + literal.apply(queryKey.substring(0, slash)) + ", " + Long.parseLong(queryKey.substring(slash + 1))
                + ", " + i.begin().dbid() + "))";
    }

    @Override
    public String findingsSql(Source source, Interval i) {
        licensed(source);
        return "SELECT ROUND(f.impact / 1e6, 2), f.type, f.message, (SELECT LISTAGG(a.message, ' ' ON OVERFLOW "
                + "TRUNCATE) WITHIN GROUP (ORDER BY a.action_id) FROM dba_advisor_recommendations r "
                + "JOIN dba_advisor_actions a ON a.task_id = r.task_id AND a.rec_id = r.rec_id "
                + "WHERE r.task_id = f.task_id AND r.finding_id = f.finding_id) "
                + "FROM dba_advisor_findings f JOIN dba_addm_tasks t ON t.task_id = f.task_id "
                + "WHERE t.begin_snap_id = " + i.begin().id() + " AND t.end_snap_id = " + i.end().id()
                + " AND t.dbid = " + i.begin().dbid()
                + " AND t.task_id = (SELECT MAX(task_id) FROM dba_addm_tasks WHERE begin_snap_id = " + i.begin().id()
                + " AND end_snap_id = " + i.end().id() + " AND dbid = " + i.begin().dbid() + ") "
                + "ORDER BY f.impact DESC NULLS LAST";
    }

    @Override
    public String createSnapshot(Source source) {
        return source == Source.LICENSED ? "BEGIN\n  DBMS_WORKLOAD_REPOSITORY.CREATE_SNAPSHOT;\nEND;"
                : "BEGIN\n  perfstat.statspack.snap;\nEND;";
    }

    @Override
    public String analyze(Source source, Interval i) {
        licensed(source);
        return "DECLARE\n  task VARCHAR2(128);\nBEGIN\n  DBMS_ADDM.ANALYZE_INST(task, " + i.begin().id() + ", "
                + i.end().id() + ", " + i.begin().instance() + ", " + i.begin().dbid() + ");\nEND;";
    }

    @Override
    public String createBaseline(Source source, Interval i, String name) {
        licensed(source);
        return "BEGIN\n  DBMS_WORKLOAD_REPOSITORY.CREATE_BASELINE(start_snap_id => " + i.begin().id()
                + ", end_snap_id => " + i.end().id() + ", baseline_name => " + literal.apply(name) + ", dbid => "
                + i.begin().dbid() + ");\nEND;";
    }

    @Override
    public List<String> licensedNames() {
        return List.of("dba_hist", "active_sess", "dbms_workload", "dbms_addm", "dbms_xplan", "dba_advisor",
                "dba_addm");
    }

    private static void licensed(Source source) {
        if (source != Source.LICENSED) {
            throw new UnsupportedOperationException("solo con la fonte con licenza");
        }
    }
}
