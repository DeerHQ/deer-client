package deer.client.driver.sqlserver;

import static deer.client.db.admin.WorkText.*;

import deer.client.core.Explanation;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ServerPanel;
import deer.client.db.admin.ServerView;
import deer.client.db.admin.WorkText;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/** Resource Governor: pool, gruppi di carico e classificazione. */
final class SqlServerResources {
    static final String PREFIX = "ms.work.";

    private SqlServerResources() {}

    static ServerPanel panel() {
        return new ServerPanel("resources", RESOURCES.text(), List.of(
                view("pools", POOLS, "SELECT name, min_cpu_percent, max_cpu_percent, min_memory_percent, "
                        + "max_memory_percent FROM sys.resource_governor_resource_pools ORDER BY name"),
                view("groups", GROUPS, "SELECT g.name, p.name AS pool_name, g.importance, "
                        + "g.request_max_memory_grant_percent, g.max_dop, g.group_max_requests "
                        + "FROM sys.resource_governor_workload_groups g "
                        + "JOIN sys.resource_governor_resource_pools p ON p.pool_id = g.pool_id ORDER BY g.name"),
                view("usage", USAGE, "SELECT name, active_request_count, queued_request_count, "
                        + "total_cpu_usage_ms, total_queued_request_count "
                        + "FROM sys.dm_resource_governor_workload_groups ORDER BY name"),
                view("sessions", SESSIONS, "SELECT s.session_id, s.login_name, g.name AS workload_group "
                        + "FROM sys.dm_exec_sessions s JOIN sys.dm_resource_governor_workload_groups g "
                        + "ON g.group_id = s.group_id WHERE s.is_user_process = 1 ORDER BY 3, 2"),
                view("state", STATE, "SELECT is_enabled, OBJECT_SCHEMA_NAME(classifier_function_id, 1) "
                        + "AS classifier_schema, OBJECT_NAME(classifier_function_id, 1) AS classifier_function "
                        + "FROM sys.resource_governor_configuration"),
                view("classifiers", CLASSIFIERS, "SELECT s.name AS schema_name, o.name, o.modify_date "
                        + "FROM master.sys.sql_modules m JOIN master.sys.objects o ON o.object_id = m.object_id "
                        + "JOIN master.sys.schemas s ON s.schema_id = o.schema_id "
                        + "WHERE o.type = 'FN' AND m.is_schema_bound = 1 ORDER BY 1, 2")));
    }

    private static ServerView view(String id, WorkText title, String sql) {
        return new ServerView(PREFIX + id, title.text(), sql, PERMISSION.text());
    }

    static List<Explanation> warnings(String viewId, List<Map<String, String>> rows) {
        if (!viewId.equals(PREFIX + "pools")) {
            return List.of();
        }
        int reserved = Math.max(sum(rows, "MIN_CPU_PERCENT"), sum(rows, "MIN_MEMORY_PERCENT"));
        return reserved >= 100 ? List.of(STARVED.text()) : List.of();
    }

    private static int sum(List<Map<String, String>> rows, String column) {
        return rows.stream().mapToInt(r -> Integer.parseInt(r.getOrDefault(column, "0"))).sum();
    }

