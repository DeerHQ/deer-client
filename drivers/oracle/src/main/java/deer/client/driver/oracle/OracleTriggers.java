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

/** I trigger di database e di accesso. */
final class OracleTriggers {
    private OracleTriggers() {}

    static ToolArea area() {
        return new ToolArea("trg", DB_TRIGGERS.text(), List.of(view("trg.triggers", DB_TRIGGERS, TRG_HELP,
                "SELECT owner AS OWNER, trigger_name AS TRIGGER_NAME, TRIM(triggering_event) AS EVENT, "
                        + "base_object_type AS SCOPE, status AS STATE FROM all_triggers "
                        + "WHERE TRIM(base_object_type) IN ('DATABASE', 'SCHEMA') "
                        + "AND owner NOT IN ('SYS', 'SYSTEM') ORDER BY 1, 2")));
    }

    static List<InstanceAction> actions(OraclePlugin plugin) {
        return List.of(
                change("trg.create", OBJECT_CREATE, TRIGGER_NOTE, false, null, (r, v) -> List.of(
                        "CREATE TRIGGER " + plugin.quoteIdentifier(v.get(0)) + " AFTER " + event(v.get(2)) + " ON DATABASE\nBEGIN\n    "
                                + v.get(1) + "\nEND;"), NAME, TRIGGER_BODY, EVENT_OPT)
                        .probed((r, v) -> "ALTER TRIGGER " + plugin.quoteIdentifier(v.get(0)) + " DISABLE"),
                change("trg.on", OBJECT_ENABLE, TRIGGER_NOTE, true, null, (r, v) -> List.of(
                        "ALTER TRIGGER " + name(plugin, r) + " ENABLE"))
                        .probed((r, v) -> "ALTER TRIGGER " + name(plugin, r) + " DISABLE"),
                change("trg.off", OBJECT_DISABLE, TRIGGER_NOTE, true, null, (r, v) -> List.of(
                        "ALTER TRIGGER " + name(plugin, r) + " DISABLE")),
                change("trg.drop", OBJECT_DROP, OBJECT_NOTE, true, "TRIGGER_NAME", (r, v) -> List.of(
                        "DROP TRIGGER " + name(plugin, r))),
                query("trg.script", QUEUE_SCRIPT, true, (r, v) -> "SELECT DBMS_METADATA.GET_DDL('TRIGGER', "
                        + literal(r.get("TRIGGER_NAME")) + ", " + literal(r.get("OWNER")) + ") AS ddl FROM dual"),
                query("trg.rescue", TRIGGER_RESCUE, true, (r, v) -> "-- sqlplus / as sysdba\nALTER TRIGGER "
                        + name(plugin, r) + " DISABLE"));
    }

    /** L'evento di un trigger nuovo: parole chiave, LOGON se vuoto. */
    static String event(String value) {
        String words = value.isBlank() ? "LOGON" : value.strip().toUpperCase(java.util.Locale.ROOT);
        if (!words.matches("[A-Z_ ]+")) {
            throw new IllegalArgumentException(words);
        }
        return words;
    }

    private static String name(OraclePlugin plugin, Map<String, String> row) {
        return plugin.quoteIdentifier(row.get("OWNER")) + "." + plugin.quoteIdentifier(row.get("TRIGGER_NAME"));
    }
}
