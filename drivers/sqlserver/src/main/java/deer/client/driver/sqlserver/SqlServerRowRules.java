package deer.client.driver.sqlserver;

import static deer.client.db.admin.ToolKit.change;
import static deer.client.db.admin.ToolKit.query;
import static deer.client.db.admin.ToolKit.view;
import static deer.client.db.admin.ToolText.*;

import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ToolArea;
import java.util.List;
import java.util.Map;

/** Regole sulle righe: criteri di sicurezza e predicati. */
final class SqlServerRowRules {
    private SqlServerRowRules() {}

    static ToolArea area() {
        return new ToolArea("rls", RLS.text(), List.of(view("rls.policies", RLS_POLICIES, RLS_MS_HELP,
                "SELECT SCHEMA_NAME(p.schema_id) AS SCHEMA_NAME, p.name AS POLICY_NAME, p.is_enabled AS ENABLED, "
                        + "OBJECT_SCHEMA_NAME(x.target_object_id) AS TABLE_SCHEMA, "
                        + "OBJECT_NAME(x.target_object_id) AS TABLE_NAME, x.predicate_type_desc AS KIND, "
                        + "x.operation_desc AS OPERATION, x.predicate_definition AS PREDICATE "
                        + "FROM sys.security_policies p JOIN sys.security_predicates x ON x.object_id = p.object_id "
                        + "ORDER BY 1, 2, 4, 5")));
    }

    static List<InstanceAction> actions(SqlServerPlugin plugin) {
        return List.of(
                change("rls.create", RLS_CREATE, RLS_CREATE_NOTE, false, null, (r, v) -> List.of(
                        create(plugin, v, "OFF")), SCHEMA, RLS_NAME, RLS_FUNCTION, RLS_COLUMN, TABLE),
                query("rls.preview", RLS_PREVIEW, false, (r, v) -> "BEGIN TRANSACTION;\n" + create(plugin, v, "ON")
                        + "\nEXECUTE AS USER = N'" + v.get(5).replace("'", "''") + "';\nSELECT TOP 100 * FROM "
                        + name(plugin, v.get(0), v.get(4)) + ";\nREVERT;\nROLLBACK;",
                        SCHEMA, RLS_NAME, RLS_FUNCTION, RLS_COLUMN, TABLE, RLS_USER),
                change("rls.on", OBJECT_ENABLE, RLS_NOTE, true, null, (r, v) -> List.of(
                        "ALTER SECURITY POLICY " + policy(plugin, r) + " WITH (STATE = ON);")),
                change("rls.off", OBJECT_DISABLE, RLS_NOTE, true, null, (r, v) -> List.of(
                        "ALTER SECURITY POLICY " + policy(plugin, r) + " WITH (STATE = OFF);")),
                change("rls.drop", OBJECT_DROP, RLS_NOTE, true, "POLICY_NAME", (r, v) -> List.of(
                        "DROP SECURITY POLICY " + policy(plugin, r) + ";")));
    }

    /** La funzione è scritta come schema.nome; la tabella sta nello schema del criterio. */
    private static String create(SqlServerPlugin plugin, List<String> v, String state) {
        String[] function = v.get(2).split("\\.", 2);
        String qualified = function.length == 2 ? name(plugin, function[0], function[1])
                : name(plugin, v.get(0), function[0]);
        return "CREATE SECURITY POLICY " + name(plugin, v.get(0), v.get(1)) + "\n    ADD FILTER PREDICATE "
                + qualified + "(" + plugin.quoteIdentifier(v.get(3)) + ") ON " + name(plugin, v.get(0), v.get(4))
                + "\n    WITH (STATE = " + state + ");";
    }

    private static String name(SqlServerPlugin plugin, String schema, String object) {
        return plugin.quoteIdentifier(schema) + "." + plugin.quoteIdentifier(object);
    }

    private static String policy(SqlServerPlugin plugin, Map<String, String> row) {
        return name(plugin, row.get("SCHEMA_NAME"), row.get("POLICY_NAME"));
    }
}
