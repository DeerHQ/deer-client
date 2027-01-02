package deer.client.driver.oracle;

import static deer.client.db.admin.ToolKit.change;
import static deer.client.db.admin.ToolKit.literal;
import static deer.client.db.admin.ToolKit.query;
import static deer.client.db.admin.ToolKit.view;
import static deer.client.db.admin.ToolText.*;

import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ToolArea;
import java.util.List;
import java.util.Map;

/** Advanced Queuing: code, sottoscrittori, propagazione, messaggi e code di errore. */
final class OracleQueues {
    private OracleQueues() {}

    static ToolArea area() {
        return new ToolArea("aq", QUEUES.text(), List.of(
                view("aq.queues", QUEUE_LIST, AQ_HELP, "SELECT q.owner AS OWNER, q.name AS QUEUE_NAME, "
                        + "q.queue_table AS QUEUE_TABLE, q.queue_type AS QUEUE_TYPE, t.object_type AS PAYLOAD, "
                        + "TRIM(q.enqueue_enabled) AS ENQUEUE, TRIM(q.dequeue_enabled) AS DEQUEUE, "
                        + "q.max_retries AS MAX_RETRIES, q.retention AS RETENTION FROM all_queues q "
                        + "LEFT JOIN all_queue_tables t ON t.owner = q.owner AND t.queue_table = q.queue_table "
                        + "WHERE q.owner NOT IN ('SYS', 'SYSTEM', 'GSMADMIN_INTERNAL', 'WMSYS') ORDER BY 1, 2"),
                view("aq.subscribers", QUEUE_SUBSCRIBERS, AQ_HELP, "SELECT owner AS OWNER, queue_name AS QUEUE_NAME, "
                        + "consumer_name AS CONSUMER, address AS ADDRESS FROM all_queue_subscribers "
                        + "WHERE owner NOT IN ('SYS', 'SYSTEM') ORDER BY 1, 2, 3"),
                view("aq.propagation", QUEUE_PROPAGATION, AQ_HELP, "SELECT qname AS QUEUE_NAME, "
                        + "destination AS DESTINATION, schedule_disabled AS DISABLED, failures AS FAILURES, "
                        + "last_error_msg AS REASON, total_number AS MESSAGES FROM user_queue_schedules "
                        + "ORDER BY 1, 2"),
                view("aq.privileges", QUEUE_PERMISSIONS, AQ_HELP, "SELECT table_schema AS OWNER, table_name AS "
                        + "QUEUE_NAME, grantee AS GRANTEE, privilege AS PRIVILEGE, grantable AS GRANTABLE "
                        + "FROM all_tab_privs WHERE privilege IN ('ENQUEUE', 'DEQUEUE') ORDER BY 1, 2, 3")));
    }

