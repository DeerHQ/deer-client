package deer.client.driver.sqlserver;

import static deer.client.db.admin.ToolKit.change;
import static deer.client.db.admin.ToolKit.query;
import static deer.client.db.admin.ToolKit.view;
import static deer.client.db.admin.ToolText.*;

import deer.client.core.Explanation;
import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ToolArea;
import java.util.List;
import java.util.Map;

/** Service Broker: code, servizi, tipi, contratti, route e messaggi in attesa di trasmissione. */
final class SqlServerQueues {
    private SqlServerQueues() {}

    static ToolArea area() {
        return new ToolArea("sb", QUEUES.text(), List.of(
                view("sb.queues", QUEUE_LIST, SB_HELP, "SELECT SCHEMA_NAME(q.schema_id) AS SCHEMA_NAME, "
                        + "q.name AS QUEUE_NAME, (SELECT SUM(p.rows) FROM sys.internal_tables i "
                        + "JOIN sys.partitions p ON p.object_id = i.object_id AND p.index_id IN (0, 1) "
                        + "WHERE i.parent_object_id = q.object_id) AS MESSAGES, "
                        + "CAST(q.is_receive_enabled AS int) AS RECEIVE, CAST(q.is_enqueue_enabled AS int) AS ENQUEUE, "
                        + "CAST(q.is_retention_enabled AS int) AS RETENTION, "
                        + "CAST(q.is_activation_enabled AS int) AS ACTIVATION, q.activation_procedure AS PROCEDURE_NAME, "
                        + "q.max_readers AS MAX_READERS FROM sys.service_queues q WHERE q.is_ms_shipped = 0 "
                        + "ORDER BY 1, 2"),
                view("sb.transmission", QUEUE_BLOCKED, SB_HELP, "SELECT TOP 500 conversation_handle AS HANDLE, "
                        + "from_service_name AS FROM_SERVICE, to_service_name AS TO_SERVICE, "
                        + "message_type_name AS MESSAGE_TYPE, enqueue_time AS SENT, "
                        + "DATEDIFF(minute, enqueue_time, GETUTCDATE()) AS AGE_MINUTES, "
                        + "transmission_status AS REASON FROM sys.transmission_queue ORDER BY enqueue_time"),
                view("sb.services", QUEUE_SERVICES, SB_HELP, "SELECT s.name AS SERVICE_NAME, q.name AS QUEUE_NAME, "
                        + "c.name AS CONTRACT FROM sys.services s JOIN sys.service_queues q "
                        + "ON q.object_id = s.service_queue_id LEFT JOIN sys.service_contract_usages u "
                        + "ON u.service_id = s.service_id LEFT JOIN sys.service_contracts c "
                        + "ON c.service_contract_id = u.service_contract_id ORDER BY 1, 3"),
                view("sb.contracts", QUEUE_CONTRACTS, SB_HELP, "SELECT c.name AS CONTRACT, t.name AS MESSAGE_TYPE, "
                        + "CASE WHEN u.is_sent_by_initiator = 1 AND u.is_sent_by_target = 1 THEN 'ANY' "
                        + "WHEN u.is_sent_by_initiator = 1 THEN 'INITIATOR' ELSE 'TARGET' END AS SENT_BY, "
                        + "t.validation_desc AS VALIDATION FROM sys.service_contracts c "
                        + "JOIN sys.service_contract_message_usages u ON u.service_contract_id = c.service_contract_id "
                        + "JOIN sys.service_message_types t ON t.message_type_id = u.message_type_id ORDER BY 1, 2"),
                view("sb.routes", QUEUE_ROUTES, SB_HELP, "SELECT name AS ROUTE_NAME, remote_service_name AS SERVICE, "
                        + "broker_instance AS BROKER_INSTANCE, address AS ADDRESS, lifetime AS LIFETIME "
                        + "FROM sys.routes ORDER BY 1"),
                view("sb.priorities", QUEUE_PRIORITIES, SB_HELP, "SELECT name AS PRIORITY_NAME, priority AS LEVEL "
                        + "FROM sys.conversation_priorities ORDER BY 1"),
                view("sb.permissions", QUEUE_PERMISSIONS, SB_HELP, "SELECT SCHEMA_NAME(q.schema_id) AS "
                        + "SCHEMA_NAME, q.name AS QUEUE_NAME, USER_NAME(p.grantee_principal_id) AS PRINCIPAL_NAME, "
                        + "p.permission_name AS PERMISSION_NAME, p.state_desc AS STATE "
                        + "FROM sys.database_permissions p JOIN sys.service_queues q ON q.object_id = p.major_id "
                        + "WHERE p.class = 1 ORDER BY 1, 2, 3")));
    }

