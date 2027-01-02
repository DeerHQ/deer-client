package deer.client.driver.sqlserver;

import static deer.client.db.catalog.CatalogSql.bracketed;
import static deer.client.db.catalog.CatalogSql.need;
import static deer.client.db.catalog.CatalogSql.one;

import deer.client.db.catalog.CatalogSql;
import deer.client.db.catalog.ServerCatalogs;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Il database T-SQL nel cloud per ciò che si fa via SQL: regole di rete, livello, consumo e repliche. */
final class SqlServerCloud implements ServerCatalogs {
    private static final Pattern ADDRESS =
            Pattern.compile("Client with IP address '([0-9a-fA-F.:]+)' is not allowed");

    @Override
    public String id() {
        return "cloud";
    }

    /** L'indirizzo rifiutato dall'errore 40615. */
    static Optional<String> blockedAddress(int code, String message) {
        if (code != 40615 || message == null) {
            return Optional.empty();
        }
        Matcher m = ADDRESS.matcher(message);
        return m.find() ? Optional.of(m.group(1)) : Optional.empty();
    }

    static String rule(String ip) {
        return "EXEC sp_set_firewall_rule @name = N'client " + ip + "', @start_ip_address = '" + ip
                + "', @end_ip_address = '" + ip + "';";
    }

    /** Vero se l'intervallo copre più di 256 indirizzi, o non si riesce a contarli. */
    static boolean broad(String start, String end) {
        long from = ipv4(start);
        long to = ipv4(end);
        return from < 0 || to < 0 || to - from > 255;
    }

    private static long ipv4(String text) {
        String[] parts = text == null ? new String[0] : text.strip().split("\\.");
        if (parts.length != 4) {
            return -1;
        }
        long out = 0;
        for (String p : parts) {
            if (!p.matches("\\d{1,3}") || Integer.parseInt(p) > 255) {
                return -1;
            }
            out = out * 256 + Integer.parseInt(p);
        }
        return out;
    }

    @Override
    public List<Page> pages() {
        return List.of(
                rules("serverRules", "sys.firewall_rules", "sys.sp_set_firewall_rule", "sys.sp_delete_firewall_rule"),
                rules("databaseRules", "sys.database_firewall_rules", "sys.sp_set_database_firewall_rule",
                        "sys.sp_delete_database_firewall_rule"),
                new Page("serviceLevel", "SELECT d.name AS [database], o.edition, o.service_objective,"
                        + " o.elastic_pool_name FROM sys.database_service_objectives o"
                        + " JOIN sys.databases d ON d.database_id = o.database_id ORDER BY 1", List.of(),
                        List.of(new Action("changeLevel", true, List.of(Field.text("level")),
                                (r, f) -> one("ALTER DATABASE " + bracketed(r.get("database"))
                                        + " MODIFY (SERVICE_OBJECTIVE = " + CatalogSql.literal(need(f, "level")) + ")"),
                                (r, f) -> "cost"))),
                new Page("usage", "SELECT end_time, avg_cpu_percent, avg_data_io_percent, avg_log_write_percent,"
                        + " avg_memory_usage_percent, max_worker_percent, max_session_percent"
                        + " FROM sys.dm_db_resource_stats ORDER BY end_time DESC", List.of(), List.of()),
                new Page("operations", "SELECT TOP 100 major_resource_id AS [database], operation, state_desc,"
                        + " percent_complete, start_time, last_modify_time, error_desc FROM sys.dm_operation_status"
                        + " ORDER BY start_time DESC", List.of(), List.of()),
                new Page("replicas", "SELECT d.name AS [database], l.partner_server, l.partner_database, l.role_desc,"
                        + " l.replication_state_desc, l.secondary_allow_connections_desc"
                        + " FROM sys.geo_replication_links l JOIN sys.databases d ON d.database_id = l.database_id",
                        List.of(), List.of(
                                new Action("addReplica", false, List.of(Field.text("database"), Field.text("server")),
                                        (r, f) -> one("ALTER DATABASE " + bracketed(need(f, "database"))
                                                + " ADD SECONDARY ON SERVER " + bracketed(need(f, "server"))),
                                        (r, f) -> "cost"),
                                new Action("removeReplica", true, List.of(),
                                        (r, f) -> one("ALTER DATABASE " + bracketed(r.get("database"))
                                                + " REMOVE SECONDARY ON SERVER "
                                                + bracketed(r.get("partner_server")))),
                                new Action("failover", true, List.of(),
                                        (r, f) -> one("ALTER DATABASE " + bracketed(r.get("database")) + " FAILOVER"),
                                        (r, f) -> "failover"))));
    }

    private static Page rules(String id, String view, String set, String delete) {
        return new Page(id, "SELECT name, start_ip_address, end_ip_address, modify_date FROM " + view + " ORDER BY 1",
                List.of(), List.of(
                        new Action("addRule", false, List.of(Field.text("name"), Field.text("startIp"),
                                Field.text("endIp")), (r, f) -> one("EXEC " + set + " @name = N"
                                        + CatalogSql.literal(need(f, "name")) + ", @start_ip_address = "
                                        + CatalogSql.literal(need(f, "startIp")) + ", @end_ip_address = "
                                        + CatalogSql.literal(need(f, "endIp"))),
                                (Map<String, String> r, Map<String, String> f) ->
                                        broad(f.get("startIp"), f.get("endIp")) ? "broad" : ""),
                        new Action("drop", true, List.of(), (r, f) -> one("EXEC " + delete + " @name = N"
                                + CatalogSql.literal(r.get("name"))))));
    }
}