    static List<InstanceAction> actions(String viewId, OraclePlugin plugin) {
        if (viewId.equals("aq.privileges")) {
            return List.of(change("aq.revoke", QUEUE_REVOKE, QUEUE_GRANT_NOTE, true, null, (r, v) -> List.of(
                    "BEGIN DBMS_AQADM.REVOKE_QUEUE_PRIVILEGE(privilege => " + literal(privilege(r.get("PRIVILEGE")))
                            + ", queue_name => " + name(plugin, r) + ", grantee => " + literal(r.get("GRANTEE"))
                            + "); END;")));
        }
        if (viewId.equals("aq.subscribers")) {
            return List.of(query("aq.subscriberscript", QUEUE_SCRIPT, true, (r, v) ->
                    "BEGIN DBMS_AQADM.ADD_SUBSCRIBER(queue_name => " + name(plugin, r)
                            + ", subscriber => SYS.AQ$_AGENT(" + literal(r.get("CONSUMER")) + ", "
                            + (r.getOrDefault("ADDRESS", "").isBlank() ? "NULL" : literal(r.get("ADDRESS")))
                            + ", NULL)); END;"));
        }
        if (viewId.equals("aq.propagation")) {
            return List.of(
                    change("aq.unschedule", QUEUE_UNPROPAGATE, QUEUE_PROPAGATION_NOTE, true, "QUEUE_NAME",
                            (r, v) -> List.of(propagation("UNSCHEDULE_PROPAGATION", r))),
                    change("aq.penable", OBJECT_ENABLE, QUEUE_PROPAGATION_NOTE, true, null,
                            (r, v) -> List.of(propagation("ENABLE_PROPAGATION_SCHEDULE", r))),
                    change("aq.pdisable", OBJECT_DISABLE, QUEUE_PROPAGATION_NOTE, true, null,
                            (r, v) -> List.of(propagation("DISABLE_PROPAGATION_SCHEDULE", r))),
                    query("aq.pscript", QUEUE_SCRIPT, true,
                            (r, v) -> propagation("SCHEDULE_PROPAGATION", r)));
        }
        if (!viewId.equals("aq.queues")) {
            return List.of();
        }
        return List.of(
                change("aq.grant", QUEUE_GRANT, QUEUE_GRANT_NOTE, true, null, (r, v) -> List.of(
                        "BEGIN DBMS_AQADM.GRANT_QUEUE_PRIVILEGE(privilege => " + literal(privilege(v.get(0)))
                                + ", queue_name => " + name(plugin, r) + ", grantee => "
                                + literal(v.get(1).strip().toUpperCase(java.util.Locale.ROOT)) + "); END;"),
                        AQ_PERMISSION, PRINCIPAL),
                change("aq.schedule", QUEUE_PROPAGATE, QUEUE_PROPAGATION_NOTE, true, null, (r, v) -> List.of(
                        "BEGIN DBMS_AQADM.SCHEDULE_PROPAGATION(queue_name => " + name(plugin, r)
                                + (v.get(0).isBlank() ? "" : ", destination => " + literal(v.get(0).strip()))
                                + "); END;"), DESTINATION_OPT),
                query("aq.tablescript", QUEUE_TABLE_SCRIPT, true, (r, v) ->
                        "SELECT DBMS_METADATA.GET_DDL('AQ_QUEUE_TABLE', " + literal(r.get("QUEUE_TABLE")) + ", "
                                + literal(r.get("OWNER")) + ") AS ddl FROM dual"),
                change("aq.create", QUEUE_CREATE, AQ_CREATE_NOTE, false, null, (r, v) -> {
                    String owner = plugin.quoteIdentifier(v.get(0)) + ".";
                    String table = literal(owner + plugin.quoteIdentifier(v.get(1)));
                    String queue = literal(owner + plugin.quoteIdentifier(v.get(2)));
                    return List.of(
                            "BEGIN DBMS_AQADM.CREATE_QUEUE_TABLE(queue_table => " + table
                                    + ", queue_payload_type => 'RAW'); END;",
                            "BEGIN DBMS_AQADM.CREATE_QUEUE(queue_name => " + queue + ", queue_table => " + table
                                    + "); END;",
                            "BEGIN DBMS_AQADM.START_QUEUE(queue_name => " + queue + "); END;");
                }, SCHEMA, QUEUE_TABLE, QUEUE),
                change("aq.start", QUEUE_START, QUEUE_STATUS_NOTE, true, null, (r, v) -> List.of(
                        "BEGIN DBMS_AQADM.START_QUEUE(queue_name => " + name(plugin, r)
                                + (exception(r) ? ", enqueue => FALSE, dequeue => TRUE" : "") + "); END;")),
                change("aq.stop", QUEUE_STOP, QUEUE_STATUS_NOTE, true, null, (r, v) -> List.of(
                        "BEGIN DBMS_AQADM.STOP_QUEUE(queue_name => " + name(plugin, r) + "); END;")),
                change("aq.drop", QUEUE_DROP, QUEUE_DROP_NOTE, true, "QUEUE_NAME", (r, v) -> List.of(
                        "BEGIN DBMS_AQADM.DROP_QUEUE(queue_name => " + name(plugin, r) + "); END;")),
                query("aq.read", QUEUE_READ, true, (r, v) -> "SELECT msg_id, msg_state, enq_time, retry_count, "
                        + "exception_queue, user_data FROM " + messages(plugin, r) + " WHERE queue = "
                        + literal(r.get("QUEUE_NAME")) + " ORDER BY enq_time"),
                query("aq.count", QUEUE_COUNT, true, (r, v) -> "SELECT msg_state, COUNT(*) AS messages, "
                        + "MIN(enq_time) AS oldest FROM " + messages(plugin, r) + " WHERE queue = "
                        + literal(r.get("QUEUE_NAME")) + " GROUP BY msg_state"),
                change("aq.send", QUEUE_SEND, AQ_SEND_NOTE, true, null, (r, v) -> List.of(
                        "DECLARE o DBMS_AQ.ENQUEUE_OPTIONS_T; p DBMS_AQ.MESSAGE_PROPERTIES_T; id RAW(16);\n"
                                + "BEGIN DBMS_AQ.ENQUEUE(queue_name => " + name(plugin, r)
                                + ", enqueue_options => o, message_properties => p, payload => "
                                + "UTL_RAW.CAST_TO_RAW(" + literal(v.get(0)) + "), msgid => id); COMMIT; END;"),
                        BODY),
                change("aq.requeue", AQ_REQUEUE, AQ_REQUEUE_NOTE, true, null, (r, v) -> List.of(
                        "DECLARE d DBMS_AQ.DEQUEUE_OPTIONS_T; o DBMS_AQ.ENQUEUE_OPTIONS_T;\n"
                                + "  p DBMS_AQ.MESSAGE_PROPERTIES_T; n DBMS_AQ.MESSAGE_PROPERTIES_T; b RAW(32767); "
                                + "id RAW(16);\nBEGIN d.msgid := HEXTORAW(" + literal(v.get(0)) + "); "
                                + "d.consumer_name := NULL; d.wait := DBMS_AQ.NO_WAIT;\n"
                                + "  DBMS_AQ.DEQUEUE(" + name(plugin, r) + ", d, p, b, id);\n"
                                + "  DBMS_AQ.ENQUEUE(" + literal(plugin.quoteIdentifier(r.get("OWNER")) + "."
                                        + plugin.quoteIdentifier(v.get(1))) + ", o, n, b, id);\n  COMMIT; END;"),
                        MESSAGE_ID, TARGET_QUEUE),
                change("aq.purge", QUEUE_REMOVE, AQ_PURGE_NOTE, true, "QUEUE_NAME", (r, v) -> List.of(
                        "DECLARE o DBMS_AQADM.AQ$_PURGE_OPTIONS_T;\nBEGIN DBMS_AQADM.PURGE_QUEUE_TABLE("
                                + literal(plugin.quoteIdentifier(r.get("OWNER")) + "."
                                        + plugin.quoteIdentifier(r.get("QUEUE_TABLE")))
                                + ", " + literal("qtview.queue = " + literal(r.get("QUEUE_NAME"))) + ", o); END;")).showing(r -> "SELECT msg_state, COUNT(*) FROM " + messages(plugin, r) + " WHERE queue = "
                        + literal(r.get("QUEUE_NAME")) + " GROUP BY msg_state"),
                query("aq.script", QUEUE_SCRIPT, true, (r, v) -> "SELECT DBMS_METADATA.GET_DDL('AQ_QUEUE', "
                        + literal(r.get("QUEUE_NAME")) + ", " + literal(r.get("OWNER")) + ") AS ddl FROM dual"));
    }

