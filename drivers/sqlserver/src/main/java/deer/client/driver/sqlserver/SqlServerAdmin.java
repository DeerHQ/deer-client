package deer.client.driver.sqlserver;

import deer.client.db.DbText;
import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.DbProblem;
import deer.client.db.DdlWriter;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ObjectFolder;
import deer.client.db.SqlComment;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.MaintenanceScope;
import deer.client.db.admin.MaintenanceTask;
import deer.client.db.admin.ObjectPrivilege;
import deer.client.db.admin.PartitionSupport;
import deer.client.db.admin.AccountSetting;
import deer.client.db.admin.LoginAction;
import deer.client.db.admin.LoginSpec;
import deer.client.db.admin.Permission;
import deer.client.db.admin.PermissionAction;
import deer.client.db.admin.PermissionLevel;
import deer.client.db.admin.PermissionList;
import deer.client.db.admin.Securable;
import deer.client.db.admin.ServerView;
import deer.client.db.admin.RoleFeatures;
import deer.client.db.admin.RoleInfo;
import deer.client.db.admin.RoleOption;
import deer.client.db.admin.RoleSpec;
import deer.client.db.admin.SlowQueries;
import deer.client.db.admin.UnusedIndexes;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * L'amministrazione di SQL Server, l'essenziale: utenti e ruoli del database
 * (un utente nuovo ha il suo login con password), privilegi da
 * {@code sys.database_permissions}, statistiche, ricostruzione e
 * riorganizzazione degli indici, {@code DBCC CHECKTABLE} e {@code CHECKDB},
 * partizioni in sola lettura, job di SQL Server Agent in sola lettura,
 * indici inutilizzati da {@code sys.dm_db_index_usage_stats} e query lente
 * da {@code sys.dm_exec_query_stats}.
 */
final class SqlServerAdmin implements AdminDialect {
    private final SqlServerPlugin plugin;

    SqlServerAdmin(SqlServerPlugin plugin) {
        this.plugin = plugin;
    }

    private String q(String identifier) {
        return plugin.quoteIdentifier(identifier);
    }

    private static String unicode(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }

    // ------------------------------------------------------------------ utenti e ruoli

    @Override
    public boolean supportsRoles() {
        return true;
    }

    @Override
    public RoleFeatures roleFeatures() {
        return new RoleFeatures(true, false, false, false, true, true,
                SqlServerText.ROLE_NOTE.text());
    }

    @Override
    public List<RoleOption> roleOptions() {
        return List.of(
                new RoleOption("CHECK_POLICY", SqlServerText.CHECK_POLICY.text(), SqlServerText.CHECK_POLICY_HELP.text(),
                        true),
                new RoleOption("CHECK_EXPIRATION", SqlServerText.CHECK_EXPIRATION.text(),
                        SqlServerText.CHECK_EXPIRATION_HELP.text()));
    }

