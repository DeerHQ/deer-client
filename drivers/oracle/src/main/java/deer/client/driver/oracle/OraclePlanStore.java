package deer.client.driver.oracle;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

import deer.client.core.Explanation;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.PlanBaselines;
import deer.client.db.admin.PlanStore;

/** I piani approvati di Oracle, con DBMS_SPM. Consulenti e profili, a pagamento, sono i soli metodi in fondo. */
final class OraclePlanStore implements PlanStore, PlanBaselines {

    /** Le undici colonne di un piano, nell'ordine che l'app si aspetta. */
    private static final String PLANS = "SELECT sql_handle, plan_name, "
            + "CASE WHEN enabled = 'YES' AND (accepted = 'YES' OR fixed = 'YES') THEN '1' ELSE '0' END, "
            + "origin || CASE WHEN fixed = 'YES' THEN ', FIXED' END || CASE WHEN enabled = 'NO' THEN ', DISABLED' END "
            + "|| CASE WHEN accepted = 'NO' THEN ', NOT ACCEPTED' END, "
            + "TO_CHAR(last_executed, 'YYYY-MM-DD HH24:MI:SS'), TO_CHAR(executions), "
            + "TO_CHAR(ROUND(elapsed_time / NULLIF(executions, 0) / 1000, 3)), "
            + "TO_CHAR(ROUND(cpu_time / NULLIF(executions, 0) / 1000, 3)), "
            + "TO_CHAR(ROUND(buffer_gets / NULLIF(executions, 0))), "
            + "CASE WHEN reproduced = 'NO' THEN 'REPRODUCED = NO' END, "
            + "DBMS_LOB.SUBSTR(sql_text, 2000, 1) FROM dba_sql_plan_baselines";

    @Override
    public Explanation help() {
        return OracleText.PLANS_HELP.text();
    }

    @Override
    public Optional<PlanBaselines> baselines() {
        return Optional.of(this);
    }

    @Override
    public String precheckSql() {
        return "SELECT '' FROM dual";
    }

    @Override
    public String plansSql(String search) {
        String text = search == null ? "" : search.strip();
        return PLANS + (text.isEmpty() ? "" : " WHERE sql_handle = " + literal(text) + " OR plan_name = "
                + literal(text) + " OR DBMS_LOB.INSTR(UPPER(sql_text), " + literal(text.toUpperCase(Locale.ROOT))
                + ") > 0") + " ORDER BY last_executed DESC NULLS LAST, sql_handle, plan_name";
    }

    @Override
    public String plansOfSql(String queryId) {
        return PLANS + " WHERE sql_handle = " + literal(queryId);
    }

    @Override
    public String forcedSql() {
        return PLANS + " WHERE enabled = 'YES' AND (accepted = 'YES' OR fixed = 'YES') ORDER BY sql_handle";
    }

    @Override
    public List<AdminStatement> force(String queryId, String planId) {
        return List.of(alter(queryId, planId, "enabled", "YES"), alter(queryId, planId, "fixed", "YES"));
    }

    @Override
    public List<AdminStatement> unforce(String queryId, String planId) {
        // Disattivato, e non solo non più fisso: un piano accettato e attivo vincolerebbe ancora la query.
        return List.of(alter(queryId, planId, "fixed", "NO"), alter(queryId, planId, "enabled", "NO"));
    }

    @Override
    public String hintsSql() {
        return "";
    }

    @Override
    public List<AdminStatement> setHint(String queryId, String hint) {
        return List.of();
    }

    @Override
    public List<AdminStatement> clearHint(String queryId) {
        return List.of();
    }

    @Override
    public String guidesSql() {
        return "";
    }

    @Override
    public List<AdminStatement> createGuide(String name, String statement, String hint) {
        return List.of();
    }

    @Override
    public List<AdminStatement> controlGuide(String operation, String name) {
        return List.of();
    }

    @Override
    public String recommendationsSql() {
        return "";
    }

    @Override
    public String autoCorrectionSql() {
        return "";
    }

    @Override
    public Explanation autoCorrectionHelp() {
        return help();
    }

    @Override
    public List<AdminStatement> autoCorrection(boolean on) {
        return List.of();
    }

    @Override
    public String cursorsSql(String search) {
        String text = search == null ? "" : search.strip();
        return "SELECT sql_id, TO_CHAR(plan_hash_value), TO_CHAR(SUM(executions)), "
                + "TO_CHAR(ROUND(SUM(elapsed_time) / NULLIF(SUM(executions), 0) / 1000, 3)), "
                + "MAX(SUBSTR(sql_text, 1, 1000)) FROM v$sql WHERE plan_hash_value > 0 AND parsing_schema_name "
                + "NOT IN ('SYS', 'SYSTEM', 'DBSNMP')" + (text.isEmpty() ? "" : " AND (sql_id = " + literal(text)
                        + " OR INSTR(UPPER(sql_text), " + literal(text.toUpperCase(Locale.ROOT)) + ") > 0)")
                + " GROUP BY sql_id, plan_hash_value ORDER BY SUM(elapsed_time) DESC";
    }

    @Override
    public List<AdminStatement> capture(String cursorId, String planHash, boolean fixed) {
        return List.of(block("n PLS_INTEGER", "n := DBMS_SPM.LOAD_PLANS_FROM_CURSOR_CACHE(sql_id => "
                + literal(cursorId) + ", plan_hash_value => " + number(planHash) + ", fixed => '"
                + (fixed ? "YES" : "NO") + "');"));
    }

