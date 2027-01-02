package deer.client.driver.oracle;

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

/** Gestore delle risorse e servizi: piani, gruppi, regole di assegnazione. */
final class OracleResources {
    static final String PREFIX = "ora.work.";

    private OracleResources() {}

    static ServerPanel panel() {
        return new ServerPanel("resources", RESOURCES.text(), List.of(
                view("plans", PLANS, "SELECT plan, status, comments, "
                        + "(SELECT value FROM v$parameter WHERE name = 'resource_manager_plan') AS active_plan "
                        + "FROM dba_rsrc_plans ORDER BY 1"),
                view("directives", LIMITS, "SELECT plan, group_or_subplan, mgmt_p1, utilization_limit, "
                        + "parallel_degree_limit_p1, status FROM dba_rsrc_plan_directives ORDER BY 1, 2"),
                view("groups", GROUPS, "SELECT consumer_group, comments, status FROM dba_rsrc_consumer_groups "
                        + "ORDER BY 1"),
                view("mappings", ASSIGNMENTS, "SELECT attribute, value, consumer_group, status "
                        + "FROM dba_rsrc_group_mappings ORDER BY 1, 2"),
                view("usage", USAGE, "SELECT name, active_sessions, execution_waiters, consumed_cpu_time, "
                        + "cpu_wait_time FROM v$rsrc_consumer_group ORDER BY 1"),
                view("sessions", SESSIONS, "SELECT sid, serial# AS serial, username, resource_consumer_group, "
                        + "service_name FROM v$session WHERE type = 'USER' ORDER BY 4, 3"),
                view("windows", WINDOWS, "SELECT window_name, resource_plan, repeat_interval, enabled "
                        + "FROM dba_scheduler_windows ORDER BY 1"),
                view("services", SERVICES, "SELECT s.name, s.network_name, "
                        + "(SELECT LISTAGG(a.inst_id, ', ') WITHIN GROUP (ORDER BY a.inst_id) "
                        + "FROM gv$active_services a WHERE a.name = s.name) AS active_instances "
                        + "FROM dba_services s ORDER BY 1")));
    }

    private static ServerView view(String id, WorkText title, String sql) {
        return new ServerView(PREFIX + id, title.text(), sql, PERMISSION.text());
    }

    static List<Explanation> warnings(String viewId, List<Map<String, String>> rows) {
        boolean starved = viewId.equals(PREFIX + "directives") && rows.stream().anyMatch(r ->
                "OTHER_GROUPS".equals(r.get("GROUP_OR_SUBPLAN"))
                        && ("0".equals(r.get("UTILIZATION_LIMIT")) || "0".equals(r.get("MGMT_P1"))));
        return starved ? List.of(STARVED.text()) : List.of();
    }

