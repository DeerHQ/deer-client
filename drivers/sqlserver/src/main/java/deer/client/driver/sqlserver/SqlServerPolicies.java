package deer.client.driver.sqlserver;

import static deer.client.db.admin.ToolKit.change;
import static deer.client.db.admin.ToolKit.view;
import static deer.client.db.admin.ToolText.*;

import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ToolArea;
import java.util.List;

/** Criteri di gestione (Policy-Based Management) letti da msdb: definizioni e storia delle valutazioni. */
final class SqlServerPolicies {
    private SqlServerPolicies() {}

    static ToolArea area() {
        return new ToolArea("pbm", PBM.text(), List.of(
                view("pbm.policies", PBM_POLICIES, PBM_HELP, "SELECT p.policy_id AS ID, p.name AS POLICY_NAME, "
                        + "c.name AS CONDITION_NAME, c.facet AS FACET, cat.name AS CATEGORY, "
                        + "p.execution_mode AS EVALUATION_MODE, p.is_enabled AS ENABLED "
                        + "FROM msdb.dbo.syspolicy_policies p JOIN msdb.dbo.syspolicy_conditions c "
                        + "ON c.condition_id = p.condition_id LEFT JOIN msdb.dbo.syspolicy_policy_categories cat "
                        + "ON cat.policy_category_id = p.policy_category_id WHERE p.is_system = 0 ORDER BY 2"),
                view("pbm.conditions", PBM_CONDITIONS, PBM_HELP, "SELECT name AS CONDITION_NAME, facet AS FACET, "
                        + "CAST(expression AS nvarchar(max)) AS EXPRESSION FROM msdb.dbo.syspolicy_conditions "
                        + "WHERE is_system = 0 ORDER BY 1"),
                view("pbm.targets", PBM_TARGETS, PBM_HELP, "SELECT s.object_set_name AS OBJECT_SET, "
                        + "s.facet_name AS FACET, t.type_skeleton AS TARGET, t.enabled AS ENABLED "
                        + "FROM msdb.dbo.syspolicy_object_sets s JOIN msdb.dbo.syspolicy_target_sets t "
                        + "ON t.object_set_id = s.object_set_id WHERE s.is_system = 0 ORDER BY 1, 3"),
                view("pbm.history", PBM_HISTORY, PBM_HELP, "SELECT TOP 500 p.name AS POLICY_NAME, "
                        + "h.start_date AS STARTED, CASE WHEN d.exception IS NOT NULL THEN 'NOT EVALUATED' "
                        + "WHEN d.result = 1 THEN 'OK' ELSE 'OUT OF POLICY' END AS RESULT, "
                        + "d.target_query_expression AS TARGET, CAST(d.result_detail AS nvarchar(max)) AS DETAIL, "
                        + "d.exception_message AS ERROR FROM msdb.dbo.syspolicy_policy_execution_history h "
                        + "JOIN msdb.dbo.syspolicy_policies p ON p.policy_id = h.policy_id "
                        + "JOIN msdb.dbo.syspolicy_policy_execution_history_details d ON d.history_id = h.history_id "
                        + "ORDER BY h.start_date DESC")));
    }

    static List<InstanceAction> actions(String viewId) {
        if (!viewId.equals("pbm.policies")) {
            return List.of();
        }
        return List.of(
                change("pbm.on", OBJECT_ENABLE, PBM_NOTE, true, null, (r, v) -> List.of(
                        "EXEC msdb.dbo.sp_syspolicy_update_policy @policy_id = " + Integer.parseInt(r.get("ID"))
                                + ", @is_enabled = 1;")),
                change("pbm.off", OBJECT_DISABLE, PBM_NOTE, true, null, (r, v) -> List.of(
                        "EXEC msdb.dbo.sp_syspolicy_update_policy @policy_id = " + Integer.parseInt(r.get("ID"))
                                + ", @is_enabled = 0;")),
                change("pbm.drop", OBJECT_DROP, PBM_NOTE, true, "POLICY_NAME", (r, v) -> List.of(
                        "EXEC msdb.dbo.sp_syspolicy_delete_policy @policy_id = " + Integer.parseInt(r.get("ID")) + ";")));
    }
}
