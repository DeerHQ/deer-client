package deer.client.driver.sqlserver;

import static deer.client.db.admin.ToolKit.query;
import static deer.client.db.admin.ToolKit.view;
import static deer.client.db.admin.ToolText.*;

import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ToolArea;
import deer.client.db.admin.ToolKit;
import deer.client.db.admin.ToolText;
import java.util.List;
import java.util.function.BiFunction;

/** Oggetti del server: trigger, endpoint, credenziali, proxy, dispositivi di backup e servizi. */
final class SqlServerObjects {
    private SqlServerObjects() {}

    static ToolArea area() {
        return new ToolArea("srv", OBJECTS.text(), List.of(
                view("srv.triggers", SERVER_TRIGGERS, SRV_HELP, "SELECT t.name AS TRIGGER_NAME, "
                        + "CAST(t.is_disabled AS int) AS DISABLED, (SELECT TOP 1 e.type_desc FROM "
                        + "sys.server_trigger_events e WHERE e.object_id = t.object_id) AS EVENT, "
                        + "t.modify_date AS MODIFIED FROM sys.server_triggers t ORDER BY 1"),
                view("srv.endpoints", ENDPOINTS, SRV_HELP, "SELECT name AS ENDPOINT_NAME, type_desc AS TYPE, "
                        + "state_desc AS STATE, protocol_desc AS PROTOCOL FROM sys.endpoints "
                        + "WHERE endpoint_id > 65535 ORDER BY 1"),
                view("srv.credentials", CREDENTIALS, SRV_HELP, "SELECT name AS CREDENTIAL_NAME, "
                        + "credential_identity AS IDENTITY_NAME, modify_date AS MODIFIED FROM sys.credentials "
                        + "ORDER BY 1"),
                view("srv.proxies", PROXIES, SRV_HELP, "SELECT p.name AS PROXY_NAME, c.name AS CREDENTIAL_NAME, "
                        + "CAST(p.enabled AS int) AS ENABLED FROM msdb.dbo.sysproxies p "
                        + "LEFT JOIN sys.credentials c ON c.credential_id = p.credential_id ORDER BY 1"),
                view("srv.devices", DEVICES, SRV_HELP, "SELECT name AS DEVICE_NAME, type_desc AS TYPE, "
                        + "physical_name AS PATH FROM sys.backup_devices ORDER BY 1"),
                view("srv.services", SERVICES, SRV_SERVICES_HELP, "SELECT servicename AS SERVICE_NAME, "
                        + "status_desc AS STATE, startup_type_desc AS STARTUP, service_account AS ACCOUNT, "
                        + "last_startup_time AS LAST_START FROM sys.dm_server_services ORDER BY 1")));
    }

