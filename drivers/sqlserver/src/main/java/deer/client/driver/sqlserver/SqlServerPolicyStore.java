package deer.client.driver.sqlserver;

import deer.client.core.Explanation;
import deer.client.db.admin.PolicyStore;
import deer.client.db.admin.ToolText;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Valuta i criteri sui database dell'istanza e su tabelle, viste e procedure del database collegato. */
final class SqlServerPolicyStore implements PolicyStore {
    private final SqlServerPlugin plugin;

    SqlServerPolicyStore(SqlServerPlugin plugin) {
        this.plugin = plugin;
    }

    /** Proprietà del facet, colonna di sys.databases, opzione di ALTER DATABASE che la corregge. */
    private record Property(String name, String column, String option) {}

    private static final List<Property> DATABASE = List.of(
            new Property("AutoClose", "is_auto_close_on", "AUTO_CLOSE"),
            new Property("AutoShrink", "is_auto_shrink_on", "AUTO_SHRINK"),
            new Property("AutoCreateStatisticsEnabled", "is_auto_create_stats_on", "AUTO_CREATE_STATISTICS"),
            new Property("AutoUpdateStatisticsEnabled", "is_auto_update_stats_on", "AUTO_UPDATE_STATISTICS"),
            new Property("AutoUpdateStatisticsAsync", "is_auto_update_stats_async_on",
                    "AUTO_UPDATE_STATISTICS_ASYNC"),
            new Property("ReadOnly", "is_read_only", ""),
            new Property("Trustworthy", "is_trustworthy_on", "TRUSTWORTHY"),
            new Property("PageVerify", "page_verify_option_desc", "PAGE_VERIFY"),
            new Property("RecoveryModel", "recovery_model_desc", "RECOVERY"),
            new Property("CompatibilityLevel", "compatibility_level", "COMPATIBILITY_LEVEL"),
            new Property("Collation", "collation_name", ""),
            new Property("Name", "name", ""));

    private static final Map<String, String> OBJECTS = Map.of("Server/Database/Table", "sys.tables",
            "Server/Database/View", "sys.views", "Server/Database/StoredProcedure", "sys.procedures");

    private record Policy(String name, String expression, String target, boolean filtered) {}

    private record Target(String name, String database, Map<String, String> properties) {}