    static List<InstanceAction> actions(String viewId, OraclePlugin plugin) {
        List<InstanceAction> out = new ArrayList<>();
        switch (viewId.substring(PREFIX.length())) {
            case "plans" -> {
                out.add(action("activate", ACTIVATE, EDITION_NOTE, true, List.of(), (r, v) -> one(
                        "ALTER SYSTEM SET resource_manager_plan = " + plugin.stringLiteral(r.get("PLAN")))));
                out.add(undo("undo.plan", (r, v) -> one("ALTER SYSTEM SET resource_manager_plan = "
                        + plugin.stringLiteral(r.get("ACTIVE_PLAN") == null ? "" : r.get("ACTIVE_PLAN")))));
            }
            case "directives" -> {
                out.add(action("limit", CHANGE_LIMIT, EDITION_NOTE, true, List.of(LIMIT_FIELD), (r, v) ->
                        pending(update(plugin, r, number(v.get(0))))));
                out.add(undo("undo.limit", (r, v) -> pending(update(plugin, r,
                        r.get("UTILIZATION_LIMIT") == null ? "-1" : r.get("UTILIZATION_LIMIT")))));
            }
            case "groups" -> out.add(action("group", NEW_GROUP, EDITION_NOTE, false,
                    List.of(NAME_FIELD, PLAN_FIELD, LIMIT_FIELD), (r, v) -> pending(
                            "DBMS_RESOURCE_MANAGER.CREATE_CONSUMER_GROUP(consumer_group => "
                                    + plugin.stringLiteral(v.get(0)) + ", comment => '');\n"
                                    + "  DBMS_RESOURCE_MANAGER.CREATE_PLAN_DIRECTIVE(plan => "
                                    + plugin.stringLiteral(v.get(1)) + ", group_or_subplan => "
                                    + plugin.stringLiteral(v.get(0)) + ", comment => '', utilization_limit => "
                                    + number(v.get(2)) + ");")));
            case "mappings" -> out.add(action("map", ASSIGN_USER, MAPPING_NOTE, false,
                    List.of(USER_FIELD, NAME_FIELD), (r, v) -> pending(
                            "DBMS_RESOURCE_MANAGER.SET_CONSUMER_GROUP_MAPPING(DBMS_RESOURCE_MANAGER.ORACLE_USER, "
                                    + plugin.stringLiteral(v.get(0)) + ", " + plugin.stringLiteral(v.get(1)) + ");")));
            case "services" -> {
                out.add(action("create", NEW_SERVICE, SERVICE_NOTE, false, List.of(NAME_FIELD), (r, v) ->
                        block("DBMS_SERVICE.CREATE_SERVICE(" + plugin.stringLiteral(v.get(0)) + ", "
                                + plugin.stringLiteral(v.get(0)) + ");")));
                out.add(service("start", START, "START_SERVICE", plugin));
                out.add(service("stop", STOP, "STOP_SERVICE", plugin));
                out.add(service("delete", DELETE, "DELETE_SERVICE", plugin));
            }
            default -> { }
        }
        return out;
    }

    private static final InstanceAction.Field NAME_FIELD = new InstanceAction.Field(NAME.text(), false);
    private static final InstanceAction.Field PLAN_FIELD = new InstanceAction.Field(PLAN.text(), false);
    private static final InstanceAction.Field USER_FIELD = new InstanceAction.Field(USER.text(), false);
    private static final InstanceAction.Field LIMIT_FIELD = new InstanceAction.Field(LIMIT.text(), false);

    private static InstanceAction action(String id, WorkText label, WorkText note, boolean row,
            List<InstanceAction.Field> fields,
            BiFunction<Map<String, String>, List<String>, List<AdminStatement>> statements) {
        return new InstanceAction("work." + id, label.text(), note.text(), row, fields, null, null, statements);
    }

    private static InstanceAction undo(String id,
            BiFunction<Map<String, String>, List<String>, List<AdminStatement>> statements) {
        return new InstanceAction("work." + id, UNDO.text(), UNDO_NOTE.text(), true, List.of(), null, null,
                statements, true);
    }

    private static InstanceAction service(String id, WorkText label, String procedure, OraclePlugin plugin) {
        return action(id, label, SERVICE_NOTE, true, List.of(), (r, v) ->
                block("DBMS_SERVICE." + procedure + "(" + plugin.stringLiteral(r.get("NAME")) + ");"));
    }

    private static String update(OraclePlugin plugin, Map<String, String> r, String limit) {
        return "DBMS_RESOURCE_MANAGER.UPDATE_PLAN_DIRECTIVE(plan => " + plugin.stringLiteral(r.get("PLAN"))
                + ", group_or_subplan => " + plugin.stringLiteral(r.get("GROUP_OR_SUBPLAN"))
                + ", new_utilization_limit => " + limit + ");";
    }

    /** Una percentuale: nel testo entra solo un numero. */
    static String number(String text) {
        return String.valueOf(Integer.parseInt(text.strip()));
    }

    private static List<AdminStatement> one(String sql) {
        return List.of(AdminStatement.of(sql));
    }

    private static List<AdminStatement> block(String body) {
        return one("BEGIN\n  " + body + "\nEND;");
    }

    static List<AdminStatement> pending(String body) {
        return block("DBMS_RESOURCE_MANAGER.CLEAR_PENDING_AREA;\n  DBMS_RESOURCE_MANAGER.CREATE_PENDING_AREA;\n  "
                + body + "\n  DBMS_RESOURCE_MANAGER.VALIDATE_PENDING_AREA;\n"
                + "  DBMS_RESOURCE_MANAGER.SUBMIT_PENDING_AREA;");
    }
}
