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
            new Property("AnsiNullDefault", "is_ansi_null_default_on", "ANSI_NULL_DEFAULT"),
            new Property("AnsiNullsEnabled", "is_ansi_nulls_on", "ANSI_NULLS"),
            new Property("AnsiPaddingEnabled", "is_ansi_padding_on", "ANSI_PADDING"),
            new Property("AnsiWarningsEnabled", "is_ansi_warnings_on", "ANSI_WARNINGS"),
            new Property("ArithmeticAbortEnabled", "is_arithabort_on", "ARITHABORT"),
            new Property("QuotedIdentifiersEnabled", "is_quoted_identifier_on", "QUOTED_IDENTIFIER"),
            new Property("ConcatenateNullYieldsNull", "is_concat_null_yields_null_on", "CONCAT_NULL_YIELDS_NULL"),
            new Property("NumericRoundAbortEnabled", "is_numeric_roundabort_on", "NUMERIC_ROUNDABORT"),
            new Property("RecursiveTriggersEnabled", "is_recursive_triggers_on", "RECURSIVE_TRIGGERS"),
            new Property("CloseCursorsOnCommitEnabled", "is_cursor_close_on_commit_on", "CURSOR_CLOSE_ON_COMMIT"),
            new Property("DatabaseOwnershipChaining", "is_db_chaining_on", "DB_CHAINING"),
            new Property("IsReadCommittedSnapshotOn", "is_read_committed_snapshot_on", ""),
            new Property("BrokerEnabled", "is_broker_enabled", ""),
            new Property("EncryptionEnabled", "is_encrypted", ""),
            new Property("ReadOnly", "is_read_only", ""),
            new Property("Trustworthy", "is_trustworthy_on", "TRUSTWORTHY"),
            new Property("PageVerify", "page_verify_option_desc", "PAGE_VERIFY"),
            new Property("RecoveryModel", "recovery_model_desc", "RECOVERY"),
            new Property("CompatibilityLevel", "compatibility_level", "COMPATIBILITY_LEVEL"),
            new Property("Collation", "collation_name", ""),
            new Property("Name", "name", ""));

    /** Le proprietà del facet dell'area di superficie, con il nome dell'opzione di sp_configure. */
    private static final Map<String, String> SERVER = Map.of(
            "AdHocRemoteQueriesEnabled", "Ad Hoc Distributed Queries", "ClrIntegrationEnabled", "clr enabled",
            "DatabaseMailEnabled", "Database Mail XPs", "OleAutomationEnabled", "Ole Automation Procedures",
            "XPCmdShellEnabled", "xp_cmdshell", "RemoteDacEnabled", "remote admin connections");

    private static final String MODULE = "OBJECTPROPERTY(o.object_id, 'ExecIsAnsiNullsOn') AS AnsiNullsStatus, "
            + "OBJECTPROPERTY(o.object_id, 'ExecIsQuotedIdentOn') AS QuotedIdentifierStatus, "
            + "OBJECTPROPERTY(o.object_id, 'IsSchemaBound') AS IsSchemaBound, "
            + "OBJECTPROPERTY(o.object_id, 'IsEncrypted') AS IsEncrypted";

    /** Per tipo di destinazione: vista di catalogo e proprietà oltre a nome e schema. */
    private static final Map<String, String[]> OBJECTS = Map.of(
            "Server/Database/Table", new String[] {"sys.tables",
                    "OBJECTPROPERTY(o.object_id, 'TableHasClustIndex') AS HasClusteredIndex, "
                            + "OBJECTPROPERTY(o.object_id, 'TableHasPrimaryKey') AS HasPrimaryKey"},
            "Server/Database/View", new String[] {"sys.views", MODULE},
            "Server/Database/StoredProcedure", new String[] {"sys.procedures", MODULE});

    private static final String DATABASES = "Server/Database";
    private static final String LOGINS = "Server/Login";

    /** Un filtro sulle destinazioni: il livello a cui vale e la condizione, come la conserva msdb. */
    private record Filter(String level, String expression) {}

    private record Policy(String name, String expression, String target, List<Filter> filters) {}

    private record Target(String name, String database, Map<String, String> properties) {}

    @Override
    public List<Result> evaluate(Connection connection) throws SQLException {
        Map<Integer, List<Filter>> levels = new LinkedHashMap<>();
        try (Statement s = connection.createStatement(); ResultSet rs = s.executeQuery("SELECT l.target_set_id, "
                + "l.type_skeleton, CAST(c.expression AS nvarchar(max)) FROM msdb.dbo.syspolicy_target_set_levels l "
                + "JOIN msdb.dbo.syspolicy_conditions c ON c.condition_id = l.condition_id")) {
            while (rs.next()) {
                levels.computeIfAbsent(rs.getInt(1), k -> new ArrayList<>())
                        .add(new Filter(rs.getString(2), rs.getString(3)));
            }
        }
        List<Policy> policies = new ArrayList<>();
        try (Statement s = connection.createStatement(); ResultSet rs = s.executeQuery("SELECT p.name, "
                + "CAST(c.expression AS nvarchar(max)), t.type_skeleton, t.target_set_id, "
                + "CAST(r.expression AS nvarchar(max)) FROM msdb.dbo.syspolicy_policies p "
                + "JOIN msdb.dbo.syspolicy_conditions c ON c.condition_id = p.condition_id "
                + "LEFT JOIN msdb.dbo.syspolicy_conditions r ON r.condition_id = p.root_condition_id "
                + "LEFT JOIN msdb.dbo.syspolicy_target_sets t ON t.object_set_id = p.object_set_id "
                + "AND t.enabled = 1 WHERE p.is_system = 0 ORDER BY 1, 3")) {
            while (rs.next()) {
                List<Filter> filters = new ArrayList<>(levels.getOrDefault(rs.getInt(4), List.of()));
                if (rs.getString(5) != null) {
                    filters.add(new Filter("Server", rs.getString(5)));
                }
                policies.add(new Policy(rs.getString(1), rs.getString(2), rs.getString(3), filters));
            }
        }
        Map<String, List<Target>> read = new LinkedHashMap<>();
        List<Result> out = new ArrayList<>();
        for (Policy p : policies) {
            var term = SqlServerPolicyExpression.parse(p.expression());
            String expected = term.map(SqlServerPolicyExpression::text).orElse("");
            String kind = p.target() == null ? "" : p.target();
            if (term.isEmpty() || !kind.equals("Server") && !kind.equals(LOGINS) && !kind.equals(DATABASES)
                    && !OBJECTS.containsKey(kind)) {
                out.add(skipped(p.name(), kind, expected, ToolText.PBM_UNSUPPORTED.text()));
                continue;
            }
            for (Target t : targets(connection, kind, read)) {
                Optional<Boolean> inside = Optional.of(true);
                for (Filter f : p.filters()) {
                    Target at = f.level().equals(kind) ? t
                            : f.level().equals("Server") ? targets(connection, "Server", read).getFirst()
                            : f.level().equals(DATABASES) ? targets(connection, DATABASES, read).stream()
                                    .filter(d -> d.name().equals(t.database())).findFirst().orElse(null)
                            : null;
                    inside = at == null ? Optional.empty() : SqlServerPolicyExpression.parse(f.expression())
                            .flatMap(x -> SqlServerPolicyExpression.evaluate(x, at.properties()));
                    if (!inside.orElse(false)) {
                        break;
                    }
                }
                if (inside.isEmpty()) {
                    out.add(skipped(p.name(), t.name(), expected, ToolText.PBM_FILTERED.text()));
                    continue;
                }
                if (!inside.get()) {
                    continue;
                }
                Optional<Boolean> ok = SqlServerPolicyExpression.evaluate(term.get(), t.properties());
                if (ok.isEmpty()) {
                    out.add(skipped(p.name(), t.name(), expected, ToolText.PBM_UNSUPPORTED.text()));
                } else {
                    String fix = ok.get() ? "" : kind.equals(DATABASES) ? fix(t.database(), term.get())
                            : kind.equals("Server") ? serverFix(term.get())
                            : kind.equals(LOGINS) ? loginFix(t.name(), term.get()) : "";
                    out.add(new Result(p.name(), t.name(), ok.get() ? Outcome.OK : Outcome.OUT_OF_POLICY, expected,
                            found(term.get(), t.properties()), fix, null));
                }
            }
        }
        return out;
    }

    private static List<Target> targets(Connection connection, String kind, Map<String, List<Target>> read)
            throws SQLException {
        List<Target> found = read.get(kind);
        if (found == null) {
            found = kind.equals(DATABASES) ? databases(connection) : kind.equals("Server") ? server(connection)
                    : kind.equals(LOGINS) ? logins(connection) : objects(connection, OBJECTS.get(kind));
            read.put(kind, found);
        }
        return found;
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

    private static List<Target> objects(Connection connection, String[] kind) throws SQLException {
        List<Target> out = new ArrayList<>();
        try (Statement s = connection.createStatement(); ResultSet rs = s.executeQuery("SELECT DB_NAME() AS Db, "
                + "SCHEMA_NAME(o.schema_id) AS [Schema], o.name AS Name, " + kind[1] + " FROM " + kind[0]
                + " o WHERE o.is_ms_shipped = 0 ORDER BY 2, 3")) {
            while (rs.next()) {
                out.add(new Target(rs.getString(1) + "." + rs.getString(2) + "." + rs.getString(3), rs.getString(1),
                        properties(rs, 2)));
            }
        }
        return out;
    }

    private static List<Target> logins(Connection connection) throws SQLException {
        List<Target> out = new ArrayList<>();
        try (Statement s = connection.createStatement(); ResultSet rs = s.executeQuery("SELECT name AS Name, "
                + "is_disabled AS IsDisabled, is_policy_checked AS PasswordPolicyEnforced, is_expiration_checked "
                + "AS PasswordExpirationEnabled FROM sys.sql_logins WHERE name NOT LIKE '##%' ORDER BY name")) {
            while (rs.next()) {
                out.add(new Target(rs.getString(1), "", properties(rs, 1)));
            }
        }
        return out;
    }

    private static List<Target> server(Connection connection) throws SQLException {
        Map<String, String> values = new LinkedHashMap<>();
        try (Statement s = connection.createStatement(); ResultSet rs = s.executeQuery(
                "SELECT @@SERVERNAME, name, CAST(value_in_use AS int) FROM sys.configurations")) {
            while (rs.next()) {
                String name = rs.getString(2);
                int value = rs.getInt(3);
                values.put("Name", rs.getString(1));
                SERVER.forEach((property, option) -> {
                    if (option.equalsIgnoreCase(name)) {
                        values.put(property, String.valueOf(value == 1));
                    }
                });
            }
        }
        return List.of(new Target(String.valueOf(values.get("Name")), "", values));
    }

    /** I valori dalla colonna data in poi, con il nome della colonna; gli 0 e 1 delle proprietà sono falso e vero. */
    private static Map<String, String> properties(ResultSet rs, int from) throws SQLException {
        Map<String, String> values = new LinkedHashMap<>();
        var meta = rs.getMetaData();
        for (int c = from; c <= meta.getColumnCount(); c++) {
            Object value = rs.getObject(c);
            String name = meta.getColumnLabel(c);
            if (value != null) {
                values.put(name, value instanceof Boolean b ? b.toString()
                        : value instanceof Number n && !name.equals("Name") ? String.valueOf(n.intValue() == 1)
                                : value.toString());
            }
        }
        values.put("@Name", values.get("Name"));
        return values;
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

    /** La proprietà e il valore di un'uguaglianza semplice con vero o falso. */
    private static Optional<Map.Entry<String, Boolean>> flag(SqlServerPolicyExpression.Term term) {
        if (term instanceof SqlServerPolicyExpression.Term.Op op && op.type().equals("EQ")
                && op.operands().getFirst() instanceof SqlServerPolicyExpression.Term.Attribute a
                && op.operands().getLast() instanceof SqlServerPolicyExpression.Term.Value v
                && (v.text().equalsIgnoreCase("true") || v.text().equalsIgnoreCase("false"))) {
            return Optional.of(Map.entry(a.name(), Boolean.parseBoolean(v.text())));
        }
        return Optional.empty();
    }

    static String serverFix(SqlServerPolicyExpression.Term term) {
        return flag(term).filter(f -> SERVER.containsKey(f.getKey()))
                .map(f -> "EXEC sys.sp_configure N'show advanced options', 1; RECONFIGURE; EXEC sys.sp_configure N'"
                        + SERVER.get(f.getKey()) + "', " + (f.getValue() ? 1 : 0) + "; RECONFIGURE;")
                .orElse("");
    }

    static String loginFix(String login, SqlServerPolicyExpression.Term term) {
        String head = "ALTER LOGIN [" + login.replace("]", "]]") + "] ";
        return flag(term).map(f -> switch (f.getKey()) {
            case "IsDisabled" -> head + (f.getValue() ? "DISABLE;" : "ENABLE;");
            case "PasswordPolicyEnforced" -> head + "WITH CHECK_POLICY = " + onOff(f.getValue()) + ";";
            case "PasswordExpirationEnabled" -> head + "WITH CHECK_EXPIRATION = " + onOff(f.getValue()) + ";";
            default -> "";
        }).orElse("");
    }

    private static String onOff(boolean value) {
        return value ? "ON" : "OFF";
    }

    private static String onOff(String value) {
        return value.equals("TRUE") ? "ON" : "OFF";
    }
}