    @Override
    public List<Result> evaluate(Connection connection) throws SQLException {
        List<Policy> policies = new ArrayList<>();
        try (Statement s = connection.createStatement(); ResultSet rs = s.executeQuery("SELECT p.name, "
                + "CAST(c.expression AS nvarchar(max)), t.type_skeleton, CASE WHEN p.root_condition_id IS NOT NULL "
                + "OR EXISTS (SELECT 1 FROM msdb.dbo.syspolicy_target_set_levels l WHERE l.target_set_id = "
                + "t.target_set_id AND l.condition_id IS NOT NULL) THEN 1 ELSE 0 END "
                + "FROM msdb.dbo.syspolicy_policies p JOIN msdb.dbo.syspolicy_conditions c ON c.condition_id = "
                + "p.condition_id LEFT JOIN msdb.dbo.syspolicy_target_sets t ON t.object_set_id = p.object_set_id "
                + "AND t.enabled = 1 WHERE p.is_system = 0 ORDER BY 1, 3")) {
            while (rs.next()) {
                policies.add(new Policy(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4) == 1));
            }
        }
        Map<String, List<Target>> read = new LinkedHashMap<>();
        List<Result> out = new ArrayList<>();
        for (Policy p : policies) {
            var term = SqlServerPolicyExpression.parse(p.expression());
            String expected = term.map(SqlServerPolicyExpression::text).orElse("");
            boolean databases = "Server/Database".equals(p.target());
            if (p.filtered() || term.isEmpty() || p.target() == null
                    || !databases && !OBJECTS.containsKey(p.target())) {
                out.add(skipped(p.name(), p.target(), expected, p.filtered() ? ToolText.PBM_FILTERED.text()
                        : ToolText.PBM_UNSUPPORTED.text()));
                continue;
            }
            List<Target> targets = read.get(p.target());
            if (targets == null) {
                targets = databases ? databases(connection) : objects(connection, OBJECTS.get(p.target()));
                read.put(p.target(), targets);
            }
            for (Target t : targets) {
                Optional<Boolean> ok = SqlServerPolicyExpression.evaluate(term.get(), t.properties());
                if (ok.isEmpty()) {
                    out.add(skipped(p.name(), t.name(), expected, ToolText.PBM_UNSUPPORTED.text()));
                } else {
                    out.add(new Result(p.name(), t.name(), ok.get() ? Outcome.OK : Outcome.OUT_OF_POLICY, expected,
                            found(term.get(), t.properties()),
                            ok.get() || !databases ? "" : fix(t.database(), term.get()), null));
                }
            }
        }
        return out;
    }

    private static Result skipped(String policy, String target, String expected, Explanation reason) {
        return new Result(policy, target == null ? "" : target, Outcome.NOT_EVALUATED, expected, "", "", reason);
    }

    private static List<Target> databases(Connection connection) throws SQLException {
        List<Target> out = new ArrayList<>();
        String columns = String.join(", ", DATABASE.stream().map(Property::column).toList());
        try (Statement s = connection.createStatement(); ResultSet rs = s.executeQuery("SELECT " + columns
                + " FROM sys.databases WHERE database_id > 4 AND state = 0 ORDER BY name")) {
            while (rs.next()) {
                Map<String, String> values = new LinkedHashMap<>();
                for (Property p : DATABASE) {
                    Object value = rs.getObject(p.column());
                    if (value != null) {
                        values.put(p.name(), value instanceof Boolean b ? b.toString() : value.toString());
                    }
                }
                values.put("@Name", values.get("Name"));
                out.add(new Target(values.get("Name"), values.get("Name"), values));
            }
        }
        return out;
    }

    private static List<Target> objects(Connection connection, String view) throws SQLException {
        List<Target> out = new ArrayList<>();
        try (Statement s = connection.createStatement(); ResultSet rs = s.executeQuery("SELECT DB_NAME(), "
                + "SCHEMA_NAME(schema_id), name FROM " + view + " WHERE is_ms_shipped = 0 ORDER BY 2, 3")) {
            while (rs.next()) {
                out.add(new Target(rs.getString(1) + "." + rs.getString(2) + "." + rs.getString(3), rs.getString(1),
                        Map.of("Name", rs.getString(3), "Schema", rs.getString(2))));
            }
        }
        return out;
    }

    private static String found(SqlServerPolicyExpression.Term term, Map<String, String> properties) {
        return switch (term) {
            case SqlServerPolicyExpression.Term.Attribute a -> a.name() + " = " + properties.get(a.name());
            case SqlServerPolicyExpression.Term.Value v -> "";
            case SqlServerPolicyExpression.Term.Op op -> String.join(", ", op.operands().stream()
                    .map(t -> found(t, properties)).filter(t -> !t.isEmpty()).distinct().toList());
        };
    }

    /** Solo per un'uguaglianza semplice con una proprietà che ALTER DATABASE sa impostare. */
    String fix(String database, SqlServerPolicyExpression.Term term) {
        if (!(term instanceof SqlServerPolicyExpression.Term.Op op) || !op.type().equals("EQ")
                || !(op.operands().getFirst() instanceof SqlServerPolicyExpression.Term.Attribute a)
                || !(op.operands().getLast() instanceof SqlServerPolicyExpression.Term.Value v)) {
            return "";
        }
        Property p = DATABASE.stream().filter(x -> x.name().equals(a.name())).findFirst().orElse(null);
        if (p == null || p.option().isEmpty() || !v.text().matches("[A-Za-z_]*\\d*")) {
            return "";
        }
        String head = "ALTER DATABASE " + plugin.quoteIdentifier(database) + " SET ";
        String value = v.text().toUpperCase(java.util.Locale.ROOT).replace("_", "");
        return switch (p.option()) {
            case "TRUSTWORTHY" -> head + "TRUSTWORTHY " + onOff(value) + ";";
            case "RECOVERY" -> head + "RECOVERY " + (value.equals("BULKLOGGED") ? "BULK_LOGGED" : value) + ";";
            case "PAGE_VERIFY" -> head + "PAGE_VERIFY "
                    + (value.equals("TORNPAGEDETECTION") ? "TORN_PAGE_DETECTION" : value) + ";";
            case "COMPATIBILITY_LEVEL" -> head + "COMPATIBILITY_LEVEL = " + value.replace("VERSION", "") + ";";
            default -> head + p.option() + " " + onOff(value) + ";";
        };
    }

    private static String onOff(String value) {
        return value.equals("TRUE") ? "ON" : "OFF";
    }
}
