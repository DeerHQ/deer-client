package deer.client.driver.sqlserver;

import static deer.client.db.admin.ToolKit.change;
import static deer.client.db.admin.ToolKit.view;
import static deer.client.db.admin.ToolText.*;

import deer.client.core.Explanation;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ToolArea;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Creare e modificare un gruppo di disponibilità: ogni passo si esegue sul server collegato. */
final class SqlServerAvailability {
    private SqlServerAvailability() {}

    static ToolArea area(SqlServerPlugin plugin) {
        List<deer.client.db.admin.ServerView> instance = SqlServerInstance.views();
        return new ToolArea("ag", AG.text(), List.of(
                view("ag.prerequisites", AG_PREREQUISITES, AG_HELP, "SELECT d.name AS DATABASE_NAME, "
                        + "CAST(SERVERPROPERTY('IsHadrEnabled') AS int) AS HADR, "
                        + "CAST(SERVERPROPERTY('Edition') AS nvarchar(128)) AS EDITION, "
                        + "CAST(SERVERPROPERTY('ProductVersion') AS nvarchar(40)) AS VERSION, "
                        + "d.recovery_model_desc AS RECOVERY_MODEL, "
                        + "(SELECT MAX(b.backup_finish_date) FROM msdb.dbo.backupset b "
                        + "WHERE b.database_name = d.name AND b.type = 'D') AS LAST_FULL_BACKUP, "
                        + "(SELECT COUNT(*) FROM sys.database_mirroring_endpoints) AS ENDPOINTS, "
                        + "CASE WHEN d.replica_id IS NULL THEN 0 ELSE 1 END AS IN_GROUP "
                        + "FROM sys.databases d WHERE d.database_id > 4 ORDER BY 1"),
                same("ag.replicas", SqlServerInstanceText.REPLICAS.text(), instance.get(0)),
                same("ag.databases", SqlServerInstanceText.DATABASES.text(), instance.get(1)),
                same("ag.listeners", SqlServerInstanceText.LISTENERS.text(), instance.get(2))),
                List.of(SqlServerAvailabilityPlan.plan(plugin)));
    }

    private static deer.client.db.admin.ServerView same(String id, Explanation title,
            deer.client.db.admin.ServerView same) {
        return new deer.client.db.admin.ServerView(id, title, same.sql(), same.help());
    }

    /** Il primo requisito che manca al database della riga. */
    static Optional<Explanation> missing(Map<String, String> row) {
        if (row.getOrDefault("IN_GROUP", "").equals("1")) {
            return Optional.of(AG_IN_GROUP.text());
        }
        if (!row.getOrDefault("HADR", "").equals("1")) {
            return Optional.of(AG_NO_HADR.text());
        }
        if (row.getOrDefault("EDITION", "").startsWith("Express")) {
            return Optional.of(AG_EDITION.text());
        }
        if (!row.getOrDefault("RECOVERY_MODEL", "").equals("FULL")) {
            return Optional.of(AG_NOT_FULL.text());
        }
        if (row.getOrDefault("LAST_FULL_BACKUP", "").isBlank()) {
            return Optional.of(AG_NO_BACKUP.text());
        }
        return row.getOrDefault("ENDPOINTS", "0").equals("0") ? Optional.of(AG_NO_ENDPOINT.text())
                : Optional.empty();
    }

