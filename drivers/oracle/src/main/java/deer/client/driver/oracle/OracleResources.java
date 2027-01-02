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
        if (!viewId.equals(PREFIX + "directives")) {
            return List.of();
        }
        boolean starved = rows.stream().anyMatch(r -> "0".equals(r.get("UTILIZATION_LIMIT"))
                || "OTHER_GROUPS".equals(r.get("GROUP_OR_SUBPLAN")) && "0".equals(r.get("MGMT_P1")));
        // Se gli altri gruppi si prendono tutto il primo livello, a OTHER_GROUPS non resta niente.
        Map<String, Integer> first = new java.util.HashMap<>();
        rows.stream().filter(r -> !"OTHER_GROUPS".equals(r.get("GROUP_OR_SUBPLAN")))
                .forEach(r -> first.merge(r.getOrDefault("PLAN", ""), share(r.get("MGMT_P1")), Integer::sum));
        return starved || first.values().stream().anyMatch(v -> v >= 100) ? List.of(STARVED.text()) : List.of();
    }

    private static int share(String value) {
        return value == null || value.isBlank() ? 0 : (int) Double.parseDouble(value);
    }

    static List<InstanceAction> actions(String viewId, OraclePlugin plugin) {
        List<InstanceAction> out = new ArrayList<>();
        switch (viewId.substring(PREFIX.length())) {
            case "plans" -> {
                out.add(action("activate", ACTIVATE, EDITION_NOTE, true, List.of(), (r, v) -> one(
                        "ALTER SYSTEM SET resource_manager_plan = " + plugin.stringLiteral(r.get("PLAN")))));
                out.add(undo("undo.plan", (r, v) -> one("ALTER SYSTEM SET resource_manager_plan = "
                        + plugin.stringLiteral(r.get("ACTIVE_PLAN") == null ? "" : r.get("ACTIVE_PLAN")))));
                out.add(action("plan", NEW_PLAN, EDITION_NOTE, false, List.of(NAME_FIELD, LIMIT_FIELD), (r, v) ->
                        pending("DBMS_RESOURCE_MANAGER.CREATE_PLAN(plan => " + plugin.stringLiteral(v.get(0))
                                + ", comment => '');\n  " + directive(plugin, v.get(0), "OTHER_GROUPS", v.get(1)))));
                // Un piano appena creato si elimina con le sue direttive.
                out.add(undo("undo.newplan", (r, v) -> pending("DBMS_RESOURCE_MANAGER.DELETE_PLAN(plan => "
                        + plugin.stringLiteral(r.get("PLAN")) + ");"), DROP_PLAN));
            }
            case "directives" -> {
                out.add(action("limit", CHANGE_LIMIT, EDITION_NOTE, true, List.of(LIMIT_FIELD), (r, v) ->
                        pending(update(plugin, r, number(v.get(0))))));
                out.add(undo("undo.limit", (r, v) -> pending(update(plugin, r,
                        r.get("UTILIZATION_LIMIT") == null ? "-1" : r.get("UTILIZATION_LIMIT")))));
                out.add(action("limits", BULK_LIMIT, EDITION_NOTE, false, List.of(PLAN_FIELD, NAMES_FIELD,
                        LIMIT_FIELD), (r, v) -> pending(names(v.get(1)).stream()
                                .map(g -> update(plugin, Map.of("PLAN", v.get(0), "GROUP_OR_SUBPLAN", g),
                                        number(v.get(2))))
                                .collect(java.util.stream.Collectors.joining("\n  ")))));
            }
            case "groups" -> {
                out.add(action("group", NEW_GROUP, EDITION_NOTE, false,
                        List.of(NAME_FIELD, PLAN_FIELD, LIMIT_FIELD), (r, v) -> pending(
                                "DBMS_RESOURCE_MANAGER.CREATE_CONSUMER_GROUP(consumer_group => "
                                        + plugin.stringLiteral(v.get(0)) + ", comment => '');\n  "
                                        + directive(plugin, v.get(1), v.get(0), v.get(2)))));
                out.add(undo("undo.group", (r, v) -> pending(
                        "DBMS_RESOURCE_MANAGER.DELETE_CONSUMER_GROUP(consumer_group => "
                                + plugin.stringLiteral(r.get("CONSUMER_GROUP")) + ");"), DROP_GROUP));
            }
            case "mappings" -> {
                out.add(action("map", ASSIGN_USER, MAPPING_NOTE, false,
                        List.of(USER_FIELD, NAME_FIELD), (r, v) -> pending(mapping(plugin,
                                "DBMS_RESOURCE_MANAGER.ORACLE_USER", v.get(0), v.get(1)))));
                out.add(action("maps", BULK_ASSIGN, MAPPING_NOTE, false, List.of(NAMES_FIELD, NAME_FIELD),
                        (r, v) -> pending(names(v.get(0)).stream()
                                .map(u -> mapping(plugin, "DBMS_RESOURCE_MANAGER.ORACLE_USER", u, v.get(1)))
                                .collect(java.util.stream.Collectors.joining("\n  ")))));
                out.add(action("unmap", DROP_MAPPING, MAPPING_NOTE, true, List.of(), (r, v) ->
                        pending(mapping(plugin, plugin.stringLiteral(r.get("ATTRIBUTE")), r.get("VALUE"), null))));
                out.add(undo("undo.map", (r, v) -> pending(mapping(plugin,
                        plugin.stringLiteral(r.get("ATTRIBUTE")), r.get("VALUE"), r.get("CONSUMER_GROUP")))));
                // Dove finirebbe l'utente: solo lettura, nulla si attiva.
                out.add(new InstanceAction("work.try", TRY_USER.text(), TRY_NOTE.text(), false,
                        List.of(USER_FIELD), null, null, (r, v) -> one(
                                "SELECT u.username, NVL((SELECT MAX(m.consumer_group) FROM dba_rsrc_group_mappings m "
                                        + "WHERE m.attribute = 'ORACLE_USER' AND m.value = u.username), "
                                        + "u.initial_rsrc_consumer_group) AS consumer_group FROM dba_users u "
                                        + "WHERE u.username = UPPER(" + plugin.stringLiteral(v.get(0)) + ")"), true));
            }
            case "services" -> {
                out.add(action("create", NEW_SERVICE, SERVICE_NOTE, false, List.of(NAME_FIELD), (r, v) ->
                        block("DBMS_SERVICE.CREATE_SERVICE(" + plugin.stringLiteral(v.get(0)) + ", "
                                + plugin.stringLiteral(v.get(0)) + ");")));
                out.add(service("start", START, "START_SERVICE", plugin));
                out.add(service("stop", STOP, "STOP_SERVICE", plugin));
                out.add(service("delete", DELETE, "DELETE_SERVICE", plugin));
                out.add(undo("undo.service", (r, v) -> block("DBMS_SERVICE.CREATE_SERVICE("
                        + plugin.stringLiteral(r.get("NAME")) + ", " + plugin.stringLiteral(
                                r.get("NETWORK_NAME") == null ? r.get("NAME") : r.get("NETWORK_NAME"))
                        + ");\n  DBMS_SERVICE.START_SERVICE(" + plugin.stringLiteral(r.get("NAME")) + ");"),
                        RECREATE_SERVICE));
            }
            default -> { }
        }
        return out;
    }

    private static final InstanceAction.Field NAME_FIELD = new InstanceAction.Field(NAME.text(), false);
    private static final InstanceAction.Field PLAN_FIELD = new InstanceAction.Field(PLAN.text(), false);
    private static final InstanceAction.Field USER_FIELD = new InstanceAction.Field(USER.text(), false);
    private static final InstanceAction.Field NAMES_FIELD = new InstanceAction.Field(NAMES.text(), false);
    private static final InstanceAction.Field LIMIT_FIELD = new InstanceAction.Field(LIMIT.text(), false);

    private static InstanceAction action(String id, WorkText label, WorkText note, boolean row,
            List<InstanceAction.Field> fields,
            BiFunction<Map<String, String>, List<String>, List<AdminStatement>> statements) {
        return new InstanceAction("work." + id, label.text(), note.text(), row, fields, null, null, statements);
    }

    private static InstanceAction undo(String id,
            BiFunction<Map<String, String>, List<String>, List<AdminStatement>> statements) {
        return undo(id, statements, UNDO);
    }

    private static InstanceAction undo(String id,
            BiFunction<Map<String, String>, List<String>, List<AdminStatement>> statements, WorkText label) {
        return new InstanceAction("work." + id, label.text(), UNDO_NOTE.text(), true, List.of(), null, null,
                statements, true);
    }

    private static String directive(OraclePlugin plugin, String plan, String group, String limit) {
        return "DBMS_RESOURCE_MANAGER.CREATE_PLAN_DIRECTIVE(plan => " + plugin.stringLiteral(plan)
                + ", group_or_subplan => " + plugin.stringLiteral(group) + ", comment => '', utilization_limit => "
                + number(limit) + ");";
    }

    private static String mapping(OraclePlugin plugin, String attribute, String value, String group) {
        return "DBMS_RESOURCE_MANAGER.SET_CONSUMER_GROUP_MAPPING(" + attribute + ", "
                + plugin.stringLiteral(value) + ", " + (group == null ? "NULL" : plugin.stringLiteral(group)) + ");";
    }

    /** I nomi separati da virgole di una modifica in blocco. */
    static List<String> names(String text) {
        return java.util.Arrays.stream(text.split(",")).map(String::strip).filter(n -> !n.isEmpty()).toList();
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