    @Override
    public List<RoleInfo> roles(Connection connection) throws SQLException {
        String sql = "SELECT p.name, p.type, CAST(l.is_policy_checked AS int), CAST(l.is_expiration_checked AS int) "
                + "FROM sys.database_principals p LEFT JOIN sys.sql_logins l ON l.sid = p.sid "
                + "WHERE p.type IN ('S', 'U', 'G', 'E', 'X', 'R') AND p.is_fixed_role = 0 "
                + "AND p.name NOT IN ('dbo', 'guest', 'INFORMATION_SCHEMA', 'sys', 'public') ORDER BY p.name";
        List<RoleInfo> out = new ArrayList<>();
        try (var st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                Set<String> options = new LinkedHashSet<>();
                if (rs.getInt(3) == 1) {
                    options.add("CHECK_POLICY");
                }
                if (rs.getInt(4) == 1) {
                    options.add("CHECK_EXPIRATION");
                }
                out.add(new RoleInfo(rs.getString(1), "", !"R".equals(rs.getString(2)), options, "", -1, List.of()));
            }
        }
        List<RoleInfo> withMembers = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT r.name FROM sys.database_role_members m "
                + "JOIN sys.database_principals r ON r.principal_id = m.role_principal_id "
                + "JOIN sys.database_principals u ON u.principal_id = m.member_principal_id WHERE u.name = ? ORDER BY 1")) {
            for (RoleInfo r : out) {
                ps.setString(1, r.name());
                List<String> members = new ArrayList<>();
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        members.add(rs.getString(1));
                    }
                }
                withMembers.add(new RoleInfo(r.name(), "", r.canLogin(), r.options(), "", -1, members));
            }
        }
        return withMembers;
    }

    @Override
    public List<AdminStatement> createRole(RoleSpec spec) {
        check(spec);
        List<AdminStatement> out = new ArrayList<>();
        if (spec.canLogin()) {
            String options = ", CHECK_POLICY = " + onOff(spec, "CHECK_POLICY") + ", CHECK_EXPIRATION = "
                    + onOff(spec, "CHECK_EXPIRATION") + ";";
            if (spec.hasPassword()) {
                out.add(withPassword("CREATE LOGIN " + q(spec.name()) + " WITH PASSWORD = ", options, spec));
            } else {
                out.add(AdminStatement.of(SqlComment.text("CREATE LOGIN " + q(spec.name())
                        + " WITH PASSWORD = N'…'" + options)));
            }
            out.add(AdminStatement.of("CREATE USER " + q(spec.name()) + " FOR LOGIN " + q(spec.name()) + ";"));
        } else {
            out.add(AdminStatement.of("CREATE ROLE " + q(spec.name()) + ";"));
        }
        for (String r : spec.memberOf()) {
            out.add(AdminStatement.of("ALTER ROLE " + q(r) + " ADD MEMBER " + q(spec.name()) + ";"));
        }
        return out;
    }

    @Override
    public List<AdminStatement> alterRole(RoleInfo current, RoleSpec wanted) {
        check(wanted);
        List<AdminStatement> out = new ArrayList<>();
        String name = current.name();
        if (!wanted.name().equals(name)) {
            out.add(AdminStatement.of((current.canLogin() ? "ALTER USER " : "ALTER ROLE ") + q(name) + " WITH NAME = "
                    + q(wanted.name()) + ";"));
            if (current.canLogin()) {
                out.add(AdminStatement.of("ALTER LOGIN " + q(name) + " WITH NAME = " + q(wanted.name()) + ";"));
            }
            name = wanted.name();
        }
        if (current.canLogin()) {
            if (wanted.hasPassword()) {
                out.add(withPassword("ALTER LOGIN " + q(name) + " WITH PASSWORD = ", ";",
                        new RoleSpec(name, "", true, wanted.options(), "", -1, List.of(), wanted.password())));
            }
            for (String o : List.of("CHECK_POLICY", "CHECK_EXPIRATION")) {
                boolean on = wanted.options().contains(o);
                if (on != current.options().contains(o)) {
                    out.add(AdminStatement.of("ALTER LOGIN " + q(name) + " WITH " + o + " = " + (on ? "ON" : "OFF")
                            + ";"));
                }
            }
        }
        for (String r : wanted.memberOf()) {
            if (!current.memberOf().contains(r)) {
                out.add(AdminStatement.of("ALTER ROLE " + q(r) + " ADD MEMBER " + q(name) + ";"));
            }
        }
        for (String r : current.memberOf()) {
            if (!wanted.memberOf().contains(r)) {
                out.add(AdminStatement.of("ALTER ROLE " + q(r) + " DROP MEMBER " + q(name) + ";"));
            }
        }
        return out;
    }

    @Override
    public List<AdminStatement> dropRole(RoleInfo role) {
        return List.of(AdminStatement.of((role.canLogin() ? "DROP USER " : "DROP ROLE ") + q(role.name()) + ";"));
    }

    private static String onOff(RoleSpec spec, String option) {
        return spec.options().contains(option) ? "ON" : "OFF";
    }

    private AdminStatement withPassword(String head, String tail, RoleSpec spec) {
        char[] pw = spec.password().chars();
        try {
            String clear = new String(pw);
            String literal = unicode(clear);
            return new AdminStatement(head + literal + tail, head + "N'" + AdminStatement.MASK + "'" + tail,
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

    @Override
    public List<String> builtInRoles(Connection connection) throws SQLException {
        List<String> out = new ArrayList<>();
        try (var st = connection.createStatement(); ResultSet rs = st.executeQuery("SELECT name "
                + "FROM sys.database_principals WHERE is_fixed_role = 1 AND name <> 'public' ORDER BY 1")) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ permessi

    @Override
    public List<PermissionLevel> permissionLevels() {
        return List.of(PermissionLevel.DATABASE, PermissionLevel.SCHEMA, PermissionLevel.OBJECT,
                PermissionLevel.COLUMN, PermissionLevel.ROUTINE, PermissionLevel.SEQUENCE, PermissionLevel.TYPE);
    }

    @Override
    public List<String> privileges(PermissionLevel level) {
        return switch (level) {
            case DATABASE -> List.of("CONNECT", "SELECT", "INSERT", "UPDATE", "DELETE", "EXECUTE", "CREATE TABLE",
                    "CREATE VIEW", "CREATE PROCEDURE", "ALTER", "VIEW DEFINITION", "CONTROL");
            case SCHEMA -> List.of("SELECT", "INSERT", "UPDATE", "DELETE", "EXECUTE", "REFERENCES", "ALTER",
                    "VIEW DEFINITION", "CONTROL");
            case OBJECT -> tablePrivileges();
            case COLUMN -> List.of("SELECT", "UPDATE", "REFERENCES");
            case ROUTINE -> List.of("EXECUTE", "ALTER", "VIEW DEFINITION", "CONTROL");
            case SEQUENCE -> List.of("UPDATE", "ALTER", "VIEW DEFINITION", "CONTROL");
            case TYPE -> List.of("EXECUTE", "REFERENCES", "VIEW DEFINITION", "CONTROL");
            default -> List.of();
        };
    }

    @Override
    public boolean supportsDeny() {
        return true;
    }

    @Override
    public List<String> implicitRoles() {
        return List.of("public");
    }

    @Override
    public boolean powerful(String privilege) {
        return Set.of("CONTROL", "db_owner", "db_securityadmin", "db_accessadmin").contains(privilege);
    }

    @Override
    public PermissionList permissions(Connection connection) throws SQLException {
        String sql = "SELECT p.class, p.major_id, p.minor_id, p.permission_name, p.state, u.name, g.name, "
                + "SCHEMA_NAME(o.schema_id), o.name, o.type, c.name, SCHEMA_NAME(p.major_id), "
                + "SCHEMA_NAME(t.schema_id), t.name "
                + "FROM sys.database_permissions p "
                + "JOIN sys.database_principals u ON u.principal_id = p.grantee_principal_id "
                + "LEFT JOIN sys.database_principals g ON g.principal_id = p.grantor_principal_id "
                + "LEFT JOIN sys.objects o ON p.class = 1 AND o.object_id = p.major_id "
                + "LEFT JOIN sys.columns c ON p.class = 1 AND c.object_id = p.major_id AND c.column_id = p.minor_id "
                + "LEFT JOIN sys.types t ON p.class = 6 AND t.user_type_id = p.major_id "
                + "WHERE p.class IN (0, 1, 3, 6) AND (p.class <> 1 OR o.is_ms_shipped = 0)";
        List<Permission> out = new ArrayList<>();
        try (var st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                Securable on = switch (rs.getInt(1)) {
                    case 0 -> new Securable(PermissionLevel.DATABASE, "", "", "");
                    case 3 -> new Securable(PermissionLevel.SCHEMA, rs.getString(12), "", "");
                    case 6 -> new Securable(PermissionLevel.TYPE, rs.getString(13), rs.getString(14), "");
                    default -> {
                        String type = rs.getString(10) == null ? "" : rs.getString(10).strip();
                        PermissionLevel level = rs.getInt(3) > 0 ? PermissionLevel.COLUMN
                                : type.equals("SO") ? PermissionLevel.SEQUENCE
                                : type.equals("U") || type.equals("V") || type.equals("SN") ? PermissionLevel.OBJECT
                                : PermissionLevel.ROUTINE;
                        yield new Securable(level, rs.getString(8), rs.getString(9), rs.getString(11));
                    }
                };
                String state = rs.getString(5).strip();
                out.add(new Permission(rs.getString(6), on, rs.getString(4), state.equals("D"), state.equals("W"),
                        rs.getString(7)));
            }
        }
        // I ruoli fissi del database non hanno righe in sys.database_permissions.
        Securable database = new Securable(PermissionLevel.DATABASE, "", "", "");
        out.add(new Permission("db_owner", database, "CONTROL", false, false, ""));
        out.add(new Permission("db_datareader", database, "SELECT", false, false, ""));
        out.add(new Permission("db_denydatareader", database, "SELECT", true, false, ""));
        for (String w : List.of("INSERT", "UPDATE", "DELETE")) {
            out.add(new Permission("db_datawriter", database, w, false, false, ""));
            out.add(new Permission("db_denydatawriter", database, w, true, false, ""));
        }
        Map<String, List<String>> memberships = new HashMap<>();
        boolean complete = false;
        try (var st = connection.createStatement()) {
            try (ResultSet rs = st.executeQuery("SELECT u.name, r.name FROM sys.database_role_members m "
                    + "JOIN sys.database_principals r ON r.principal_id = m.role_principal_id "
                    + "JOIN sys.database_principals u ON u.principal_id = m.member_principal_id")) {
                while (rs.next()) {
                    memberships.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(rs.getString(2));
                }
            }
            try (ResultSet rs = st.executeQuery("SELECT HAS_PERMS_BY_NAME(DB_NAME(), 'DATABASE', "
                    + "'VIEW DEFINITION')")) {
                complete = rs.next() && rs.getInt(1) == 1;
            }
        }
        return new PermissionList(out, memberships, complete);
    }

    @Override
    public AdminStatement permission(PermissionAction action, Securable on, String privilege, String grantee,
            boolean grantable) {
        // Vale anche un privilegio letto dal server e non offerto in elenco: si copia e si revoca.
        if (!privilege.matches("[A-Z][A-Z_ ]*")) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.UNKNOWN_PRIVILEGE, privilege));
        }
        boolean needsSchema = on.level() != PermissionLevel.DATABASE;
        boolean needsName = needsSchema && on.level() != PermissionLevel.SCHEMA;
        if (needsSchema && on.schema().isEmpty() || needsName && on.name().isEmpty()
                || on.level() == PermissionLevel.COLUMN && on.column().isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.NAME_REQUIRED));
        }
        String target = switch (on.level()) {
            case DATABASE -> "";
            case SCHEMA -> " ON SCHEMA::" + q(on.schema());
            case TYPE -> " ON TYPE::" + q(on.schema()) + "." + q(on.name());
            default -> " ON OBJECT::" + q(on.schema()) + "." + q(on.name())
                    + (on.level() == PermissionLevel.COLUMN ? " (" + q(on.column()) + ")" : "");
        };
        String who = q(grantee);
        return AdminStatement.of(switch (action) {
            case GRANT -> "GRANT " + privilege + target + " TO " + who + (grantable ? " WITH GRANT OPTION" : "") + ";";
            case DENY -> "DENY " + privilege + target + " TO " + who + " CASCADE;";
            case REVOKE -> "REVOKE " + privilege + target + " FROM " + who + " CASCADE;";
        });
    }

    // ------------------------------------------------------------------ accessi e impostazioni

    @Override
    public List<AccountSetting> accountSettings() {
        return List.of(AccountSetting.DEFAULT_SCHEMA);
    }

    @Override
    public AdminStatement accountSetting(AccountSetting setting, String user, String value, String quota) {
        if (setting != AccountSetting.DEFAULT_SCHEMA || user.isBlank() || value.isBlank()) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.NAME_REQUIRED));
        }
        return AdminStatement.of("ALTER USER " + q(user) + " WITH DEFAULT_SCHEMA = " + q(value.strip()) + ";");
    }

    @Override
    public List<LoginSpec.Kind> loginKinds() {
        return List.of(LoginSpec.Kind.values());
    }

    @Override
    public AdminStatement createLogin(LoginSpec spec) {
        if (spec.name().isEmpty() || spec.kind() == LoginSpec.Kind.CERTIFICATE && spec.certificate().isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.NAME_REQUIRED));
        }
        List<String> defaults = new ArrayList<>();
        if (!spec.database().isEmpty()) {
            defaults.add("DEFAULT_DATABASE = " + q(spec.database()));
        }
        if (!spec.language().isEmpty()) {
            defaults.add("DEFAULT_LANGUAGE = " + q(spec.language()));
        }
        String head = "CREATE LOGIN " + q(spec.name());
        String list = String.join(", ", defaults);
        return switch (spec.kind()) {
            case PASSWORD -> {
                if (spec.password() == null || spec.password().isEmpty()) {
                    throw new ExplainedArgumentException(Explanation.of(DbProblem.NAME_REQUIRED));
                }
                yield withPassword(head + " WITH PASSWORD = ", (list.isEmpty() ? "" : ", " + list) + ";",
                        new RoleSpec(spec.name(), "", true, Set.of(), "", -1, List.of(), spec.password()));
            }
            case DOMAIN -> AdminStatement.of(head + " FROM WINDOWS" + (list.isEmpty() ? "" : " WITH " + list) + ";");
            case EXTERNAL -> AdminStatement.of(head + " FROM EXTERNAL PROVIDER"
                    + (list.isEmpty() ? "" : " WITH " + list) + ";");
            // Un accesso da certificato non ha database né lingua predefiniti.
            case CERTIFICATE -> AdminStatement.of(head + " FROM CERTIFICATE " + q(spec.certificate()) + ";");
        };
    }

    @Override
    public List<AdminStatement> loginAction(LoginAction action, String login, String user) {
        String who = q(login);
        String name = user == null || user.isBlank() ? login : user.strip();
        return AdminStatement.of(switch (action) {
            case ENABLE -> List.of("ALTER LOGIN " + who + " ENABLE;");
            case DISABLE -> List.of("ALTER LOGIN " + who + " DISABLE;");
            // Spegnere e riaccendere i criteri sblocca senza cambiare la password.
            case UNLOCK -> List.of("ALTER LOGIN " + who + " WITH CHECK_POLICY = OFF;",
                    "ALTER LOGIN " + who + " WITH CHECK_POLICY = ON;");
            case DROP -> List.of("DROP LOGIN " + who + ";");
            case CREATE_USER -> List.of("CREATE USER " + q(name) + " FOR LOGIN " + who + ";");
            case MAP_USER -> List.of("ALTER USER " + q(name) + " WITH LOGIN = " + who + ";");
        });
    }

    @Override
    public List<ServerView> serverViews() {
        return List.of(
                new ServerView(ServerView.LOGINS, SqlServerText.LOGINS.text(), "SELECT p.name, p.type_desc AS type, "
                        + "CASE WHEN p.is_disabled = 1 THEN 'disabled' ELSE 'enabled' END AS state, p.default_database_name, "
                        + "p.default_language_name FROM sys.server_principals p "
                        + "WHERE p.type IN ('S', 'U', 'G', 'C', 'E', 'X') AND p.name NOT LIKE '##%' ORDER BY 1",
                        SqlServerText.METADATA_PERMISSION.text()),
                new ServerView("orphans", SqlServerText.ORPHANS.text(), "SELECT u.name, u.type_desc "
                        + "FROM sys.database_principals u LEFT JOIN sys.server_principals p ON p.sid = u.sid "
                        + "WHERE u.type IN ('S', 'U', 'G') AND u.authentication_type IN (1, 3) AND p.sid IS NULL "
                        + "AND u.principal_id > 4 ORDER BY 1", SqlServerText.METADATA_PERMISSION.text()),
                new ServerView("role-members", SqlServerText.ROLE_MEMBERS.text(), "SELECT 'database' AS scope, r.name AS role_name, "
                        + "u.name AS member_name FROM sys.database_role_members m "
                        + "JOIN sys.database_principals r ON r.principal_id = m.role_principal_id "
                        + "JOIN sys.database_principals u ON u.principal_id = m.member_principal_id "
                        + "UNION ALL SELECT 'server', r.name, u.name FROM sys.server_role_members m "
                        + "JOIN sys.server_principals r ON r.principal_id = m.role_principal_id "
                        + "JOIN sys.server_principals u ON u.principal_id = m.member_principal_id ORDER BY 1, 2, 3",
                        SqlServerText.METADATA_PERMISSION.text()),
                new ServerView("owned-schemas", SqlServerText.OWNED_SCHEMAS.text(), "SELECT u.name AS user_name, s.name AS schema_name, "
                        + "u.default_schema_name FROM sys.database_principals u "
                        + "LEFT JOIN sys.schemas s ON s.principal_id = u.principal_id "
                        + "WHERE u.type IN ('S', 'U', 'G', 'E', 'X', 'A') AND u.principal_id > 4 ORDER BY 1, 2",
                        SqlServerText.METADATA_PERMISSION.text()));
    }

    // ------------------------------------------------------------------ privilegi

    @Override
    public List<String> tablePrivileges() {
        return List.of("SELECT", "INSERT", "UPDATE", "DELETE", "REFERENCES", "ALTER", "VIEW DEFINITION", "CONTROL");
    }

    @Override
    public List<ObjectPrivilege> privilegesOf(Connection connection, String catalog, String schema, RoleInfo role)
            throws SQLException {
        List<ObjectPrivilege> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT o.name, p.permission_name "
                + "FROM sys.database_permissions p JOIN sys.objects o ON o.object_id = p.major_id "
                + "JOIN sys.database_principals u ON u.principal_id = p.grantee_principal_id "
                + "WHERE p.class = 1 AND p.minor_id = 0 AND p.state IN ('G', 'W') AND SCHEMA_NAME(o.schema_id) = ? "
                + "AND u.name = ? ORDER BY 1, 2")) {
            ps.setString(1, schema == null ? "dbo" : schema);
            ps.setString(2, role.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new ObjectPrivilege(rs.getString(1), rs.getString(2)));
                }
            }
        }
        return out;
    }

    @Override
    public AdminStatement grant(MetaNode object, String privilege, RoleInfo grantee) {
        return AdminStatement.of("GRANT " + privilege(privilege) + " ON " + plugin.qualified(object) + " TO "
                + q(grantee.name()) + ";");
    }

    @Override
    public AdminStatement revoke(MetaNode object, String privilege, RoleInfo grantee) {
        return AdminStatement.of("REVOKE " + privilege(privilege) + " ON " + plugin.qualified(object) + " FROM "
                + q(grantee.name()) + ";");
    }

    private String privilege(String p) {
        if (!tablePrivileges().contains(p)) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.UNKNOWN_PRIVILEGE, p));
        }
        return p;
    }

    // ------------------------------------------------------------------ manutenzione

    @Override
    public List<MaintenanceTask> maintenanceTasks(MaintenanceScope scope) {
        List<MaintenanceTask> all = List.of(
                new MaintenanceTask("statistics", "UPDATE STATISTICS",
                        SqlServerText.STATISTICS.text(),
                        List.of("FULLSCAN"),
                        Set.of(MaintenanceScope.TABLE, MaintenanceScope.SCHEMA, MaintenanceScope.DATABASE)),
                new MaintenanceTask("rebuild", "ALTER INDEX … REBUILD",
                        SqlServerText.REBUILD.text(),
                        List.of("ONLINE"),
                        Set.of(MaintenanceScope.TABLE, MaintenanceScope.INDEX, MaintenanceScope.SCHEMA)),
                new MaintenanceTask("reorganize", "ALTER INDEX … REORGANIZE",
                        SqlServerText.REORGANIZE.text(), List.of(),
                        Set.of(MaintenanceScope.TABLE, MaintenanceScope.INDEX, MaintenanceScope.SCHEMA)),
                new MaintenanceTask("checktable", "DBCC CHECKTABLE",
                        SqlServerText.CHECKTABLE.text(), List.of("NO_INFOMSGS"),
                        Set.of(MaintenanceScope.TABLE, MaintenanceScope.SCHEMA)),
                new MaintenanceTask("checkdb", "DBCC CHECKDB",
                        SqlServerText.CHECKDB.text(), List.of("NO_INFOMSGS"),
                        Set.of(MaintenanceScope.DATABASE)));
        return all.stream().filter(t -> t.scopes().contains(scope)).toList();
    }

    @Override
    public List<String> maintenanceSql(MaintenanceTask task, Set<String> options, MetaNode target) {
        boolean index = target != null && target.kind() == MetaKind.INDEX;
        MetaNode table = target == null ? null : index ? new MetaNode(MetaKind.TABLE, target.table(),
                target.catalog(), target.schema(), null, null, "", false) : target;
        return switch (task.id()) {
            case "statistics" -> List.of(table == null ? "EXEC sp_updatestats;"
                    : "UPDATE STATISTICS " + plugin.qualified(table) + (options.contains("FULLSCAN")
                            ? " WITH FULLSCAN" : "") + ";");
            case "rebuild", "reorganize" -> {
                if (table == null) {
                    throw new ExplainedArgumentException(Explanation.of(DbProblem.TABLE_OR_INDEX_REQUIRED,
                            task.label()));
                }
                String what = index ? q(target.name()) : "ALL";
                String verb = task.id().equals("rebuild") ? " REBUILD" : " REORGANIZE";
                String with = task.id().equals("rebuild") && options.contains("ONLINE") ? " WITH (ONLINE = ON)" : "";
                yield List.of("ALTER INDEX " + what + " ON " + plugin.qualified(table) + verb + with + ";");
            }
            case "checktable" -> {
                if (table == null) {
                    throw new ExplainedArgumentException(Explanation.of(DbProblem.TABLE_REQUIRED,
                            "DBCC CHECKTABLE"));
                }
                yield List.of("DBCC CHECKTABLE (" + unicode(plugin.qualified(table)) + ")"
                        + (options.contains("NO_INFOMSGS") ? " WITH NO_INFOMSGS" : "") + ";");
            }
            case "checkdb" -> List.of("DBCC CHECKDB" + (options.contains("NO_INFOMSGS") ? " WITH NO_INFOMSGS" : "")
                    + ";");
            default -> AdminDialect.super.maintenanceSql(task, options, target);
        };
    }

    // ------------------------------------------------------------------ partizioni e oggetti del server

    /** Solo in lettura: le partizioni di SQL Server nascono da funzioni e schemi di partizione. */
    @Override
    public Optional<PartitionSupport> partitions() {
        String from = "FROM sys.tables t JOIN sys.indexes i ON i.object_id = t.object_id AND i.index_id IN (0, 1) "
                + "JOIN sys.partition_schemes ps ON ps.data_space_id = i.data_space_id ";
        return Optional.of(new PartitionSupport(
                "SELECT 1 " + from + "WHERE SCHEMA_NAME(t.schema_id) = ? AND t.name = ?",
                "SELECT 'p' + CAST(p.partition_number AS varchar(10)), ps.name + ' · ' "
                        + "+ COALESCE(CASE WHEN pf.boundary_value_on_right = 1 THEN '< ' ELSE '<= ' END "
                        + "+ CONVERT(nvarchar(100), prv.value), 'ultima') + ' · ' + CAST(p.rows AS varchar(20)) "
                        + "+ ' righe' " + from + "JOIN sys.partition_functions pf ON pf.function_id = ps.function_id "
                        + "JOIN sys.partitions p ON p.object_id = t.object_id AND p.index_id = i.index_id "
                        + "LEFT JOIN sys.partition_range_values prv ON prv.function_id = pf.function_id "
                        + "AND prv.boundary_id = p.partition_number "
                        + "WHERE SCHEMA_NAME(t.schema_id) = ? AND t.name = ? ORDER BY p.partition_number",
                "", false, false, false));
    }

    @Override
    public List<ObjectFolder> serverFolders() {
        return List.of(new ObjectFolder(MetaKind.JOB, DbText.SQL_AGENT_JOBS.text(),
                "SELECT j.name, CASE WHEN j.enabled = 1 THEN 'attivo' ELSE 'spento' END FROM msdb.dbo.sysjobs j "
                        + "ORDER BY 1"));
    }

    /** Il DDL di un job dell'Agent: le chiamate che lo ricreano, con i suoi passi. */
    @Override
    public Optional<String> ddl(Connection connection, MetaNode node) throws SQLException {
        if (node.kind() != MetaKind.JOB) {
            return Optional.empty();
        }
        StringBuilder sb = new StringBuilder();
        try (PreparedStatement ps = connection.prepareStatement("SELECT j.enabled, COALESCE(j.description, ''), "
                + "s.step_id, s.step_name, s.subsystem, COALESCE(s.database_name, ''), s.command "
                + "FROM msdb.dbo.sysjobs j LEFT JOIN msdb.dbo.sysjobsteps s ON s.job_id = j.job_id "
                + "WHERE j.name = ? ORDER BY s.step_id")) {
            ps.setString(1, node.name());
            try (ResultSet rs = ps.executeQuery()) {
                boolean first = true;
                while (rs.next()) {
                    if (first) {
                        sb.append("EXEC msdb.dbo.sp_add_job @job_name = ").append(unicode(node.name()))
                                .append(", @enabled = ").append(rs.getInt(1)).append(", @description = ")
                                .append(unicode(rs.getString(2))).append(";\n");
                        first = false;
                    }
                    if (rs.getString(4) != null) {
                        sb.append("EXEC msdb.dbo.sp_add_jobstep @job_name = ").append(unicode(node.name()))
                                .append(", @step_id = ").append(rs.getInt(3)).append(", @step_name = ")
                                .append(unicode(rs.getString(4))).append(", @subsystem = ")
                                .append(unicode(rs.getString(5))).append(", @database_name = ")
                                .append(unicode(rs.getString(6))).append(",\n    @command = ")
                                .append(unicode(rs.getString(7))).append(";\n");
                    }
                }
            }
        }
        return Optional.of(sb.isEmpty() ? DdlWriter.unavailable(node) : sb.toString());
    }

    // ------------------------------------------------------------------ indici e query

    @Override
    public Optional<UnusedIndexes> unusedIndexes() {
        return Optional.of(new UnusedIndexes(
                "SELECT o.name, i.name, COALESCE(us.user_seeks + us.user_scans + us.user_lookups, 0), "
                        + "CAST(SUM(ps.used_page_count) * 8 AS varchar(20)) + ' KB' "
                        + "FROM sys.indexes i JOIN sys.objects o ON o.object_id = i.object_id AND o.type = 'U' "
                        + "LEFT JOIN sys.dm_db_index_usage_stats us ON us.object_id = i.object_id "
                        + "AND us.index_id = i.index_id AND us.database_id = DB_ID() "
                        + "LEFT JOIN sys.dm_db_partition_stats ps ON ps.object_id = i.object_id "
                        + "AND ps.index_id = i.index_id "
                        + "WHERE SCHEMA_NAME(o.schema_id) = ? AND i.type > 0 AND i.is_primary_key = 0 "
                        + "AND i.is_unique = 0 AND COALESCE(us.user_seeks + us.user_scans + us.user_lookups, 0) = 0 "
                        + "GROUP BY o.name, i.name, us.user_seeks, us.user_scans, us.user_lookups ORDER BY 1, 2",
                SqlServerText.UNUSED_INDEXES_HELP.text()));
    }

    @Override
    public Optional<SlowQueries> slowQueries() {
        return Optional.of(new SlowQueries(
                "SELECT TOP (200) SUBSTRING(t.text, (s.statement_start_offset / 2) + 1, ((CASE s.statement_end_offset "
                        + "WHEN -1 THEN DATALENGTH(t.text) ELSE s.statement_end_offset END - s.statement_start_offset) "
                        + "/ 2) + 1), s.execution_count, CAST(s.total_elapsed_time / 1000.0 AS decimal(18, 2)), "
                        + "CAST(s.total_elapsed_time / 1000.0 / s.execution_count AS decimal(18, 2)), s.total_rows "
                        + "FROM sys.dm_exec_query_stats s CROSS APPLY sys.dm_exec_sql_text(s.sql_handle) t "
                        + "ORDER BY s.total_elapsed_time DESC",
                "",
                DbText.NONE.text(),
                SqlServerText.SLOW_HOWTO.text(),
                SqlServerText.SLOW_PERMISSION.text()));
    }
}