    @Override
    public List<AdminStatement> applyTo(String cursorId, String planHash, String originalSql) {
        String original = originalSql.strip().replaceAll("[;\\s]+$", "");
        return List.of(block("n PLS_INTEGER", "n := DBMS_SPM.LOAD_PLANS_FROM_CURSOR_CACHE(sql_id => "
                + literal(cursorId) + ", plan_hash_value => " + number(planHash) + ", sql_text => "
                + literal(original) + ");"));
    }

    @Override
    public List<AdminStatement> enable(String queryId, String planId, boolean on) {
        return List.of(alter(queryId, planId, "enabled", on ? "YES" : "NO"));
    }

    @Override
    public List<AdminStatement> accept(String queryId, String planId) {
        return List.of(block("r CLOB", evolve(queryId, planId, "YES")));
    }

    @Override
    public String verifyScript(String queryId, String planId) {
        return "DECLARE\n  r CLOB;\nBEGIN\n  " + evolve(queryId, planId, "NO")
                + "\n  DBMS_OUTPUT.PUT_LINE(DBMS_LOB.SUBSTR(r, 32000, 1));\nEND;\n/";
    }

    @Override
    public List<AdminStatement> drop(String queryId, String planId) {
        return List.of(block("n PLS_INTEGER", "n := DBMS_SPM.DROP_SQL_PLAN_BASELINE(" + plan(queryId, planId)
                + ");"));
    }

    @Override
    public String outlinesSql() {
        return "SELECT owner, name, category, used, enabled FROM dba_outlines ORDER BY owner, name";
    }

    @Override
    public List<AdminStatement> export(String owner, String table, String queryId) {
        String where = "table_name => " + name(table) + ", table_owner => " + name(owner);
        return List.of(AdminStatement.of("BEGIN DBMS_SPM.CREATE_STGTAB_BASELINE(" + where + "); END;"),
                block("n PLS_INTEGER", "n := DBMS_SPM.PACK_STGTAB_BASELINE(" + where + ", sql_handle => "
                        + literal(queryId) + ");"));
    }

    @Override
    public List<AdminStatement> load(String owner, String table) {
        return List.of(block("n PLS_INTEGER", "n := DBMS_SPM.UNPACK_STGTAB_BASELINE(table_name => " + name(table)
                + ", table_owner => " + name(owner) + ");"));
    }

    @Override
    public String tuningScript(String cursorId) {
        String task = literal("dc_" + cursorId);
        return "DECLARE\n  t VARCHAR2(128);\nBEGIN\n  t := DBMS_SQLTUNE.CREATE_TUNING_TASK(sql_id => "
                + literal(cursorId) + ", task_name => " + task + ");\n  DBMS_SQLTUNE.EXECUTE_TUNING_TASK(" + task
                + ");\nEND;\n/\nSELECT DBMS_SQLTUNE.REPORT_TUNING_TASK(" + task + ") FROM dual;\n"
                + "-- Per accettare il profilo proposto:\n-- EXEC DBMS_SQLTUNE.ACCEPT_SQL_PROFILE(task_name => "
                + task + ", force_match => FALSE);";
    }

    @Override
    public String accessScript(String sql) {
        return "DECLARE\n  t VARCHAR2(128) := 'dc_access';\nBEGIN\n  DBMS_ADVISOR.QUICK_TUNE("
                + "DBMS_ADVISOR.SQLACCESS_ADVISOR, t, " + literal(sql.strip().replaceAll("[;\\s]+$", ""))
                + ");\nEND;\n/\nSELECT DBMS_ADVISOR.GET_TASK_SCRIPT('dc_access') FROM dual;";
    }

    @Override
    public String profilesSql() {
        return "SELECT name, status, force_matching, TO_CHAR(created, 'YYYY-MM-DD'), "
                + "DBMS_LOB.SUBSTR(sql_text, 1000, 1) FROM dba_sql_profiles ORDER BY created DESC";
    }

    @Override
    public List<AdminStatement> dropProfile(String name) {
        return List.of(AdminStatement.of("BEGIN DBMS_SQLTUNE.DROP_SQL_PROFILE(name => " + literal(name)
                + "); END;"));
    }

    private static String plan(String queryId, String planId) {
        return "sql_handle => " + literal(queryId) + ", plan_name => " + literal(planId);
    }

    private static String evolve(String queryId, String planId, String commit) {
        return "r := DBMS_SPM.EVOLVE_SQL_PLAN_BASELINE(" + plan(queryId, planId) + ", verify => 'YES', commit => '"
                + commit + "');";
    }

    private static AdminStatement alter(String queryId, String planId, String attribute, String value) {
        return block("n PLS_INTEGER", "n := DBMS_SPM.ALTER_SQL_PLAN_BASELINE(" + plan(queryId, planId)
                + ", attribute_name => '" + attribute + "', attribute_value => '" + value + "');");
    }

    private static AdminStatement block(String declaration, String body) {
        return AdminStatement.of("DECLARE " + declaration + "; BEGIN " + body + " END;");
    }

    private static String literal(String text) {
        return "'" + text.replace("'", "''") + "'";
    }

    /** Un nome di schema o tabella scritto come lo tiene il catalogo. */
    private static String name(String text) {
        return literal(text.strip().toUpperCase(Locale.ROOT));
    }

    private static long number(String text) {
        return Long.parseLong(text.strip());
    }
}
