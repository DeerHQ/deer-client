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
                        + "FROM sys.resource_governor_configuration")));
    }

    private static ServerView view(String id, WorkText title, String sql) {
        return new ServerView(PREFIX + id, title.text(), sql, PERMISSION.text());
    }

    static List<Explanation> warnings(String viewId, List<Map<String, String>> rows) {
        if (!viewId.equals(PREFIX + "pools")) {
            return List.of();
        }
        int reserved = rows.stream().mapToInt(r -> Integer.parseInt(r.getOrDefault("MIN_CPU_PERCENT", "0"))).sum();
        return reserved >= 100 ? List.of(STARVED.text()) : List.of();
    }

    static List<InstanceAction> actions(String viewId, SqlServerPlugin plugin) {
        List<InstanceAction> out = new ArrayList<>();
        InstanceAction.Field name = new InstanceAction.Field(NAME.text(), false);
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
            }
            case "groups" -> out.add(action("group", NEW_GROUP, false, List.of(name,
                    new InstanceAction.Field(PLAN.text(), false)), (r, v) -> apply("CREATE WORKLOAD GROUP "
                            + plugin.quoteIdentifier(v.get(0)) + " USING " + plugin.quoteIdentifier(v.get(1)))));
            case "state" -> out.add(action("disable", DISABLE, false, List.of(), (r, v) ->
                    List.of(AdminStatement.of("ALTER RESOURCE GOVERNOR DISABLE"))));
            default -> { }
        }
        return out;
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

    private static String number(String text) {
        return String.valueOf(Integer.parseInt(text.strip()));
    }

    private static List<AdminStatement> apply(String sql) {
        return List.of(AdminStatement.of(sql), AdminStatement.of("ALTER RESOURCE GOVERNOR RECONFIGURE"));
    }
}