    static List<InstanceAction> actions(String viewId, SqlServerPlugin plugin) {
        return switch (viewId) {
            case "ag.prerequisites" -> List.of(
                    change("ag.endpoint", AG_ENDPOINT, AG_ENDPOINT_NOTE, false, null, (r, v) -> List.of(
                            "CREATE ENDPOINT [Hadr_endpoint] STATE = STARTED AS TCP (LISTENER_PORT = "
                                    + number(v.get(0)) + ") FOR DATABASE_MIRRORING (ROLE = ALL, "
                                    + "AUTHENTICATION = WINDOWS NEGOTIATE, ENCRYPTION = REQUIRED ALGORITHM AES);"),
                            PORT),
                    new InstanceAction("ag.create", AG_CREATE.text(), AG_CREATE_NOTE.text(), true, List.of(
                            new InstanceAction.Field(GROUP.text(), false),
                            new InstanceAction.Field(PRIMARY.text(), false),
                            new InstanceAction.Field(PRIMARY_URL.text(), false),
                            new InstanceAction.Field(REPLICA.text(), false),
                            new InstanceAction.Field(REPLICA_URL.text(), false),
                            new InstanceAction.Field(CLUSTER_OPT.text(), false, true)), null,
                            SqlServerAvailability::missing, (r, v) -> List.of(AdminStatement.of(
                                    "CREATE AVAILABILITY GROUP " + plugin.quoteIdentifier(v.get(0))
                                    + cluster(v.get(5)) + " FOR DATABASE "
                                    + plugin.quoteIdentifier(r.get("DATABASE_NAME")) + " REPLICA ON "
                                    + replica(v.get(1), v.get(2)) + ", " + replica(v.get(3), v.get(4)) + ";"))),
                    new InstanceAction("ag.adddb", AG_ADD_DATABASE.text(), AG_ADD_DATABASE_NOTE.text(), true,
                            List.of(new InstanceAction.Field(GROUP.text(), false)), null,
                            SqlServerAvailability::missing, (r, v) -> List.of(AdminStatement.of(
                                    alter(plugin, v.get(0)) + "ADD DATABASE "
                                            + plugin.quoteIdentifier(r.get("DATABASE_NAME")) + ";"))),
                    change("ag.join", AG_JOIN, AG_JOIN_NOTE, false, null, (r, v) -> List.of(
                            alter(plugin, v.get(0)) + "JOIN" + cluster(v.get(1)) + ";",
                            alter(plugin, v.get(0)) + "GRANT CREATE ANY DATABASE;"), GROUP, CLUSTER_OPT));
            case "ag.databases" -> List.of(change("ag.removedb", AG_REMOVE_DATABASE, AG_REMOVE_DATABASE_NOTE, true,
                    "DATABASE_NAME", (r, v) -> List.of(alter(plugin, r.get("GROUP_NAME")) + "REMOVE DATABASE "
                            + plugin.quoteIdentifier(r.get("DATABASE_NAME")) + ";")));
            case "ag.replicas" -> List.of(
                    change("ag.addreplica", AG_ADD_REPLICA, AG_ADD_REPLICA_NOTE, true, null, (r, v) -> List.of(
                            alter(plugin, r.get("GROUP_NAME")) + "ADD REPLICA ON " + replica(v.get(0), v.get(1))
                                    + ";"), REPLICA, REPLICA_URL),
                    change("ag.mode", AG_MODE, AG_MODE_NOTE, true, null, (r, v) -> List.of(
                            modify(plugin, r) + "AVAILABILITY_MODE = "
                                    + oneOf(v.get(0), "SYNCHRONOUS_COMMIT", "ASYNCHRONOUS_COMMIT") + ");"), MODE),
                    change("ag.backup", AG_BACKUP, AG_BACKUP_NOTE, true, null, (r, v) -> List.of(
                            alter(plugin, r.get("GROUP_NAME")) + "SET (AUTOMATED_BACKUP_PREFERENCE = "
                                    + oneOf(v.get(0), "PRIMARY", "SECONDARY_ONLY", "SECONDARY", "NONE") + ");"),
                            BACKUP_PREFERENCE),
                    change("ag.routing", AG_ROUTING, AG_ROUTING_NOTE, true, null, (r, v) -> List.of(
                            modify(plugin, r) + "SECONDARY_ROLE (ALLOW_CONNECTIONS = ALL, READ_ONLY_ROUTING_URL = "
                                    + n(v.get(0)) + "));",
                            modify(plugin, r) + "PRIMARY_ROLE (READ_ONLY_ROUTING_LIST = ("
                                    + String.join(", ", java.util.Arrays.stream(v.get(1).split(","))
                                            .map(s -> n(s.strip())).toList()) + ")));"),
                            ROUTING_URL, ROUTING_LIST),
                    change("ag.removereplica", AG_REMOVE_REPLICA, AG_REMOVE_REPLICA_NOTE, true, "REPLICA",
                            (r, v) -> List.of(alter(plugin, r.get("GROUP_NAME")) + "REMOVE REPLICA ON "
                                    + n(r.get("REPLICA")) + ";")),
                    change("ag.drop", AG_DROP, AG_DROP_NOTE, true, "GROUP_NAME", (r, v) -> List.of(
                            "DROP AVAILABILITY GROUP " + plugin.quoteIdentifier(r.get("GROUP_NAME")) + ";")));
            case "ag.listeners" -> List.of(
                    change("ag.addlistener", AG_ADD_LISTENER, AG_ADD_LISTENER_NOTE, false, null, (r, v) -> List.of(
                            alter(plugin, v.get(0)) + "ADD LISTENER " + n(v.get(1)) + " (WITH IP ((" + n(v.get(2))
                                    + ", " + n(v.get(3)) + ")), PORT = " + number(v.get(4)) + ");"),
                            GROUP, LISTENER_NAME, IP_ADDRESS, SUBNET_MASK, PORT),
                    change("ag.removelistener", AG_REMOVE_LISTENER, AG_REMOVE_LISTENER_NOTE, true, "DNS_NAME",
                            (r, v) -> List.of(alter(plugin, r.get("GROUP_NAME")) + "REMOVE LISTENER "
                                    + n(r.get("DNS_NAME")) + ";")));
            default -> List.of();
        };
    }

    private static String alter(SqlServerPlugin plugin, String group) {
        return "ALTER AVAILABILITY GROUP " + plugin.quoteIdentifier(group) + " ";
    }

    private static String modify(SqlServerPlugin plugin, Map<String, String> row) {
        return alter(plugin, row.get("GROUP_NAME")) + "MODIFY REPLICA ON " + n(row.get("REPLICA")) + " WITH (";
    }

    private static String replica(String server, String url) {
        return n(server) + " WITH (ENDPOINT_URL = " + n(url) + ", AVAILABILITY_MODE = SYNCHRONOUS_COMMIT, "
                + "FAILOVER_MODE = MANUAL, SEEDING_MODE = AUTOMATIC)";
    }

    private static String cluster(String type) {
        return type.isBlank() ? "" : " WITH (CLUSTER_TYPE = " + oneOf(type, "WSFC", "EXTERNAL", "NONE") + ")";
    }

    /** Una parola chiave scritta dall'utente, fra quelle ammesse. */
    static String oneOf(String value, String... allowed) {
        String word = value.strip().toUpperCase(Locale.ROOT);
        if (!List.of(allowed).contains(word)) {
            throw new IllegalArgumentException(String.join(" | ", allowed));
        }
        return word;
    }

    static long number(String value) {
        return Long.parseLong(value.strip());
    }

    private static String n(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }
}
