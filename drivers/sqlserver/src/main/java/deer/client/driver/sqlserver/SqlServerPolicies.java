package deer.client.driver.sqlserver;

import static deer.client.db.admin.ToolKit.change;
import static deer.client.db.admin.ToolKit.query;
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
                        + "p.execution_mode AS EVALUATION_MODE, p.is_enabled AS ENABLED, "
                        + "CAST(c.expression AS nvarchar(max)) AS EXPRESSION, (SELECT TOP 1 t.type_skeleton FROM "
                        + "msdb.dbo.syspolicy_target_sets t WHERE t.object_set_id = p.object_set_id) AS TARGET "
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
        if (viewId.equals("pbm.conditions")) {
            return List.of(change("pbm.edit", PBM_EDIT, PBM_NOTE, true, null, (r, v) -> List.of(
                    "EXEC msdb.dbo.sp_syspolicy_update_condition @name = " + n(r.get("CONDITION_NAME"))
                            + ", @expression = " + n(v.get(0)) + ";"), PBM_EXPRESSION));
        }
        if (!viewId.equals("pbm.policies")) {
            return List.of();
        }
        return List.of(
                change("pbm.new", PBM_NEW, PBM_NEW_NOTE, false, null, (r, v) -> List.of(
                        condition(v.get(0), "Database", equality(v.get(1), v.get(2))),
                        policy(v.get(0), "Database", "Server/Database")), PBM_NAME, PBM_PROPERTY, PBM_VALUE),
                query("pbm.export", PBM_EXPORT, true, (r, v) -> export(r)),
                change("pbm.rename", PBM_RENAME, PBM_NOTE, true, null, (r, v) -> List.of(
                        "EXEC msdb.dbo.sp_syspolicy_rename_policy @policy_id = " + Integer.parseInt(r.get("ID"))
                                + ", @name = " + n(v.get(0)) + ";"), PBM_NAME),
                change("pbm.on", OBJECT_ENABLE, PBM_NOTE, true, null, (r, v) -> List.of(
                        "EXEC msdb.dbo.sp_syspolicy_update_policy @policy_id = " + Integer.parseInt(r.get("ID"))
                                + ", @is_enabled = 1;")),
                change("pbm.off", OBJECT_DISABLE, PBM_NOTE, true, null, (r, v) -> List.of(
                        "EXEC msdb.dbo.sp_syspolicy_update_policy @policy_id = " + Integer.parseInt(r.get("ID"))
                                + ", @is_enabled = 0;")),
                change("pbm.drop", OBJECT_DROP, PBM_NOTE, true, "POLICY_NAME", (r, v) -> List.of(
                        "EXEC msdb.dbo.sp_syspolicy_delete_policy @policy_id = " + Integer.parseInt(r.get("ID")) + ";")));
    }
    private static String n(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }

    /** {@code @Proprietà = valore} nella forma XML di msdb; vero e falso sono funzioni, il resto testo. */
    static String equality(String property, String value) {
        if (!property.matches("[A-Za-z]+")) {
            throw new IllegalArgumentException(property);
        }
        boolean bool = value.equalsIgnoreCase("true") || value.equalsIgnoreCase("false");
        String type = bool ? "Bool" : value.matches("\\d+") ? "Numeric" : "String";
        String operand = bool ? "<Function><TypeClass>Bool</TypeClass><FunctionType>"
                + (value.equalsIgnoreCase("true") ? "True" : "False")
                + "</FunctionType><ReturnType>Bool</ReturnType><Count>0</Count></Function>"
                : "<Constant><TypeClass>" + type + "</TypeClass><ObjType>System."
                        + (type.equals("Numeric") ? "Int32" : "String") + "</ObjType><Value>"
                        + value.replace("&", "&amp;").replace("<", "&lt;") + "</Value></Constant>";
        return "<Operator><TypeClass>Bool</TypeClass><OpType>EQ</OpType><Count>2</Count><Attribute><TypeClass>"
                + type + "</TypeClass><Name>" + property + "</Name></Attribute>" + operand + "</Operator>";
    }

    private static String condition(String name, String facet, String expression) {
        return "EXEC msdb.dbo.sp_syspolicy_add_condition @name = " + n(name + " condition") + ", @facet = "
                + n(facet) + ", @expression = " + n(expression) + ";";
    }

    /** Criterio a richiesta con il suo insieme di destinazioni; la condizione si chiama «nome condition». */
    private static String policy(String name, String facet, String target) {
        return "DECLARE @set int, @target int, @policy int;\n"
                + "EXEC msdb.dbo.sp_syspolicy_add_object_set @object_set_name = " + n(name + " set")
                + ", @facet = " + n(facet) + ", @object_set_id = @set OUTPUT;\n"
                + "EXEC msdb.dbo.sp_syspolicy_add_target_set @object_set_name = " + n(name + " set")
                + ", @type_skeleton = " + n(target) + ", @type = " + n(target.substring(target.lastIndexOf('/') + 1)
                        .toUpperCase(java.util.Locale.ROOT))
                + ", @enabled = True, @target_set_id = @target OUTPUT;\n"
                + "EXEC msdb.dbo.sp_syspolicy_add_policy @name = " + n(name) + ", @condition_name = "
                + n(name + " condition") + ", @execution_mode = 0, @is_enabled = False, @object_set = "
                + n(name + " set") + ", @policy_id = @policy OUTPUT;";
    }

    /** Lo script che ricrea condizione, destinazione e criterio su un altro server. */
    static String export(java.util.Map<String, String> row) {
        String name = row.get("POLICY_NAME");
        String target = row.get("TARGET");
        String script = condition(name, row.get("FACET"), row.get("EXPRESSION"));
        return target == null || target.isBlank() ? script
                : script + "\n" + policy(name, row.get("FACET"), target)
                        + "\n-- target filters and categories are not included";
    }

}
