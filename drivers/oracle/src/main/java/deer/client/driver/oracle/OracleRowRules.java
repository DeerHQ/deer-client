package deer.client.driver.oracle;

import static deer.client.db.admin.ToolKit.change;
import static deer.client.db.admin.ToolKit.literal;
import static deer.client.db.admin.ToolKit.view;
import static deer.client.db.admin.ToolText.*;

import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ToolArea;
import java.util.List;
import java.util.Map;

/** Regole sulle righe (DBMS_RLS), oscuramento delle colonne (DBMS_REDACT) e audit di dettaglio (DBMS_FGA). */
final class OracleRowRules {
    private OracleRowRules() {}

    static ToolArea area() {
        return new ToolArea("rls", RLS.text(), List.of(
                view("rls.policies", RLS_POLICIES, RLS_ORA_HELP, "SELECT object_owner AS OWNER, "
                        + "object_name AS TABLE_NAME, policy_group AS POLICY_GROUP, policy_name AS POLICY_NAME, "
                        + "pf_owner || '.' || function AS FUNCTION_NAME, sel AS SEL, ins AS INS, upd AS UPD, "
                        + "del AS DEL, enable AS ENABLED FROM all_policies ORDER BY 1, 2, 4"),
                view("rls.redaction", RLS_REDACTION, RLS_REDACT_HELP, "SELECT c.object_owner AS OWNER, "
                        + "c.object_name AS TABLE_NAME, p.policy_name AS POLICY_NAME, c.column_name AS COLUMN_NAME, "
                        + "c.function_type AS KIND, p.enable AS ENABLED FROM redaction_columns c "
                        + "JOIN redaction_policies p ON p.object_owner = c.object_owner "
                        + "AND p.object_name = c.object_name ORDER BY 1, 2, 4"),
                view("rls.audit", RLS_AUDIT, RLS_ORA_HELP, "SELECT object_schema AS OWNER, object_name AS TABLE_NAME, "
                        + "policy_name AS POLICY_NAME, policy_text AS CONDITION_TEXT, enabled AS ENABLED "
                        + "FROM all_audit_policies ORDER BY 1, 2, 3")));
    }

    static List<InstanceAction> actions(String viewId) {
        return switch (viewId) {
            case "rls.policies" -> List.of(
                    change("rls.add", RLS_CREATE, RLS_CREATE_NOTE, false, null, (r, v) -> List.of(
                            "BEGIN DBMS_RLS.ADD_POLICY(object_schema => " + literal(v.get(0)) + ", object_name => "
                                    + literal(v.get(1)) + ", policy_name => " + literal(v.get(2))
                                    + ", policy_function => " + literal(v.get(3)) + "); END;"),
                            SCHEMA, TABLE, RLS_NAME, RLS_FUNCTION),
                    change("rls.on", OBJECT_ENABLE, RLS_NOTE, true, null, (r, v) -> List.of(rls(r, "ENABLE_POLICY",
                            ", enable => TRUE"))),
                    change("rls.off", OBJECT_DISABLE, RLS_NOTE, true, null, (r, v) -> List.of(rls(r, "ENABLE_POLICY",
                            ", enable => FALSE"))),
                    change("rls.drop", OBJECT_DROP, RLS_NOTE, true, "POLICY_NAME", (r, v) -> List.of(
                            rls(r, "DROP_POLICY", ""))));
            case "rls.redaction" -> List.of(
                    change("rls.redact", RLS_REDACT_ADD, RLS_REDACT_NOTE, false, null, (r, v) -> List.of(
                            "BEGIN DBMS_REDACT.ADD_POLICY(object_schema => " + literal(v.get(0)) + ", object_name => "
                                    + literal(v.get(1)) + ", policy_name => " + literal(v.get(2))
                                    + ", column_name => " + literal(v.get(3))
                                    + ", function_type => DBMS_REDACT.FULL, expression => '1=1'); END;"),
                            SCHEMA, TABLE, RLS_NAME, RLS_COLUMN),
                    change("rls.unredact", OBJECT_DROP, RLS_NOTE, true, "POLICY_NAME", (r, v) -> List.of(
                            "BEGIN DBMS_REDACT.DROP_POLICY(" + target(r) + "); END;")));
            case "rls.audit" -> List.of(
                    change("rls.fga", RLS_AUDIT_ADD, RLS_NOTE, false, null, (r, v) -> List.of(
                            "BEGIN DBMS_FGA.ADD_POLICY(object_schema => " + literal(v.get(0)) + ", object_name => "
                                    + literal(v.get(1)) + ", policy_name => " + literal(v.get(2))
                                    + ", audit_condition => " + literal(v.get(3)) + "); END;"),
                            SCHEMA, TABLE, RLS_NAME, RLS_CONDITION),
                    change("rls.unfga", OBJECT_DROP, RLS_NOTE, true, "POLICY_NAME", (r, v) -> List.of(
                            "BEGIN DBMS_FGA.DROP_POLICY(" + target(r) + "); END;")));
            default -> List.of();
        };
    }

    private static String rls(Map<String, String> row, String procedure, String extra) {
        return "BEGIN DBMS_RLS." + procedure + "(" + target(row) + extra + "); END;";
    }

    private static String target(Map<String, String> row) {
        return "object_schema => " + literal(row.get("OWNER")) + ", object_name => " + literal(row.get("TABLE_NAME"))
                + ", policy_name => " + literal(row.get("POLICY_NAME"));
    }
}
