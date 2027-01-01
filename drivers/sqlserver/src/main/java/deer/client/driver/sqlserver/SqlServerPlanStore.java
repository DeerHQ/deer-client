package deer.client.driver.sqlserver;

import deer.client.core.Explanation;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.PlanStore;
import java.util.List;
import java.util.Locale;

/**
 * I piani di SQL Server: Query Store (piani fissati e suggerimenti), guide di
 * piano, raccomandazioni e correzione automatica.
 */
final class SqlServerPlanStore implements PlanStore {
    private static final String COLUMNS = "p.query_id, p.plan_id, CAST(p.is_forced_plan AS int), "
            + "CASE WHEN p.is_forced_plan = 1 THEN p.plan_forcing_type_desc ELSE '' END, "
            + "CONVERT(nvarchar(23), MAX(rs.last_execution_time), 121), SUM(rs.count_executions), "
            + average("duration", 1000) + ", " + average("cpu_time", 1000) + ", " + average("logical_io_reads", 1)
            + ", CASE WHEN p.last_force_failure_reason <> 0 THEN p.last_force_failure_reason_desc ELSE '' END, "
            + "t.query_sql_text";

    private static final String FROM = " FROM sys.query_store_query q "
            + "JOIN sys.query_store_query_text t ON t.query_text_id = q.query_text_id "
            + "JOIN sys.query_store_plan p ON p.query_id = q.query_id "
            + "LEFT JOIN sys.query_store_runtime_stats rs ON rs.plan_id = p.plan_id ";

    private static final String GROUP = " GROUP BY p.query_id, p.plan_id, p.is_forced_plan, "
            + "p.plan_forcing_type_desc, p.last_force_failure_reason, p.last_force_failure_reason_desc, "
            + "t.query_sql_text ORDER BY p.query_id DESC, p.plan_id";

    private static String average(String column, int divisor) {
        return "CAST(SUM(rs.avg_" + column + " * rs.count_executions) / NULLIF(SUM(rs.count_executions), 0) / "
                + divisor + " AS decimal(18, 2))";
    }

    private static String unicode(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }

    /** Un identificatore del Query Store: solo un numero finisce in un'istruzione. */
    private static long id(String text) {
        return Long.parseLong(text.strip());
    }

    private static String option(String hint) {
        String h = hint == null ? "" : hint.strip();
        if (h.isEmpty()) {
            throw new IllegalArgumentException("OPTION (…)");
        }
        return h.toUpperCase(Locale.ROOT).startsWith("OPTION") ? h : "OPTION (" + h + ")";
    }

    private static String required(String text, String what) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException(what);
        }
        return text.strip();
    }

    @Override
    public Explanation help() {
        return SqlServerText.PLANS_HELP.text();
    }

    @Override
    public String precheckSql() {
        return "SELECT CASE WHEN actual_state = 0 THEN 'QUERY_STORE' ELSE '' END FROM sys.database_query_store_options";
    }

    @Override
    public String plansSql(String search) {
        String like = search == null ? "" : search.strip()
                .replace("~", "~~").replace("%", "~%").replace("_", "~_").replace("[", "~[");
        return "SELECT TOP (500) " + COLUMNS + FROM + "WHERE q.is_internal_query = 0"
                + (like.isEmpty() ? "" : " AND t.query_sql_text LIKE " + unicode("%" + like + "%") + " ESCAPE '~'")
                + GROUP;
    }

    @Override
    public String plansOfSql(String queryId) {
        return "SELECT " + COLUMNS + FROM + "WHERE p.query_id = " + id(queryId) + GROUP;
    }

    @Override
    public String forcedSql() {
        return "SELECT " + COLUMNS + FROM + "WHERE p.is_forced_plan = 1" + GROUP;
    }

    @Override
    public List<AdminStatement> force(String queryId, String planId) {
        return List.of(AdminStatement.of("EXEC sys.sp_query_store_force_plan @query_id = " + id(queryId)
                + ", @plan_id = " + id(planId) + ";"));
    }

    @Override
    public List<AdminStatement> unforce(String queryId, String planId) {
        return List.of(AdminStatement.of("EXEC sys.sp_query_store_unforce_plan @query_id = " + id(queryId)
                + ", @plan_id = " + id(planId) + ";"));
    }

    @Override
    public String hintsSql() {
        return "SELECT h.query_id, h.query_hint_text, CASE WHEN h.last_query_hint_failure_reason <> 0 "
                + "THEN h.last_query_hint_failure_reason_desc ELSE '' END, t.query_sql_text "
                + "FROM sys.query_store_query_hints h JOIN sys.query_store_query q ON q.query_id = h.query_id "
                + "JOIN sys.query_store_query_text t ON t.query_text_id = q.query_text_id ORDER BY h.query_id";
    }

    @Override
    public List<AdminStatement> setHint(String queryId, String hint) {
        return List.of(AdminStatement.of("EXEC sys.sp_query_store_set_hints @query_id = " + id(queryId)
                + ", @query_hints = " + unicode(option(hint)) + ";"));
    }

    @Override
    public List<AdminStatement> clearHint(String queryId) {
        return List.of(AdminStatement.of("EXEC sys.sp_query_store_clear_hints @query_id = " + id(queryId) + ";"));
    }

    @Override
    public String guidesSql() {
        return "SELECT name, CAST(is_disabled AS int), scope_type_desc, hints, query_text FROM sys.plan_guides "
                + "ORDER BY name";
    }

    @Override
    public List<AdminStatement> createGuide(String name, String statement, String hint) {
        return List.of(AdminStatement.of("EXEC sys.sp_create_plan_guide @name = " + unicode(required(name, "@name"))
                + ", @stmt = " + unicode(required(statement, "@stmt")) + ", @type = N'SQL', @module_or_batch = NULL, "
                + "@params = NULL, @hints = " + unicode(option(hint)) + ";"));
    }

    @Override
    public List<AdminStatement> controlGuide(String operation, String name) {
        if (!List.of("ENABLE", "DISABLE", "DROP").contains(operation)) {
            throw new IllegalArgumentException(operation);
        }
        return List.of(AdminStatement.of("EXEC sys.sp_control_plan_guide @operation = " + unicode(operation)
                + ", @name = " + unicode(name) + ";"));
    }

    @Override
    public String recommendationsSql() {
        return "SELECT name, reason, JSON_VALUE(state, '$.currentValue'), score, "
                + "JSON_VALUE(details, '$.implementationDetails.script') FROM sys.dm_db_tuning_recommendations "
                + "ORDER BY score DESC";
    }

    @Override
    public String autoCorrectionSql() {
        return "SELECT desired_state_desc, actual_state_desc, reason_desc FROM sys.database_automatic_tuning_options "
                + "WHERE name = N'FORCE_LAST_GOOD_PLAN'";
    }

    @Override
    public Explanation autoCorrectionHelp() {
        return SqlServerText.PLANS_AUTO.text();
    }

    @Override
    public List<AdminStatement> autoCorrection(boolean on) {
        return List.of(AdminStatement.of("ALTER DATABASE CURRENT SET AUTOMATIC_TUNING (FORCE_LAST_GOOD_PLAN = "
                + (on ? "ON" : "OFF") + ");"));
    }
}