    private static String privilege(String value) {
        String word = value.strip().toUpperCase(java.util.Locale.ROOT);
        if (!word.equals("ENQUEUE") && !word.equals("DEQUEUE")) {
            throw new IllegalArgumentException("ENQUEUE | DEQUEUE");
        }
        return word;
    }

    /** La chiamata di propagazione sulla coda della riga; la vista elenca solo quelle dell'utente. */
    private static String propagation(String procedure, Map<String, String> row) {
        String destination = row.getOrDefault("DESTINATION", "");
        return "BEGIN DBMS_AQADM." + procedure + "(queue_name => " + literal(row.get("QUEUE_NAME"))
                + (destination.isBlank() ? "" : ", destination => " + literal(destination)) + "); END;";
    }

    static boolean exception(Map<String, String> row) {
        return row.getOrDefault("QUEUE_TYPE", "").startsWith("EXCEPTION");
    }

    private static String name(OraclePlugin plugin, Map<String, String> row) {
        return literal(plugin.quoteIdentifier(row.get("OWNER")) + "." + plugin.quoteIdentifier(row.get("QUEUE_NAME")));
    }

    private static String messages(OraclePlugin plugin, Map<String, String> row) {
        return plugin.quoteIdentifier(row.get("OWNER")) + "." + plugin.quoteIdentifier("AQ$" + row.get("QUEUE_TABLE"));
    }
}