    static List<InstanceAction> actions(String viewId, SqlServerPlugin plugin) {
        List<InstanceAction> out = new ArrayList<>();
        InstanceAction.Field name = new InstanceAction.Field(NAME.text(), false);
        InstanceAction.Field names = new InstanceAction.Field(NAMES.text(), false);
        InstanceAction.Field limit = new InstanceAction.Field(LIMIT.text(), false);
        switch (viewId.substring(PREFIX.length())) {
            case "pools" -> {
                out.add(action("pool", NEW_POOL, false, List.of(name, limit), (r, v) -> apply(
                        "CREATE RESOURCE POOL " + plugin.quoteIdentifier(v.get(0))
                                + " WITH (MAX_CPU_PERCENT = " + number(v.get(1)) + ")")));
                out.add(action("limit", CHANGE_LIMIT, true, List.of(limit), (r, v) ->
                        apply(alter(plugin, r, number(v.get(0))))));
                out.add(new InstanceAction("work.undo", UNDO.text(), UNDO_NOTE.text(), true, List.of(), null, null,
                        (r, v) -> apply(alter(plugin, r, number(r.get("MAX_CPU_PERCENT")))), true));
                out.add(action("limits", BULK_LIMIT, false, List.of(names, limit), (r, v) -> apply(
                        names(v.get(0)).stream()
                                .map(n -> alter(plugin, Map.of("NAME", n), number(v.get(1))))
                                .collect(java.util.stream.Collectors.joining(";\n")))));
                out.add(action("dropPool", DELETE, true, List.of(), (r, v) ->
                        apply("DROP RESOURCE POOL " + plugin.quoteIdentifier(r.get("NAME")))));
                out.add(undo("undo.dropPool", RECREATE, (r, v) -> apply("CREATE RESOURCE POOL "
                        + plugin.quoteIdentifier(r.get("NAME")) + " WITH (MIN_CPU_PERCENT = "
                        + number(r.get("MIN_CPU_PERCENT")) + ", MAX_CPU_PERCENT = "
                        + number(r.get("MAX_CPU_PERCENT")) + ", MIN_MEMORY_PERCENT = "
                        + number(r.get("MIN_MEMORY_PERCENT")) + ", MAX_MEMORY_PERCENT = "
                        + number(r.get("MAX_MEMORY_PERCENT")) + ")")));
            }
            case "groups" -> {
                out.add(action("group", NEW_GROUP, false, List.of(name,
                        new InstanceAction.Field(PLAN.text(), false)), (r, v) -> apply("CREATE WORKLOAD GROUP "
                                + plugin.quoteIdentifier(v.get(0)) + " USING " + plugin.quoteIdentifier(v.get(1)))));
                out.add(action("dropGroup", DELETE, true, List.of(), (r, v) ->
                        apply("DROP WORKLOAD GROUP " + plugin.quoteIdentifier(r.get("NAME")))));
                out.add(undo("undo.dropGroup", RECREATE, (r, v) -> apply("CREATE WORKLOAD GROUP "
                        + plugin.quoteIdentifier(r.get("NAME")) + " WITH (IMPORTANCE = " + importance(r.get("IMPORTANCE"))
                        + ", REQUEST_MAX_MEMORY_GRANT_PERCENT = " + number(r.get("REQUEST_MAX_MEMORY_GRANT_PERCENT"))
                        + ", MAX_DOP = " + number(r.get("MAX_DOP")) + ", GROUP_MAX_REQUESTS = "
                        + number(r.get("GROUP_MAX_REQUESTS")) + ") USING "
                        + plugin.quoteIdentifier(r.get("POOL_NAME")))));
            }
            case "state" -> {
                out.add(action("disable", DISABLE, false, List.of(), (r, v) ->
                        List.of(AdminStatement.of("ALTER RESOURCE GOVERNOR DISABLE"))));
                out.add(action("classifier", NEW_CLASSIFIER, false, List.of(name,
                        new InstanceAction.Field(USER.text(), false), new InstanceAction.Field(GROUPS.text(), false)),
                        (r, v) -> List.of(AdminStatement.of(create(plugin, v.get(0), v.get(1), v.get(2))))));
                out.add(undo("undo.classifier", UNDO, (r, v) -> apply(
                        "ALTER RESOURCE GOVERNOR WITH (CLASSIFIER_FUNCTION = " + (r.get("CLASSIFIER_FUNCTION") == null
                                ? "NULL" : plugin.quoteIdentifier(r.get("CLASSIFIER_SCHEMA")) + "."
                                        + plugin.quoteIdentifier(r.get("CLASSIFIER_FUNCTION"))) + ")")));
            }
            case "classifiers" -> {
                // La prova chiama la funzione al posto del login: non attiva niente.
                out.add(new InstanceAction("work.try", TRY_USER.text(), TRY_NOTE.text(), true,
                        List.of(new InstanceAction.Field(USER.text(), false)), null, null,
                        (r, v) -> List.of(AdminStatement.of("USE master;\nEXECUTE AS LOGIN = "
                                + plugin.stringLiteral(v.get(0)) + ";\nSELECT " + function(plugin, r)
                                + "() AS workload_group;\nREVERT;")), true));
                out.add(action("use", ACTIVATE_CLASSIFIER, true, List.of(), (r, v) ->
                        apply(activation(plugin, r))));
            }
            default -> { }
        }
        return out;
    }

    private static InstanceAction undo(String id, WorkText label,
            BiFunction<Map<String, String>, List<String>, List<AdminStatement>> statements) {
        return new InstanceAction("work." + id, label.text(), UNDO_NOTE.text(), true, List.of(), null, null,
                statements, true);
    }

    private static String function(SqlServerPlugin plugin, Map<String, String> r) {
        return plugin.quoteIdentifier(r.get("SCHEMA_NAME")) + "." + plugin.quoteIdentifier(r.get("NAME"));
    }

    /** La funzione si crea in master, dove il governor la cerca. */
    private static String create(SqlServerPlugin plugin, String name, String login, String group) {
        String body = "CREATE FUNCTION dbo." + plugin.quoteIdentifier(name)
                + "() RETURNS sysname WITH SCHEMABINDING AS BEGIN RETURN CASE WHEN SUSER_SNAME() = "
                + plugin.stringLiteral(login) + " THEN " + plugin.stringLiteral(group) + " ELSE N'default' END; END";
        return "EXEC master.sys.sp_executesql " + plugin.stringLiteral(body);
    }

    /** Si attiva solo se la funzione gira e restituisce un gruppo che esiste. */
    static String activation(SqlServerPlugin plugin, Map<String, String> r) {
        String f = "master." + function(plugin, r);
        return "DECLARE @g sysname = " + f + "();\n"
                + "IF NOT EXISTS (SELECT 1 FROM sys.resource_governor_workload_groups WHERE name = @g)\n"
                + "    THROW 50000, 'classifier: unknown workload group', 1;\n"
                + "ALTER RESOURCE GOVERNOR WITH (CLASSIFIER_FUNCTION = " + function(plugin, r) + ")";
    }

    private static String importance(String value) {
        String v = value == null ? "" : value.toUpperCase(java.util.Locale.ROOT);
        return v.equals("LOW") || v.equals("HIGH") ? v : "MEDIUM";
    }

    private static InstanceAction action(String id, WorkText label, boolean row, List<InstanceAction.Field> fields,
            BiFunction<Map<String, String>, List<String>, List<AdminStatement>> statements) {
        return new InstanceAction("work." + id, label.text(), GOVERNOR_NOTE.text(), row, fields, null, null,
                statements);
    }

    private static String alter(SqlServerPlugin plugin, Map<String, String> r, String limit) {
        return "ALTER RESOURCE POOL " + plugin.quoteIdentifier(r.get("NAME")) + " WITH (MAX_CPU_PERCENT = " + limit
                + ")";
    }

    private static List<String> names(String text) {
        return java.util.Arrays.stream(text.split(",")).map(String::strip).filter(n -> !n.isEmpty()).toList();
    }

    private static String number(String text) {
        return String.valueOf(Integer.parseInt(text.strip()));
    }

    private static List<AdminStatement> apply(String sql) {
        return List.of(AdminStatement.of(sql), AdminStatement.of("ALTER RESOURCE GOVERNOR RECONFIGURE"));
    }
}
