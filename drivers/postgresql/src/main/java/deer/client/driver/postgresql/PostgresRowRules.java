package deer.client.driver.postgresql;

import static deer.client.db.admin.ToolKit.change;
import static deer.client.db.admin.ToolKit.query;
import static deer.client.db.admin.ToolKit.view;
import static deer.client.db.admin.ToolText.*;

import deer.client.core.Explanation;
import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ToolArea;
import java.util.List;
import java.util.Map;

/** Row level security: tabelle protette, criteri, prova per un ruolo dentro una transazione annullata. */
final class PostgresRowRules {
    private PostgresRowRules() {}

    static ToolArea area() {
        return new ToolArea("rls", RLS.text(), List.of(
                view("rls.tables", RLS_TABLES, RLS_PG_HELP, "SELECT n.nspname AS \"SCHEMA_NAME\", "
                        + "c.relname AS \"TABLE_NAME\", c.relrowsecurity AS \"ENABLED\", "
                        + "c.relforcerowsecurity AS \"FORCED\", (SELECT count(*) FROM pg_policy p "
                        + "WHERE p.polrelid = c.oid) AS \"POLICIES\", pg_get_userbyid(c.relowner) AS \"OWNER\" "
                        + "FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace WHERE c.relkind IN ('r', 'p') "
                        + "AND n.nspname NOT IN ('pg_catalog', 'information_schema') ORDER BY 1, 2"),
                view("rls.policies", RLS_POLICIES, RLS_PG_HELP, "SELECT schemaname AS \"SCHEMA_NAME\", "
                        + "tablename AS \"TABLE_NAME\", policyname AS \"POLICY_NAME\", cmd AS \"OPERATION\", "
                        + "permissive AS \"PERMISSIVE\", array_to_string(roles, ',') AS \"ROLES\", qual AS \"PREDICATE\", with_check AS \"WITH_CHECK\" "
                        + "FROM pg_policies ORDER BY 1, 2, 3")));
    }

    static List<Explanation> warnings(List<Map<String, String>> rows) {
        long closed = rows.stream().filter(r -> blocksAll(r.get("ENABLED"), r.get("POLICIES"))).count();
        return closed == 0 ? List.of() : List.of(Explanation.of(RLS_BLOCKS_ALL, closed));
    }

    /** Con la protezione accesa e nessun criterio non si vede alcuna riga. */
    static boolean blocksAll(String enabled, String policies) {
        return enabled != null && (enabled.startsWith("t") || enabled.equals("1")) && "0".equals(policies);
    }

    static List<InstanceAction> actions(String viewId, PostgresPlugin plugin) {
        return switch (viewId) {
            case "rls.tables" -> List.of(
                    change("rls.on", OBJECT_ENABLE, RLS_NOTE, true, null, (r, v) -> List.of(
                            "ALTER TABLE " + table(plugin, r) + " ENABLE ROW LEVEL SECURITY")),
                    change("rls.off", OBJECT_DISABLE, RLS_NOTE, true, null, (r, v) -> List.of(
                            "ALTER TABLE " + table(plugin, r) + " DISABLE ROW LEVEL SECURITY")),
                    change("rls.create", RLS_CREATE, RLS_PG_CREATE_NOTE, true, null, (r, v) -> List.of(
                            create(plugin, r, v)), RLS_NAME, RLS_ROLE, RLS_CONDITION),
                    change("rls.grant", RLS_GRANT, RLS_NOTE, true, null, (r, v) -> List.of(
                            "GRANT SELECT ON " + table(plugin, r) + " TO " + plugin.quoteIdentifier(v.get(0))), RLS_ROLE),
                    change("rls.revoke", RLS_REVOKE, RLS_NOTE, true, null, (r, v) -> List.of(
                            "REVOKE SELECT ON " + table(plugin, r) + " FROM " + plugin.quoteIdentifier(v.get(0))),
                            RLS_ROLE),
                    query("rls.preview", RLS_PREVIEW, true, (r, v) -> "BEGIN;\n" + create(plugin, r, v) + ";\nALTER TABLE "
                            + table(plugin, r) + " ENABLE ROW LEVEL SECURITY;\nSET LOCAL ROLE "
                            + plugin.quoteIdentifier(v.get(1)) + ";\nSELECT * FROM " + table(plugin, r)
                            + " LIMIT 100;\nROLLBACK;", RLS_NAME, RLS_ROLE, RLS_CONDITION));
            case "rls.policies" -> List.of(
                    change("rls.alter", RLS_EDIT, RLS_NOTE, true, null, (r, v) -> List.of(
                            "ALTER POLICY " + plugin.quoteIdentifier(r.get("POLICY_NAME")) + " ON " + table(plugin, r)
                                    + " TO " + plugin.quoteIdentifier(v.get(0)) + " USING (" + v.get(1) + ")"),
                            RLS_ROLE, RLS_CONDITION),
                    query("rls.inverse", RLS_INVERSE, true, (r, v) -> inverse(plugin, r)),
                    change("rls.drop", OBJECT_DROP, RLS_NOTE, true, "POLICY_NAME", (r, v) -> List.of(
                            "DROP POLICY " + plugin.quoteIdentifier(r.get("POLICY_NAME")) + " ON " + table(plugin, r))));
            default -> List.of();
        };
    }

