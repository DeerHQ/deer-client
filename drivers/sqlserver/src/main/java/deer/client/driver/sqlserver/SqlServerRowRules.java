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
                        + "x.operation_desc AS OPERATION, x.predicate_definition AS PREDICATE, "
                        + "'CREATE SECURITY POLICY ' + QUOTENAME(SCHEMA_NAME(p.schema_id)) + '.' + QUOTENAME(p.name) "
                        + "+ STUFF((SELECT ',' + CHAR(10) + '    ADD ' + y.predicate_type_desc + ' PREDICATE ' "
                        + "+ y.predicate_definition + ' ON ' + QUOTENAME(OBJECT_SCHEMA_NAME(y.target_object_id)) "
                        + "+ '.' + QUOTENAME(OBJECT_NAME(y.target_object_id)) + ISNULL(' ' + y.operation_desc, '') "
                        + "FROM sys.security_predicates y WHERE y.object_id = p.object_id "
                        + "ORDER BY y.security_predicate_id FOR XML PATH(''), TYPE).value('.', 'nvarchar(max)'), 1, 1, '') "
                        + "+ CHAR(10) + '    WITH (STATE = ' + CASE WHEN p.is_enabled = 1 THEN 'ON' ELSE 'OFF' END "
                        + "+ ');' AS INVERSE_SCRIPT "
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
                change("rls.alter", RLS_EDIT, RLS_NOTE, true, null, (r, v) -> List.of(
                        "ALTER SECURITY POLICY " + policy(plugin, r) + " ALTER " + kind(r.get("KIND")) + " PREDICATE "
                                + function(plugin, v.get(0), r.get("SCHEMA_NAME")) + "("
                                + plugin.quoteIdentifier(v.get(1)) + ") ON " + target(plugin, r)
                                + operation(r.get("OPERATION")) + ";"), RLS_FUNCTION, RLS_COLUMN),
                change("rls.block", RLS_BLOCK, RLS_NOTE, true, null, (r, v) -> List.of(
                        "ALTER SECURITY POLICY " + policy(plugin, r) + " ADD BLOCK PREDICATE "
                                + function(plugin, v.get(0), r.get("SCHEMA_NAME")) + "("
                                + plugin.quoteIdentifier(v.get(1)) + ") ON " + target(plugin, r)
                                + operation(v.get(2)) + ";"), RLS_FUNCTION, RLS_COLUMN, RLS_OPERATION_OPT),
                query("rls.function", RLS_NEW_FUNCTION, false, (r, v) -> "CREATE FUNCTION dbo.fn_row_filter(@tenant int)\n"
                        + "RETURNS TABLE WITH SCHEMABINDING\nAS RETURN SELECT 1 AS allowed\n"
                        + "WHERE @tenant = CAST(SESSION_CONTEXT(N'tenant') AS int) OR IS_MEMBER('db_owner') = 1;"),
                query("rls.inverse", RLS_INVERSE, true, (r, v) -> r.get("INVERSE_SCRIPT")),
                change("rls.grant", RLS_GRANT, RLS_NOTE, true, null, (r, v) -> List.of(
                        "GRANT SELECT ON " + target(plugin, r) + " TO " + plugin.quoteIdentifier(v.get(0)) + ";"),
                        RLS_USER),
                change("rls.revoke", RLS_REVOKE, RLS_NOTE, true, null, (r, v) -> List.of(
                        "REVOKE SELECT ON " + target(plugin, r) + " FROM " + plugin.quoteIdentifier(v.get(0)) + ";"),
                        RLS_USER),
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

    private static String function(SqlServerPlugin plugin, String written, String schema) {
        String[] parts = written.split("\\.", 2);
        return parts.length == 2 ? name(plugin, parts[0], parts[1]) : name(plugin, schema, parts[0]);
    }

    private static String target(SqlServerPlugin plugin, Map<String, String> row) {
        return name(plugin, row.get("TABLE_SCHEMA"), row.get("TABLE_NAME"));
    }

    private static String kind(String described) {
        return "BLOCK".equalsIgnoreCase(described) ? "BLOCK" : "FILTER";
    }

    /** Solo le operazioni che il server conosce, o niente. */
    static String operation(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String o = text.trim().replace('_', ' ').toUpperCase(java.util.Locale.ROOT);
        if (!java.util.Set.of("AFTER INSERT", "AFTER UPDATE", "BEFORE UPDATE", "BEFORE DELETE").contains(o)) {
            throw new IllegalArgumentException(text);
        }
        return " " + o;
    }

    private static String name(SqlServerPlugin plugin, String schema, String object) {
        return plugin.quoteIdentifier(schema) + "." + plugin.quoteIdentifier(object);
    }

    private static String policy(SqlServerPlugin plugin, Map<String, String> row) {
        return name(plugin, row.get("SCHEMA_NAME"), row.get("POLICY_NAME"));
    }

    /** La funzione del predicato provata riga per riga con la colonna scelta. */
    static java.util.Optional<deer.client.db.admin.RuleProbe> probe(SqlServerPlugin plugin, String action,
            Map<String, String> row, List<String> v) {
        String table;
        String function;
        String column;
        switch (action) {
            case "rls.create" -> {
                table = name(plugin, v.get(0), v.get(4));
                String[] parts = v.get(2).split("\\.", 2);
                function = parts.length == 2 ? name(plugin, parts[0], parts[1]) : name(plugin, v.get(0), parts[0]);
                column = v.get(3);
            }
            case "rls.alter", "rls.block" -> {
                table = target(plugin, row);
                function = function(plugin, v.get(0), row.get("SCHEMA_NAME"));
                column = v.get(1);
            }
            default -> {
                return java.util.Optional.empty();
            }
        }
        String total = "SELECT COUNT_BIG(*) FROM " + table + " AS dc";
        String visible = total + " WHERE EXISTS (SELECT 1 FROM " + function + "(dc."
                + plugin.quoteIdentifier(column) + "))";
        return java.util.Optional.of(new deer.client.db.admin.RuleProbe(null, total, unused -> visible));
    }
}
