package deer.client.driver.mysql;

import java.util.Map;
import java.util.HashMap;
import deer.client.db.admin.Securable;
import deer.client.db.admin.PermissionList;
import deer.client.db.admin.PermissionLevel;
import deer.client.db.admin.PermissionAction;
import deer.client.db.admin.Permission;
import deer.client.db.DbText;
import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.DbProblem;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.admin.IndexUsage;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.MaintenanceScope;
import deer.client.db.admin.MaintenanceTask;
import deer.client.db.admin.ObjectPrivilege;
import deer.client.db.admin.PartitionSupport;
import deer.client.db.admin.RoleFeatures;
import deer.client.db.admin.RoleInfo;
import deer.client.db.admin.RoleOption;
import deer.client.db.admin.RoleSpec;
import deer.client.db.admin.QueryHistory;
import deer.client.db.admin.SlowQueries;
import deer.client.db.admin.UnusedIndexes;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * L'amministrazione di MySQL e MariaDB: account {@code 'utente'@'host'} e
 * ruoli, privilegi da {@code mysql.tables_priv}, {@code OPTIMIZE},
 * {@code ANALYZE}, {@code CHECK} e {@code REPAIR TABLE}, partizioni da
 * {@code information_schema.PARTITIONS}, indici inutilizzati dallo schema
 * {@code sys} e query lente da {@code performance_schema}. Le differenze di
 * MariaDB stanno nei ruoli: si scrivono senza host e i membri stanno in
 * {@code mysql.roles_mapping}.
 */
final class MySqlAdmin implements AdminDialect {
    /** Come si legge un account bloccato: {@code Y} in MySQL, un valore JSON in MariaDB. */
    private static final Set<String> LOCKED = Set.of("Y", "1", "TRUE");

    private final MySqlFamilyPlugin plugin;
    private final boolean mariadb;

    MySqlAdmin(MySqlFamilyPlugin plugin, boolean mariadb) {
        this.plugin = plugin;
        this.mariadb = mariadb;
    }

    private String q(String identifier) {
        return plugin.quoteIdentifier(identifier);
    }

    /** {@code 'utente'@'host'}; un ruolo di MariaDB è solo il nome. */
    String account(String name, String host) {
        if (host == null || host.isEmpty()) {
            return mariadb ? plugin.stringLiteral(name) : plugin.stringLiteral(name) + "@" + plugin.stringLiteral("%");
        }
        return plugin.stringLiteral(name) + "@" + plugin.stringLiteral(host);
    }

    private String account(RoleInfo r) {
        return account(r.name(), r.canLogin() || !mariadb ? hostOf(r.host()) : "");
    }

    private static String hostOf(String host) {
        return host == null || host.isEmpty() ? "%" : host;
    }

    // ------------------------------------------------------------------ utenti e ruoli

    @Override
    public boolean supportsRoles() {
        return true;
    }

    @Override
    public RoleFeatures roleFeatures() {
        return new RoleFeatures(true, false, true, true, true, true,
                MySqlText.ROLE_NOTE.text());
    }

    @Override
    public List<RoleOption> roleOptions() {
        return List.of(
                new RoleOption("ACCOUNT LOCK", DbText.ACCOUNT_LOCKED.text(), MySqlText.ACCOUNT_LOCKED_HELP.text()),
                new RoleOption("PASSWORD EXPIRE", DbText.PASSWORD_EXPIRED.text(), DbText.PASSWORD_EXPIRED_HELP.text()));
    }