    /** La regola com'è ora, per rimetterla dopo una modifica o un'eliminazione. */
    private static String inverse(PostgresPlugin plugin, Map<String, String> row) {
        String roles = String.join(", ", java.util.Arrays.stream(row.get("ROLES").split(","))
                .map(x -> x.equals("public") ? "PUBLIC" : plugin.quoteIdentifier(x)).toList());
        String using = row.get("PREDICATE");
        String check = row.get("WITH_CHECK");
        return "DROP POLICY IF EXISTS " + plugin.quoteIdentifier(row.get("POLICY_NAME")) + " ON "
                + table(plugin, row) + ";\nCREATE POLICY " + plugin.quoteIdentifier(row.get("POLICY_NAME")) + " ON "
                + table(plugin, row) + " AS " + row.get("PERMISSIVE") + " FOR " + row.get("OPERATION") + " TO "
                + roles + (using == null || using.isEmpty() ? "" : " USING (" + using + ")")
                + (check == null || check.isEmpty() ? "" : " WITH CHECK (" + check + ")") + ";";
    }

    private static String create(PostgresPlugin plugin, Map<String, String> row, List<String> v) {
        return "CREATE POLICY " + plugin.quoteIdentifier(v.get(0)) + " ON " + table(plugin, row) + " TO "
                + plugin.quoteIdentifier(v.get(1)) + " USING (" + v.get(2) + ")";
    }

    private static String table(PostgresPlugin plugin, Map<String, String> row) {
        return plugin.quoteIdentifier(row.get("SCHEMA_NAME")) + "." + plugin.quoteIdentifier(row.get("TABLE_NAME"));
    }

    /** La condizione scritta si conta com'è; l'utente di sessione diventa il ruolo a cui la regola si applica. */
    static java.util.Optional<deer.client.db.admin.RuleProbe> probe(PostgresPlugin plugin, String action,
            Map<String, String> row, List<String> v) {
        if (!action.equals("rls.create") && !action.equals("rls.alter")) {
            return java.util.Optional.empty();
        }
        String role = action.equals("rls.create") ? v.get(1) : v.get(0);
        String condition = action.equals("rls.create") ? v.get(2) : v.get(1);
        if (!role.equalsIgnoreCase("public")) {
            condition = condition.replaceAll("(?i)\\b(current_user|session_user)\\b(?=(?:[^']*'[^']*')*[^']*$)",
                    java.util.regex.Matcher.quoteReplacement("'" + role.replace("'", "''") + "'"));
        }
        String total = "SELECT COUNT(*) FROM " + table(plugin, row);
        String visible = total + " WHERE (" + condition + "\n)";
        return java.util.Optional.of(new deer.client.db.admin.RuleProbe(null, total, unused -> visible));
    }
}