    static List<Explanation> warnings(String viewId, List<Map<String, String>> rows) {
        return viewId.equals("sb.transmission") && !rows.isEmpty()
                ? List.of(Explanation.of(QUEUE_STUCK, rows.size())) : List.of();
    }

    static List<InstanceAction> actions(String viewId, SqlServerPlugin plugin) {
        return switch (viewId) {
            case "sb.permissions" -> List.of(change("sb.revoke", QUEUE_REVOKE, QUEUE_GRANT_NOTE, true, null,
                    (r, v) -> List.of("REVOKE " + permission(r.get("PERMISSION_NAME")) + " ON " + queue(plugin, r)
                            + " FROM " + plugin.quoteIdentifier(r.get("PRINCIPAL_NAME")) + ";")));
            case "sb.priorities" -> List.of(
                    change("sb.addpriority", QUEUE_ADD_PRIORITY, QUEUE_OBJECT_NOTE, false, null, (r, v) -> List.of(
                            "CREATE BROKER PRIORITY " + plugin.quoteIdentifier(v.get(0))
                                    + " FOR CONVERSATION SET (CONTRACT_NAME = " + plugin.quoteIdentifier(v.get(1))
                                    + ", PRIORITY_LEVEL = " + SqlServerAvailability.number(v.get(2)) + ");"),
                            NAME, CONTRACT, PRIORITY_LEVEL),
                    change("sb.droppriority", QUEUE_DROP, QUEUE_OBJECT_NOTE, true, "PRIORITY_NAME",
                            (r, v) -> List.of("DROP BROKER PRIORITY "
                                    + plugin.quoteIdentifier(r.get("PRIORITY_NAME")) + ";")),
                    query("sb.priorityscript", QUEUE_SCRIPT, true, (r, v) -> "SELECT 'CREATE BROKER PRIORITY ' + "
                            + "QUOTENAME(p.name) + ' FOR CONVERSATION SET (CONTRACT_NAME = ' + "
                            + "ISNULL(QUOTENAME(c.name), 'ANY') + ', PRIORITY_LEVEL = ' + "
                            + "CAST(p.priority AS varchar(3)) + ');' AS script FROM sys.conversation_priorities p "
                            + "LEFT JOIN sys.service_contracts c ON c.service_contract_id = p.service_contract_id "
                            + "WHERE p.name = " + n(r.get("PRIORITY_NAME")) + ";"));
            case "sb.queues" -> List.of(
                    change("sb.grant", QUEUE_GRANT, QUEUE_GRANT_NOTE, true, null, (r, v) -> List.of(
                            "GRANT " + permission(v.get(0)) + " ON " + queue(plugin, r) + " TO "
                                    + plugin.quoteIdentifier(v.get(1)) + ";"), SB_PERMISSION, PRINCIPAL),
                    change("sb.activate", QUEUE_ACTIVATE, QUEUE_ACTIVATION_NOTE, true, null, (r, v) -> List.of(
                            "ALTER QUEUE " + queue(plugin, r) + " WITH ACTIVATION (STATUS = ON, PROCEDURE_NAME = "
                                    + qualified(plugin, v.get(0)) + ", MAX_QUEUE_READERS = "
                                    + SqlServerAvailability.number(v.get(1)) + ", EXECUTE AS OWNER);"),
                            PROCEDURE_FIELD, MAX_READERS),
                    change("sb.deactivate", QUEUE_DEACTIVATE, QUEUE_ACTIVATION_NOTE, true, null, (r, v) -> List.of(
                            "ALTER QUEUE " + queue(plugin, r) + " WITH ACTIVATION (DROP);")),
                    change("sb.create", QUEUE_CREATE, QUEUE_CREATE_NOTE, false, null, (r, v) -> List.of(
                            "CREATE QUEUE " + plugin.quoteIdentifier(v.get(0)) + "." + plugin.quoteIdentifier(v.get(1))
                                    + ";",
                            "CREATE SERVICE " + plugin.quoteIdentifier(v.get(2)) + " ON QUEUE "
                                    + plugin.quoteIdentifier(v.get(0)) + "." + plugin.quoteIdentifier(v.get(1))
                                    + " ([DEFAULT]);"), SCHEMA, QUEUE, SERVICE),
                    change("sb.on", QUEUE_START, QUEUE_STATUS_NOTE, true, null, (r, v) -> List.of(
                            "ALTER QUEUE " + queue(plugin, r) + " WITH STATUS = ON;")),
                    change("sb.off", QUEUE_STOP, QUEUE_STATUS_NOTE, true, null, (r, v) -> List.of(
                            "ALTER QUEUE " + queue(plugin, r) + " WITH STATUS = OFF;")),
                    change("sb.drop", QUEUE_DROP, QUEUE_DROP_NOTE, true, "QUEUE_NAME", (r, v) -> List.of(
                            "DROP QUEUE " + queue(plugin, r) + ";"))
                            .showing(r -> "SELECT message_type_name, status, message_enqueue_time FROM "
                                    + queue(plugin, r) + " WITH (NOLOCK);"),
                    query("sb.read", QUEUE_READ, true, (r, v) -> "SELECT TOP 200 message_enqueue_time, status, "
                            + "priority, service_name, message_type_name, CAST(message_body AS nvarchar(max)) "
                            + "AS body, conversation_handle FROM " + queue(plugin, r) + " WITH (NOLOCK);"),
                    query("sb.script", QUEUE_SCRIPT, true, (r, v) -> "CREATE QUEUE " + queue(plugin, r)
                            + " WITH STATUS = " + onOff(r.get("RECEIVE")) + ", RETENTION = "
                            + onOff(r.get("RETENTION"))
                            + (r.getOrDefault("PROCEDURE_NAME", "").isBlank() ? "" : ",\n    ACTIVATION (STATUS = "
                                    + onOff(r.get("ACTIVATION")) + ", PROCEDURE_NAME = " + r.get("PROCEDURE_NAME")
                                    + ", MAX_QUEUE_READERS = " + r.get("MAX_READERS") + ", EXECUTE AS OWNER)") + ";"),
                    change("sb.send", QUEUE_SEND, QUEUE_SEND_NOTE, false, null, (r, v) -> List.of(
                            "DECLARE @h uniqueidentifier;\nBEGIN DIALOG CONVERSATION @h FROM SERVICE "
                                    + plugin.quoteIdentifier(v.get(0)) + " TO SERVICE " + n(v.get(1))
                                    + " WITH ENCRYPTION = OFF;\nSEND ON CONVERSATION @h (" + n(v.get(2)) + ");"),
                            FROM_SERVICE, TO_SERVICE, BODY));
            case "sb.transmission" -> List.of(change("sb.clean", QUEUE_REMOVE, QUEUE_REMOVE_NOTE, true, "TO_SERVICE",
                    (r, v) -> List.of("END CONVERSATION " + n(r.get("HANDLE")) + " WITH CLEANUP;")));
            case "sb.contracts" -> List.of(
                    query("sb.contractscript", QUEUE_SCRIPT, true, (r, v) -> "SELECT 'CREATE MESSAGE TYPE ' + "
                            + "QUOTENAME(t.name) + ' VALIDATION = ' + CASE t.validation WHEN 'N' THEN 'NONE' "
                            + "WHEN 'E' THEN 'EMPTY' ELSE 'WELL_FORMED_XML' END + ';' AS script "
                            + "FROM sys.service_message_types t JOIN sys.service_contract_message_usages u "
                            + "ON u.message_type_id = t.message_type_id JOIN sys.service_contracts c "
                            + "ON c.service_contract_id = u.service_contract_id WHERE c.name = " + n(r.get("CONTRACT"))
                            + "\nUNION ALL SELECT 'CREATE CONTRACT ' + QUOTENAME(c.name) + ' (' + STRING_AGG("
                            + "CAST(QUOTENAME(t.name) + ' SENT BY ' + CASE WHEN u.is_sent_by_initiator = 1 AND "
                            + "u.is_sent_by_target = 1 THEN 'ANY' WHEN u.is_sent_by_initiator = 1 THEN 'INITIATOR' "
                            + "ELSE 'TARGET' END AS nvarchar(max)), ', ') + ');' FROM sys.service_contracts c "
                            + "JOIN sys.service_contract_message_usages u "
                            + "ON u.service_contract_id = c.service_contract_id JOIN sys.service_message_types t "
                            + "ON t.message_type_id = u.message_type_id WHERE c.name = " + n(r.get("CONTRACT"))
                            + " GROUP BY c.name;"),
                    change("sb.addtype", QUEUE_ADD_TYPE, QUEUE_OBJECT_NOTE, false, null, (r, v) -> List.of(
                            "CREATE MESSAGE TYPE " + plugin.quoteIdentifier(v.get(0)) + " VALIDATION = NONE;",
                            "CREATE CONTRACT " + plugin.quoteIdentifier(v.get(1)) + " ("
                                    + plugin.quoteIdentifier(v.get(0)) + " SENT BY ANY);"), MESSAGE_TYPE, CONTRACT),
                    change("sb.dropcontract", QUEUE_DROP, QUEUE_OBJECT_NOTE, true, "CONTRACT", (r, v) -> List.of(
                            "DROP CONTRACT " + plugin.quoteIdentifier(r.get("CONTRACT")) + ";")));
            case "sb.services" -> List.of(query("sb.servicescript", QUEUE_SCRIPT, true, (r, v) ->
                    "SELECT 'CREATE SERVICE ' + QUOTENAME(s.name) + ' ON QUEUE ' + "
                            + "QUOTENAME(SCHEMA_NAME(q.schema_id)) + '.' + QUOTENAME(q.name) + ISNULL(' (' + "
                            + "(SELECT STRING_AGG(CAST(QUOTENAME(c.name) AS nvarchar(max)), ', ') "
                            + "FROM sys.service_contract_usages u JOIN sys.service_contracts c "
                            + "ON c.service_contract_id = u.service_contract_id WHERE u.service_id = s.service_id) "
                            + "+ ')', '') + ';' AS script FROM sys.services s JOIN sys.service_queues q "
                            + "ON q.object_id = s.service_queue_id WHERE s.name = " + n(r.get("SERVICE_NAME")) + ";"),
                    change("sb.dropservice", QUEUE_DROP, QUEUE_OBJECT_NOTE, true,
                    "SERVICE_NAME", (r, v) -> List.of(
                            "DROP SERVICE " + plugin.quoteIdentifier(r.get("SERVICE_NAME")) + ";")));
            case "sb.routes" -> List.of(
                    query("sb.routescript", QUEUE_SCRIPT, true, (r, v) -> "CREATE ROUTE "
                            + plugin.quoteIdentifier(r.get("ROUTE_NAME")) + " WITH "
                            + (r.getOrDefault("SERVICE", "").isBlank() ? "" : "SERVICE_NAME = " + n(r.get("SERVICE"))
                                    + ", ")
                            + (r.getOrDefault("BROKER_INSTANCE", "").isBlank() ? ""
                                    : "BROKER_INSTANCE = " + n(r.get("BROKER_INSTANCE")) + ", ")
                            + "ADDRESS = " + n(r.get("ADDRESS")) + ";"),
                    change("sb.addroute", QUEUE_ADD_ROUTE, QUEUE_OBJECT_NOTE, false, null, (r, v) -> List.of(
                            "CREATE ROUTE " + plugin.quoteIdentifier(v.get(0)) + " WITH SERVICE_NAME = " + n(v.get(1))
                                    + ", ADDRESS = " + n(v.get(2)) + ";"), ROUTE, TO_SERVICE, ADDRESS),
                    change("sb.droproute", QUEUE_DROP, QUEUE_OBJECT_NOTE, true, "ROUTE_NAME", (r, v) -> List.of(
                            "DROP ROUTE " + plugin.quoteIdentifier(r.get("ROUTE_NAME")) + ";")));
            default -> List.of();
        };
    }

    private static String permission(String value) {
        return SqlServerAvailability.oneOf(value, "RECEIVE", "SELECT", "ALTER", "CONTROL", "REFERENCES",
                "TAKE OWNERSHIP", "VIEW DEFINITION");
    }

    private static String qualified(SqlServerPlugin plugin, String name) {
        return String.join(".", java.util.Arrays.stream(name.strip().split("\\.", 2))
                .map(plugin::quoteIdentifier).toList());
    }

    private static String onOff(String flag) {
        return "1".equals(flag) ? "ON" : "OFF";
    }

    private static String queue(SqlServerPlugin plugin, Map<String, String> row) {
        return plugin.quoteIdentifier(row.get("SCHEMA_NAME")) + "." + plugin.quoteIdentifier(row.get("QUEUE_NAME"));
    }

    private static String n(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }
}