    @Override
    public List<RoleInfo> roles(Connection connection) throws SQLException {
        Set<String> roleNames = new LinkedHashSet<>();
        if (!mariadb) {
            try (var st = connection.createStatement(); ResultSet rs = st.executeQuery(
                    "SELECT DISTINCT FROM_USER, FROM_HOST FROM mysql.role_edges")) {
                while (rs.next()) {
                    roleNames.add(rs.getString(1) + "@" + rs.getString(2));
                }
            }
        }
        List<RoleInfo> out = new ArrayList<>();
        // MariaDB non ha la colonna account_locked: il blocco sta nel JSON di mysql.global_priv. I valori si
        // confrontano qui: mysql.user è una vista, e un confronto con un testo della sessione fallisce se le
        // due collation sono diverse.
        // MySQL non distingue un ruolo da un utente finché nessuno ne è membro: CREATE ROLE fa un account
        // bloccato, scaduto e senza password.
        String sql = mariadb
                ? "SELECT u.User, u.Host, JSON_VALUE(g.Priv, '$.account_locked'), "
                        + "u.password_expired, u.max_user_connections, u.is_role FROM mysql.user u "
                        + "LEFT JOIN mysql.global_priv g ON g.User = u.User AND g.Host = u.Host ORDER BY 1, 2"
                : "SELECT User, Host, account_locked, password_expired, max_user_connections, "
                        + "IF(account_locked = 'Y' AND password_expired = 'Y' "
                        + "AND COALESCE(authentication_string, '') = '', 'Y', 'N') "
                        + "FROM mysql.user ORDER BY 1, 2";
        try (var st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                String user = rs.getString(1);
                String host = rs.getString(2);
                boolean role = "Y".equalsIgnoreCase(rs.getString(6)) || roleNames.contains(user + "@" + host);
                Set<String> options = new LinkedHashSet<>();
                if (LOCKED.contains(String.valueOf(rs.getString(3)).toUpperCase(Locale.ROOT)) && !role) {
                    options.add("ACCOUNT LOCK");
                }
                if ("Y".equalsIgnoreCase(rs.getString(4)) && !role) {
                    options.add("PASSWORD EXPIRE");
                }
                int max = rs.getInt(5);
                out.add(new RoleInfo(user, mariadb && role ? "" : host, !role, options, "", max == 0 ? -1 : max,
                        memberOf(connection, user, host)));
            }
        }
        return out;
    }

    private List<String> memberOf(Connection c, String user, String host) throws SQLException {
        String sql = mariadb ? "SELECT Role FROM mysql.roles_mapping WHERE User = ? AND Host = ? ORDER BY 1"
                : "SELECT CONCAT(FROM_USER, '@', FROM_HOST) FROM mysql.role_edges WHERE TO_USER = ? AND TO_HOST = ? "
                        + "ORDER BY 1";
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, user);
            ps.setString(2, host);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
            }
        }
        return out;
    }

    /** Un ruolo scritto {@code nome@host} (o solo {@code nome}) come account. */
    private String roleAccount(String role) {
        int at = role.lastIndexOf('@');
        if (mariadb) {
            return plugin.stringLiteral(at < 0 ? role : role.substring(0, at));
        }
        return at < 0 ? account(role, "%") : account(role.substring(0, at), role.substring(at + 1));
    }

    @Override
    public List<AdminStatement> createRole(RoleSpec spec) {
        check(spec);
        List<AdminStatement> out = new ArrayList<>();
        String who = spec.canLogin() ? account(spec.name(), hostOf(spec.host()))
                : account(spec.name(), mariadb ? "" : hostOf(spec.host()));
        if (!spec.canLogin()) {
            out.add(AdminStatement.of("CREATE ROLE " + who + ";"));
        } else {
            if (!spec.hasPassword()) {
                throw new ExplainedArgumentException(Explanation.of(DbProblem.PASSWORD_REQUIRED));
            }
            StringBuilder tail = new StringBuilder();
            if (spec.connectionLimit() > 0) {
                tail.append(" WITH MAX_USER_CONNECTIONS ").append(spec.connectionLimit());
            }
            if (spec.options().contains("PASSWORD EXPIRE")) {
                tail.append(" PASSWORD EXPIRE");
            }
            if (spec.options().contains("ACCOUNT LOCK")) {
                tail.append(" ACCOUNT LOCK");
            }
            out.add(withPassword("CREATE USER " + who, " IDENTIFIED BY ", tail + ";", spec));
        }
        for (String r : spec.memberOf()) {
            out.add(AdminStatement.of("GRANT " + roleAccount(r) + " TO " + who + ";"));
        }
        return out;
    }

    @Override
    public List<AdminStatement> alterRole(RoleInfo current, RoleSpec wanted) {
        check(wanted);
        List<AdminStatement> out = new ArrayList<>();
        String who = account(current);
        if (!wanted.name().equals(current.name()) || current.canLogin() && !hostOf(wanted.host())
                .equals(hostOf(current.host()))) {
            String renamed = current.canLogin() ? account(wanted.name(), hostOf(wanted.host()))
                    : account(wanted.name(), mariadb ? "" : hostOf(current.host()));
            out.add(AdminStatement.of("RENAME USER " + who + " TO " + renamed + ";"));
            who = renamed;
        }
        if (current.canLogin()) {
            List<String> parts = new ArrayList<>();
            int limit = Math.max(0, wanted.connectionLimit());
            if (limit != Math.max(0, current.connectionLimit())) {
                parts.add("WITH MAX_USER_CONNECTIONS " + limit);
            }
            if (wanted.options().contains("PASSWORD EXPIRE") && !current.options().contains("PASSWORD EXPIRE")) {
                parts.add("PASSWORD EXPIRE");
            }
            boolean lock = wanted.options().contains("ACCOUNT LOCK");
            if (lock != current.options().contains("ACCOUNT LOCK")) {
                parts.add(lock ? "ACCOUNT LOCK" : "ACCOUNT UNLOCK");
            }
            if (wanted.hasPassword()) {
                out.add(withPassword("ALTER USER " + who, " IDENTIFIED BY ",
                        (parts.isEmpty() ? "" : " " + String.join(" ", parts)) + ";", wanted));
            } else if (!parts.isEmpty()) {
                out.add(AdminStatement.of("ALTER USER " + who + " " + String.join(" ", parts) + ";"));
            }
        }
        for (String r : wanted.memberOf()) {
            if (!current.memberOf().contains(r)) {
                out.add(AdminStatement.of("GRANT " + roleAccount(r) + " TO " + who + ";"));
            }
        }
        for (String r : current.memberOf()) {
            if (!wanted.memberOf().contains(r)) {
                out.add(AdminStatement.of("REVOKE " + roleAccount(r) + " FROM " + who + ";"));
            }
        }
        return out;
    }

    @Override
    public List<AdminStatement> dropRole(RoleInfo role) {
        return List.of(AdminStatement.of((role.canLogin() ? "DROP USER " : "DROP ROLE ") + account(role) + ";"));
    }

    private AdminStatement withPassword(String head, String by, String tail, RoleSpec spec) {
        char[] pw = spec.password().chars();
        try {
            String clear = new String(pw);
            String literal = plugin.stringLiteral(clear);
            return new AdminStatement(head + by + literal + tail, head + by + "'" + AdminStatement.MASK + "'" + tail,
                    List.of(literal, clear));
        } finally {
            java.util.Arrays.fill(pw, '\0');
        }
    }

    private static void check(RoleSpec spec) {
        if (spec.name().isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.NAME_REQUIRED));
        }
    }

    // ------------------------------------------------------------------ privilegi

    @Override
    public List<String> tablePrivileges() {
        return List.of("SELECT", "INSERT", "UPDATE", "DELETE", "ALTER", "INDEX", "DROP", "TRIGGER", "REFERENCES");
    }

    /** Da {@code mysql.tables_priv}, dove {@code Table_priv} è un insieme come {@code Select,Insert}. */
    @Override
    public List<ObjectPrivilege> privilegesOf(Connection connection, String catalog, String schema, RoleInfo role)
            throws SQLException {
        List<ObjectPrivilege> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT Table_name, Table_priv FROM mysql.tables_priv "
                + "WHERE Db = ? AND User = ? AND Host = ? ORDER BY 1")) {
            ps.setString(1, catalog != null ? catalog : schema);
            ps.setString(2, role.name());
            ps.setString(3, role.host());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String set = rs.getString(2);
                    if (set == null) {
                        continue;
                    }
                    for (String p : set.split(",")) {
                        if (!p.isBlank()) {
                            out.add(new ObjectPrivilege(rs.getString(1), p.strip().toUpperCase(Locale.ROOT)));
                        }
                    }
                }
            }
        }
        return out;
    }

    @Override
    public AdminStatement grant(MetaNode object, String privilege, RoleInfo grantee) {
        return AdminStatement.of("GRANT " + privilege(privilege) + " ON " + plugin.qualified(object) + " TO "
                + account(grantee) + ";");
    }

    @Override
    public AdminStatement revoke(MetaNode object, String privilege, RoleInfo grantee) {
        return AdminStatement.of("REVOKE " + privilege(privilege) + " ON " + plugin.qualified(object) + " FROM "
                + account(grantee) + ";");
    }

    private String privilege(String p) {
        if (!tablePrivileges().contains(p)) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.UNKNOWN_PRIVILEGE, p));
        }
        return p;
    }

    // ------------------------------------------------------------------ permessi effettivi

    @Override
    public String grantee(RoleInfo role) {
        return mariadb && !role.canLogin() ? role.name() : role.name() + "@" + hostOf(role.host());
    }

    /** «DATABASE» sono i privilegi globali ({@code *.*}), «SCHEMA» quelli di un database. */
    @Override
    public List<PermissionLevel> permissionLevels() {
        return List.of(PermissionLevel.DATABASE, PermissionLevel.SCHEMA, PermissionLevel.OBJECT,
                PermissionLevel.COLUMN, PermissionLevel.ROUTINE);
    }

    @Override
    public List<String> privileges(PermissionLevel level) {
        return switch (level) {
            case DATABASE -> List.of("SELECT", "INSERT", "UPDATE", "DELETE", "CREATE", "DROP", "ALTER", "EXECUTE",
                    "PROCESS", "RELOAD", "FILE", "CREATE USER", "SHOW DATABASES", "SUPER", "SHUTDOWN");
            case SCHEMA -> List.of("SELECT", "INSERT", "UPDATE", "DELETE", "CREATE", "DROP", "ALTER", "INDEX",
                    "EXECUTE", "CREATE VIEW", "CREATE ROUTINE", "ALTER ROUTINE", "TRIGGER", "REFERENCES", "EVENT");
            case OBJECT -> tablePrivileges();
            case COLUMN -> List.of("SELECT", "INSERT", "UPDATE", "REFERENCES");
            case ROUTINE -> List.of("EXECUTE", "ALTER ROUTINE", "FUNCTION EXECUTE", "FUNCTION ALTER ROUTINE");
            default -> List.of();
        };
    }

    @Override
    public boolean powerful(String privilege) {
        return Set.of("SUPER", "FILE", "SHUTDOWN", "CREATE USER").contains(privilege);
    }

    @Override
    public PermissionList permissions(Connection connection) throws SQLException {
        List<Permission> out = new ArrayList<>();
        information(connection, out, "USER_PRIVILEGES", "'', '', ''", PermissionLevel.DATABASE);
        information(connection, out, "SCHEMA_PRIVILEGES", "TABLE_SCHEMA, '', ''", PermissionLevel.SCHEMA);
        information(connection, out, "TABLE_PRIVILEGES", "TABLE_SCHEMA, TABLE_NAME, ''", PermissionLevel.OBJECT);
        information(connection, out, "COLUMN_PRIVILEGES", "TABLE_SCHEMA, TABLE_NAME, COLUMN_NAME",
                PermissionLevel.COLUMN);
        Map<String, List<String>> memberships = new HashMap<>();
        boolean complete = false;
        try (var st = connection.createStatement()) {
            try (ResultSet rs = st.executeQuery("SELECT User, Host, Db, Routine_name, Routine_type, Proc_priv "
                    + "FROM mysql.procs_priv")) {
                while (rs.next()) {
                    String who = mariadb && rs.getString(2).isEmpty() ? rs.getString(1)
                            : rs.getString(1) + "@" + rs.getString(2);
                    Securable on = new Securable(PermissionLevel.ROUTINE, rs.getString(3), rs.getString(4), "");
                    String prefix = "FUNCTION".equalsIgnoreCase(rs.getString(5)) ? "FUNCTION " : "";
                    String set = String.valueOf(rs.getString(6)).toUpperCase(Locale.ROOT);
                    for (String p : List.of("EXECUTE", "ALTER ROUTINE")) {
                        if (set.contains(p)) {
                            out.add(new Permission(who, on, prefix + p, false, set.contains("GRANT"), ""));
                        }
                    }
                }
            }
            String members = mariadb ? "SELECT CONCAT(User, '@', Host), Role FROM mysql.roles_mapping"
                    : "SELECT CONCAT(TO_USER, '@', TO_HOST), CONCAT(FROM_USER, '@', FROM_HOST) FROM mysql.role_edges";
            try (ResultSet rs = st.executeQuery(members)) {
                while (rs.next()) {
                    // Un ruolo di MariaDB membro di un altro ha l'host vuoto.
                    String who = rs.getString(1).endsWith("@") ? rs.getString(1).substring(0,
                            rs.getString(1).length() - 1) : rs.getString(1);
                    memberships.computeIfAbsent(who, k -> new ArrayList<>()).add(rs.getString(2));
                }
            }
            complete = true;
        } catch (SQLException e) {
            // Senza lettura sullo schema mysql il server mostra solo i permessi propri: l'elenco è parziale.
        }
        return new PermissionList(out, memberships, complete);
    }

    private void information(Connection connection, List<Permission> out, String view, String columns,
            PermissionLevel level) throws SQLException {
        try (var st = connection.createStatement(); ResultSet rs = st.executeQuery("SELECT GRANTEE, PRIVILEGE_TYPE, "
                + "IS_GRANTABLE, " + columns + " FROM information_schema." + view
                + " WHERE PRIVILEGE_TYPE <> 'USAGE'")) {
            while (rs.next()) {
                out.add(new Permission(grantee(rs.getString(1)),
                        new Securable(level, rs.getString(4), rs.getString(5), rs.getString(6)), rs.getString(2),
                        false, "YES".equalsIgnoreCase(rs.getString(3)), ""));
            }
        }
    }

    /** {@code 'utente'@'host'} diventa {@code utente@host}; un ruolo di MariaDB resta il solo nome. */
    static String grantee(String quoted) {
        int at = quoted.lastIndexOf("'@'");
        if (at < 0) {
            return quoted.replace("'", "");
        }
        String user = quoted.substring(1, at);
        String host = quoted.substring(at + 3, quoted.length() - 1);
        return host.isEmpty() ? user : user + "@" + host;
    }

    @Override
    public AdminStatement permission(PermissionAction action, Securable on, String privilege, String grantee,
            boolean grantable) {
        if (!privilege.matches("[A-Z][A-Z_ ]*") || action == PermissionAction.DENY) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.UNKNOWN_PRIVILEGE, privilege));
        }
        boolean needsSchema = on.level() != PermissionLevel.DATABASE;
        boolean needsName = needsSchema && on.level() != PermissionLevel.SCHEMA;
        if (needsSchema && on.schema().isEmpty() || needsName && on.name().isEmpty()
                || on.level() == PermissionLevel.COLUMN && on.column().isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.NAME_REQUIRED));
        }
        boolean function = privilege.startsWith("FUNCTION ");
        String what = (function ? privilege.substring("FUNCTION ".length()) : privilege)
                + (on.level() == PermissionLevel.COLUMN ? " (" + q(on.column()) + ")" : "");
        String target = switch (on.level()) {
            case DATABASE -> "*.*";
            case SCHEMA -> q(on.schema()) + ".*";
            case ROUTINE -> (function ? "FUNCTION " : "PROCEDURE ") + q(on.schema()) + "." + q(on.name());
            default -> q(on.schema()) + "." + q(on.name());
        };
        String who = roleAccount(grantee);
        return AdminStatement.of(action == PermissionAction.GRANT
                ? "GRANT " + what + " ON " + target + " TO " + who + (grantable ? " WITH GRANT OPTION" : "") + ";"
                : "REVOKE " + what + " ON " + target + " FROM " + who + ";");
    }

    // ------------------------------------------------------------------ manutenzione

    @Override
    public List<MaintenanceTask> maintenanceTasks(MaintenanceScope scope) {
        Set<MaintenanceScope> tables = Set.of(MaintenanceScope.TABLE, MaintenanceScope.SCHEMA);
        List<MaintenanceTask> all = List.of(
                new MaintenanceTask("optimize", "OPTIMIZE TABLE",
                        MySqlText.OPTIMIZE.text(),
                        List.of("NO_WRITE_TO_BINLOG"), tables),
                new MaintenanceTask("analyze", "ANALYZE TABLE", MySqlText.ANALYZE.text(),
                        List.of("NO_WRITE_TO_BINLOG"), tables),
                new MaintenanceTask("check", "CHECK TABLE", MySqlText.CHECK.text(),
                        List.of("QUICK", "FAST", "MEDIUM", "EXTENDED", "CHANGED"), tables),
                new MaintenanceTask("repair", "REPAIR TABLE",
                        MySqlText.REPAIR.text(),
                        List.of("QUICK", "EXTENDED", "USE_FRM"), tables));
        return all.stream().filter(t -> t.scopes().contains(scope)).toList();
    }

    @Override
    public List<String> maintenanceSql(MaintenanceTask task, Set<String> options, MetaNode target) {
        if (target == null) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.TABLE_REQUIRED, task.label()));
        }
        List<String> opts = task.options().stream().filter(options::contains).toList();
        boolean local = opts.contains("NO_WRITE_TO_BINLOG");
        String suffix = opts.stream().filter(o -> !o.equals("NO_WRITE_TO_BINLOG")).reduce("", (a, b) -> a + " " + b);
        String table = plugin.qualified(target);
        return switch (task.id()) {
            case "optimize" -> List.of("OPTIMIZE " + (local ? "NO_WRITE_TO_BINLOG " : "") + "TABLE " + table + ";");
            case "analyze" -> List.of("ANALYZE " + (local ? "NO_WRITE_TO_BINLOG " : "") + "TABLE " + table + ";");
            case "check" -> List.of("CHECK TABLE " + table + suffix + ";");
            case "repair" -> List.of("REPAIR TABLE " + table + suffix + ";");
            default -> AdminDialect.super.maintenanceSql(task, options, target);
        };
    }

    // ------------------------------------------------------------------ partizioni

    @Override
    public Optional<PartitionSupport> partitions() {
        return Optional.of(new PartitionSupport(
                "SELECT 1 FROM information_schema.PARTITIONS WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? "
                        + "AND PARTITION_NAME IS NOT NULL LIMIT 1",
                "SELECT PARTITION_NAME, CONCAT(COALESCE(PARTITION_METHOD, ''), ' ', "
                        + "COALESCE(PARTITION_DESCRIPTION, ''), ' · ~', COALESCE(TABLE_ROWS, 0), ' righe') "
                        + "FROM information_schema.PARTITIONS WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? "
                        + "AND PARTITION_NAME IS NOT NULL ORDER BY PARTITION_ORDINAL_POSITION",
                "VALUES LESS THAN (2027)", true, false, true));
    }

    @Override
    public String createPartitionSql(MetaNode table, String name, String bounds) {
        String b = bounds == null ? "" : bounds.strip();
        if (b.isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.BOUNDS_REQUIRED,
                    "VALUES LESS THAN (2027)"));
        }
        return "ALTER TABLE " + plugin.qualified(table) + " ADD PARTITION (PARTITION " + q(name) + " " + b + ");";
    }

    @Override
    public String dropPartitionSql(MetaNode table, MetaNode partition) {
        return "ALTER TABLE " + plugin.qualified(table) + " DROP PARTITION " + q(partition.name()) + ";";
    }

    @Override
    public Optional<String> ddl(Connection connection, MetaNode node) {
        if (node.kind() == MetaKind.PARTITION && node.table() != null) {
            return Optional.of(deer.client.db.SqlComment.of(MySqlNote.PARTITION, node.name(), node.table(),
                    node.detail()) + "\n");
        }
        return Optional.empty();
    }

    // ------------------------------------------------------------------ indici e query

    @Override
    public Optional<UnusedIndexes> unusedIndexes() {
        return Optional.of(new UnusedIndexes(
                "SELECT object_name, index_name, 0, '', " + since()
                        + " FROM sys.schema_unused_indexes WHERE object_schema = ? ORDER BY 1, 2",
                MySqlText.UNUSED_INDEXES_HELP.text()));
    }

    /** L'avvio del server, da cui contano le statistiche; le due famiglie tengono l'uptime in schemi diversi. */
    private String since() {
        return "DATE_FORMAT(NOW() - INTERVAL (SELECT CAST(VARIABLE_VALUE AS UNSIGNED) FROM "
                + (mariadb ? "information_schema" : "performance_schema")
                + ".global_status WHERE VARIABLE_NAME = 'Uptime') SECOND, '%Y-%m-%d %H:%i')";
    }

    @Override
    public Optional<IndexUsage> indexUsage() {
        return Optional.of(new IndexUsage(
                "SELECT object_name, index_name, NULL, count_fetch, NULL, NULL, " + since()
                        + " FROM performance_schema.table_io_waits_summary_by_index_usage "
                        + "WHERE object_schema = ? AND index_name IS NOT NULL ORDER BY 1, 2",
                MySqlText.INDEX_USAGE_HELP.text()));
    }

    @Override
    public Optional<QueryHistory> queryHistory() {
        return Optional.of(new QueryHistory(
                "SELECT DIGEST, DIGEST_TEXT, COUNT_STAR, SUM_TIMER_WAIT / 1000000000, SUM_ROWS_SENT, SCHEMA_NAME, '' "
                        + "FROM performance_schema.events_statements_summary_by_digest WHERE DIGEST_TEXT IS NOT NULL "
                        + "ORDER BY SUM_TIMER_WAIT DESC LIMIT " + QueryHistory.MAX_COUNTERS,
                "SELECT UNIX_TIMESTAMP() - VARIABLE_VALUE FROM performance_schema.global_status "
                        + "WHERE VARIABLE_NAME = 'Uptime'",
                "", null));
    }

    @Override
    public Optional<SlowQueries> slowQueries() {
        return Optional.of(new SlowQueries(
                "SELECT DIGEST_TEXT, COUNT_STAR, ROUND(SUM_TIMER_WAIT / 1000000000, 2), "
                        + "ROUND(AVG_TIMER_WAIT / 1000000000, 2), SUM_ROWS_SENT "
                        + "FROM performance_schema.events_statements_summary_by_digest WHERE DIGEST_TEXT IS NOT NULL "
                        + "ORDER BY SUM_TIMER_WAIT DESC LIMIT 200",
                "SELECT CASE WHEN @@performance_schema = 0 THEN 'performance_schema' END",
                MySqlText.SCHEMA_OFF.text(),
                MySqlText.SCHEMA_HOWTO.text(),
                MySqlText.SCHEMA_PERMISSION.text()));
    }

    @Override
    public java.util.Optional<String> processSessionQuery(long pid) {
        return java.util.Optional.of("SELECT processlist_id, processlist_user, processlist_db, processlist_state, "
                + "processlist_info FROM performance_schema.threads WHERE thread_os_id = " + pid);
    }
}
