package deer.client.driver.sqlserver;

import static deer.client.driver.sqlserver.SqlServerInstanceText.*;

import deer.client.core.Explanation;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.InstanceText;
import deer.client.db.admin.InstanceViews;
import deer.client.db.admin.ServerView;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** I gruppi di disponibilità: repliche, database, listener e passaggio senza perdita di dati. */
final class SqlServerInstance {
    private SqlServerInstance() {}

    static List<ServerView> views() {
        return List.of(
                view(InstanceViews.REPLICAS, REPLICAS, "SELECT ag.name AS GROUP_NAME, "
                        + "ar.replica_server_name AS REPLICA, rs.role_desc AS ROLE, "
                        + "ar.availability_mode_desc AS AVAILABILITY_MODE, ar.failover_mode_desc AS FAILOVER_MODE, "
                        + "rs.synchronization_health_desc AS HEALTH, rs.connected_state_desc AS CONNECTED, "
                        + "rs.last_connect_error_description AS LAST_ERROR, CAST(rs.is_local AS int) AS IS_LOCAL, "
                        + "(SELECT MIN(CAST(cs.is_failover_ready AS int)) "
                        + "FROM sys.dm_hadr_database_replica_cluster_states cs "
                        + "WHERE cs.replica_id = ar.replica_id) AS FAILOVER_READY, "
                        + "(SELECT COUNT(*) FROM sys.dm_hadr_database_replica_states d "
                        + "WHERE d.replica_id = ar.replica_id AND d.synchronization_state_desc <> 'SYNCHRONIZED') "
                        + "AS NOT_SYNCHRONIZED FROM sys.availability_groups ag "
                        + "JOIN sys.availability_replicas ar ON ar.group_id = ag.group_id "
                        + "LEFT JOIN sys.dm_hadr_availability_replica_states rs ON rs.replica_id = ar.replica_id "
                        + "ORDER BY 1, 2"),
                view("instance.databases", DATABASES, "SELECT ag.name AS GROUP_NAME, "
                        + "ar.replica_server_name AS REPLICA, DB_NAME(d.database_id) AS DATABASE_NAME, "
                        + "d.synchronization_state_desc AS STATE, d.suspend_reason_desc AS SUSPEND_REASON, "
                        + "d.log_send_queue_size AS SEND_QUEUE_KB, d.log_send_rate AS SEND_KB_S, "
                        + "d.redo_queue_size AS REDO_QUEUE_KB, d.redo_rate AS REDO_KB_S, "
                        + "d.secondary_lag_seconds AS LAG_SECONDS, d.last_commit_time AS LAST_COMMIT "
                        + "FROM sys.dm_hadr_database_replica_states d "
                        + "JOIN sys.availability_replicas ar ON ar.replica_id = d.replica_id "
                        + "JOIN sys.availability_groups ag ON ag.group_id = d.group_id ORDER BY 1, 2, 3"),
                view("instance.listeners", LISTENERS, "SELECT ag.name AS GROUP_NAME, l.dns_name AS DNS_NAME, "
                        + "l.port AS PORT, l.ip_configuration_string_from_cluster AS ADDRESSES "
                        + "FROM sys.availability_group_listeners l "
                        + "JOIN sys.availability_groups ag ON ag.group_id = l.group_id ORDER BY 1, 2"));
    }

    private static ServerView view(String id, SqlServerInstanceText title, String sql) {
        return new ServerView(id, title.text(), sql, HELP.text());
    }

    static List<Explanation> warnings(String viewId, List<Map<String, String>> rows) {
        if (!viewId.equals(InstanceViews.REPLICAS)) {
            return List.of();
        }
        return rows.stream().filter(r -> r.getOrDefault("CONNECTED", "").equals("DISCONNECTED")
                || r.getOrDefault("HEALTH", "").equals("NOT_HEALTHY")
                || r.getOrDefault("HEALTH", "").equals("PARTIALLY_HEALTHY"))
                .map(r -> Explanation.of(InstanceText.REPLICA_NOT_HEALTHY, r.get("REPLICA"),
                        r.getOrDefault("LAST_ERROR", "").isBlank()
                                ? r.get("HEALTH") + " · " + r.get("CONNECTED") : r.get("LAST_ERROR")))
                .toList();
    }

    static List<InstanceAction> actions(String viewId, SqlServerPlugin plugin) {
        if (!viewId.equals(InstanceViews.REPLICAS)) {
            return List.of();
        }
        return List.of(new InstanceAction("ag.failover", FAILOVER.text(), FAILOVER_NOTE.text(), true, List.of(), null,
                SqlServerInstance::failoverRefusal, (row, v) -> List.of(AdminStatement.of(
                        "ALTER AVAILABILITY GROUP " + plugin.quoteIdentifier(row.get("GROUP_NAME")) + " FAILOVER;"))));
    }

    /** Solo il passaggio senza perdita di dati: quello forzato non esiste qui. */
    static Optional<Explanation> failoverRefusal(Map<String, String> row) {
        if (!row.getOrDefault("IS_LOCAL", "").equals("1")) {
            return Optional.of(NOT_LOCAL.text());
        }
        if (!row.getOrDefault("ROLE", "").equals("SECONDARY")) {
            return Optional.of(NOT_SECONDARY.text());
        }
        if (!row.getOrDefault("AVAILABILITY_MODE", "").equals("SYNCHRONOUS_COMMIT")) {
            return Optional.of(NOT_SYNCHRONOUS.text());
        }
        return row.getOrDefault("FAILOVER_READY", "").equals("1")
                && row.getOrDefault("NOT_SYNCHRONIZED", "").equals("0") ? Optional.empty()
                        : Optional.of(NOT_SYNCHRONIZED.text());
    }
}