    static List<InstanceAction> actions(String viewId, SqlServerPlugin plugin) {
        return switch (viewId) {
            case "srv.triggers" -> List.of(
                    change("srv.tcreate", OBJECT_CREATE, TRIGGER_NOTE, false, null, (r, v) ->
                            "CREATE TRIGGER " + plugin.quoteIdentifier(v.get(0)) + " ON ALL SERVER FOR LOGON AS\n"
                                    + "BEGIN\n    " + v.get(1) + "\nEND;", NAME, TRIGGER_BODY),
                    change("srv.ton", OBJECT_ENABLE, TRIGGER_NOTE, true, null, (r, v) -> "ENABLE TRIGGER "
                            + plugin.quoteIdentifier(r.get("TRIGGER_NAME")) + " ON ALL SERVER;"),
                    change("srv.toff", OBJECT_DISABLE, TRIGGER_NOTE, true, null, (r, v) -> "DISABLE TRIGGER "
                            + plugin.quoteIdentifier(r.get("TRIGGER_NAME")) + " ON ALL SERVER;"),
                    change("srv.tdrop", OBJECT_DROP, OBJECT_NOTE, true, "TRIGGER_NAME", (r, v) -> "DROP TRIGGER "
                            + plugin.quoteIdentifier(r.get("TRIGGER_NAME")) + " ON ALL SERVER;"),
                    query("srv.tscript", QUEUE_SCRIPT, true, (r, v) -> "SELECT m.definition FROM "
                            + "sys.server_sql_modules m JOIN sys.server_triggers t ON t.object_id = m.object_id "
                            + "WHERE t.name = " + n(r.get("TRIGGER_NAME")) + ";"),
                    query("srv.rescue", TRIGGER_RESCUE, true, (r, v) -> "-- sqlcmd -S server -E -A   (DAC)\n"
                            + "DISABLE TRIGGER " + plugin.quoteIdentifier(r.get("TRIGGER_NAME")) + " ON ALL SERVER;"));
            case "srv.endpoints" -> List.of(
                    change("srv.estart", QUEUE_START, OBJECT_NOTE, true, null,
                            (r, v) -> endpoint(plugin, r.get("ENDPOINT_NAME"), "STARTED")),
                    change("srv.estop", QUEUE_STOP, OBJECT_NOTE, true, null,
                            (r, v) -> endpoint(plugin, r.get("ENDPOINT_NAME"), "STOPPED")),
                    change("srv.edrop", OBJECT_DROP, OBJECT_NOTE, true, "ENDPOINT_NAME", (r, v) -> "DROP ENDPOINT "
                            + plugin.quoteIdentifier(r.get("ENDPOINT_NAME")) + ";"));
            case "srv.credentials" -> List.of(
                    secret("srv.ccreate", OBJECT_CREATE, false, List.of(NAME, IDENTITY, SECRET), (r, v) ->
                            "CREATE CREDENTIAL " + plugin.quoteIdentifier(v.get(0)) + " WITH IDENTITY = "
                                    + n(v.get(1)) + ", SECRET = ", 2),
                    secret("srv.calter", OBJECT_CHANGE, true, List.of(IDENTITY, SECRET), (r, v) ->
                            "ALTER CREDENTIAL " + plugin.quoteIdentifier(r.get("CREDENTIAL_NAME"))
                                    + " WITH IDENTITY = " + n(v.get(0)) + ", SECRET = ", 1),
                    change("srv.cdrop", OBJECT_DROP, OBJECT_NOTE, true, "CREDENTIAL_NAME",
                            (r, v) -> "DROP CREDENTIAL " + plugin.quoteIdentifier(r.get("CREDENTIAL_NAME")) + ";"));
            case "srv.proxies" -> List.of(
                    change("srv.pcreate", OBJECT_CREATE, OBJECT_NOTE, false, null, (r, v) ->
                            "EXEC msdb.dbo.sp_add_proxy @proxy_name = " + n(v.get(0)) + ", @credential_name = "
                                    + n(v.get(1)) + ";", NAME, CREDENTIAL),
                    change("srv.pon", OBJECT_ENABLE, OBJECT_NOTE, true, null, (r, v) ->
                            "EXEC msdb.dbo.sp_update_proxy @proxy_name = " + n(r.get("PROXY_NAME"))
                                    + ", @enabled = 1;"),
                    change("srv.poff", OBJECT_DISABLE, OBJECT_NOTE, true, null, (r, v) ->
                            "EXEC msdb.dbo.sp_update_proxy @proxy_name = " + n(r.get("PROXY_NAME"))
                                    + ", @enabled = 0;"),
                    change("srv.pdrop", OBJECT_DROP, OBJECT_NOTE, true, "PROXY_NAME", (r, v) ->
                            "EXEC msdb.dbo.sp_delete_proxy @proxy_name = " + n(r.get("PROXY_NAME")) + ";"));
            case "srv.devices" -> List.of(
                    change("srv.dcreate", OBJECT_CREATE, OBJECT_NOTE, false, null, (r, v) ->
                            "EXEC sp_addumpdevice N'disk', " + n(v.get(0)) + ", " + n(v.get(1)) + ";", NAME, FILE),
                    change("srv.ddrop", OBJECT_DROP, OBJECT_NOTE, true, "DEVICE_NAME",
                            (r, v) -> "EXEC sp_dropdevice " + n(r.get("DEVICE_NAME")) + ";"),
                    query("srv.dscript", QUEUE_SCRIPT, true, (r, v) -> "EXEC sp_addumpdevice N'disk', "
                            + n(r.get("DEVICE_NAME")) + ", " + n(r.get("PATH")) + ";"));
            default -> List.of();
        };
    }

    private static InstanceAction change(String id, ToolText label, ToolText note, boolean needsRow, String typed,
            BiFunction<java.util.Map<String, String>, List<String>, String> sql, ToolText... fields) {
        return ToolKit.change(id, label, note, needsRow, typed, (r, v) -> List.of(sql.apply(r, v)), fields);
    }

    /** Un'istruzione che finisce con un segreto: si esegue com'è e si mostra mascherata. */
    private static InstanceAction secret(String id, ToolText label, boolean needsRow, List<ToolText> fields,
            BiFunction<java.util.Map<String, String>, List<String>, String> start, int secretAt) {
        return new InstanceAction(id, label.text(), SECRET_NOTE.text(), needsRow, fields.stream()
                .map(f -> new InstanceAction.Field(f.text(), f == SECRET)).toList(), null, null, (r, v) -> {
                    String head = start.apply(r, v);
                    String value = v.get(secretAt);
                    return List.of(new AdminStatement(head + n(value) + ";", head + "N'" + AdminStatement.MASK
                            + "';", List.of(value.replace("'", "''"), value)));
                });
    }

    private static String endpoint(SqlServerPlugin plugin, String name, String state) {
        return "ALTER ENDPOINT " + plugin.quoteIdentifier(name) + " STATE = " + state + ";";
    }

    private static String n(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }
}
