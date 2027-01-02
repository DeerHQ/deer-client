package deer.client.driver.sqlserver;

import deer.client.db.admin.ObjectCommand;
import deer.client.db.admin.ObjectForm;
import deer.client.db.admin.ServerView;
import deer.client.db.DbText;
import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.DbProblem;
import deer.client.db.DdlWriter;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ObjectFolder;
import deer.client.db.SqlComment;
import deer.client.db.admin.IndexUsage;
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
import deer.client.db.admin.PlanStore;
import deer.client.db.admin.Securable;
import deer.client.db.admin.RoleFeatures;
import deer.client.db.admin.RoleInfo;
import deer.client.db.admin.RoleOption;
import deer.client.db.admin.RoleSpec;
import deer.client.db.admin.QueryHistory;
import deer.client.db.jobs.JobText;
import deer.client.db.admin.SlowQueries;
import deer.client.db.admin.UnusedIndexes;
import deer.client.db.admin.Upkeep;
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
 * partizioni in sola lettura, job di SQL Server Agent,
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

    @Override
    public List<deer.client.db.admin.ServerView> instanceViews() {
        return SqlServerInstance.views();
    }

    @Override
    public List<deer.client.db.admin.InstanceAction> instanceActions(String viewId) {
        if (viewId.startsWith(SqlServerResources.PREFIX)) {
            return SqlServerResources.actions(viewId, plugin);
        }
        if (viewId.startsWith(SqlServerUpgrade.PREFIX)) {
            return SqlServerUpgrade.actions(plugin);
        }
        return switch (viewId.substring(0, viewId.indexOf('.') + 1)) {
            case "repl." -> SqlServerReplication.actions(viewId, plugin);
            case "ag." -> SqlServerAvailability.actions(viewId, plugin);
            case "ls." -> SqlServerLogShipping.actions(viewId, plugin);
            case "cdc." -> SqlServerChanges.actions(viewId, plugin);
            case "sb." -> SqlServerQueues.actions(viewId, plugin);
            case "imo." -> SqlServerInMemory.actions(viewId, plugin);
            case "ledger." -> SqlServerLedger.actions(plugin);
            case "ft." -> SqlServerFileTables.actions(viewId, plugin);
            case "code." -> SqlServerCode.actions(viewId, plugin);
            case "pbm." -> SqlServerPolicies.actions(viewId);
            case "rls." -> SqlServerRowRules.actions(plugin);
            case "mem." -> SqlServerMemory.actions(viewId);
            case "srv." -> SqlServerObjects.actions(viewId, plugin);
            default -> SqlServerInstance.actions(viewId, plugin);
        };
    }

    @Override
    public List<deer.client.db.admin.ToolArea> toolAreas() {
        return List.of(SqlServerReplication.area(), SqlServerAvailability.area(plugin),
                SqlServerLogShipping.area(plugin), SqlServerChanges.area(),
                SqlServerQueues.area(), SqlServerObjects.area(), SqlServerMemory.area(),
                SqlServerInMemory.area(), SqlServerLedger.area(),
                SqlServerFileTables.area(), SqlServerCode.area(),
                SqlServerPolicies.area(), SqlServerRowRules.area());
    }

    @Override
    public List<Explanation> instanceWarnings(String viewId, List<java.util.Map<String, String>> rows) {
        if (viewId.startsWith(SqlServerResources.PREFIX)) {
            return SqlServerResources.warnings(viewId, rows);
        }
        if (viewId.equals("imo.hash")) {
            return SqlServerInMemory.warnings(rows);
        }
        if (viewId.startsWith("sb.")) {
            return SqlServerQueues.warnings(viewId, rows);
        }
        return viewId.startsWith("cdc.") ? SqlServerChanges.warnings(viewId, rows)
                : viewId.startsWith("ls.") ? SqlServerLogShipping.warnings(viewId, rows) : SqlServerInstance.warnings(viewId, rows);
    }

    @Override
    public List<deer.client.db.admin.ServerPanel> panels() {
        return List.of(SqlServerResources.panel(), SqlServerUpgrade.panel());
    }

    private static String unicode(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }

    @Override
    public Optional<deer.client.db.admin.SpaceDialect> space() {
        return Optional.of(new SqlServerSpace(plugin));
    }

    @Override
    public Optional<deer.client.db.admin.DatabaseManagement> management() {
        return Optional.of(new SqlServerDatabases(plugin));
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
    public List<String> builtInRoles(Connection connection) throws SQLException {
        List<String> out = new ArrayList<>();
        try (var st = connection.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT name FROM sys.database_principals WHERE type = 'R' AND is_fixed_role = 1 ORDER BY name")) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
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

    // ------------------------------------------------------------------ permessi

    @Override
    public List<deer.client.db.admin.PrincipalAction> principalActions() {
        return List.of(deer.client.db.admin.PrincipalAction.values());
    }

    @Override
    public AdminStatement principal(deer.client.db.admin.PrincipalAction action, String name, String member,
            deer.client.core.Secret password) {
        if (name.isBlank() || member.isBlank()
                && (action == deer.client.db.admin.PrincipalAction.SERVER_ROLE_ADD
                        || action == deer.client.db.admin.PrincipalAction.SERVER_ROLE_REMOVE)) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.NAME_REQUIRED));
        }
        String who = q(name.strip());
        return switch (action) {
            case USER_WITHOUT_LOGIN -> AdminStatement.of("CREATE USER " + who + " WITHOUT LOGIN;");
            case SERVER_ROLE_CREATE -> server("CREATE SERVER ROLE " + who + ";");
            case SERVER_ROLE_ADD -> server("ALTER SERVER ROLE " + who + " ADD MEMBER " + q(member.strip()) + ";");
            case SERVER_ROLE_REMOVE -> server("ALTER SERVER ROLE " + who + " DROP MEMBER " + q(member.strip()) + ";");
            case SERVER_ROLE_DROP -> server("DROP SERVER ROLE " + who + ";");
            case APP_ROLE_CREATE -> {
                if (password == null || password.isEmpty()) {
                    throw new ExplainedArgumentException(Explanation.of(DbProblem.NAME_REQUIRED));
                }
                yield withPassword("CREATE APPLICATION ROLE " + who + " WITH PASSWORD = ", ";",
                        new RoleSpec(name, "", true, Set.of(), "", -1, List.of(), password));
            }
            case APP_ROLE_DROP -> AdminStatement.of("DROP APPLICATION ROLE " + who + ";");
        };
    }

    /** Ruoli e permessi del server si cambiano stando in master. */
    private static AdminStatement server(String sql) {
        return AdminStatement.of("EXEC master.sys.sp_executesql N'" + sql.replace("'", "''") + "';");
    }

    @Override
    public List<PermissionLevel> permissionLevels() {
        return List.of(PermissionLevel.SYSTEM, PermissionLevel.DATABASE, PermissionLevel.SCHEMA, PermissionLevel.OBJECT,
                PermissionLevel.COLUMN, PermissionLevel.ROUTINE, PermissionLevel.SEQUENCE, PermissionLevel.TYPE);
    }

    @Override
    public List<String> privileges(PermissionLevel level) {
        return switch (level) {
            case SYSTEM -> List.of("CONNECT SQL", "VIEW SERVER STATE", "VIEW ANY DATABASE", "VIEW ANY DEFINITION",
                    "ALTER ANY LOGIN", "ALTER ANY DATABASE", "CREATE ANY DATABASE", "ALTER TRACE", "SHUTDOWN",
                    "CONTROL SERVER");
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
        return Set.of("CONTROL", "CONTROL SERVER", "sysadmin", "db_owner", "db_securityadmin", "db_accessadmin").contains(privilege);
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
        serverPermissions(connection, out, memberships);
        return new PermissionList(out, memberships, complete);
    }

    /** Permessi e ruoli del server; dove le viste mancano (servizi gestiti) non si aggiungono. */
    private static void serverPermissions(Connection connection, List<Permission> out,
            Map<String, List<String>> memberships) {
        Securable server = new Securable(PermissionLevel.SYSTEM, "", "", "");
        try (var st = connection.createStatement()) {
            try (ResultSet rs = st.executeQuery("SELECT u.name, p.permission_name, p.state, g.name "
                    + "FROM sys.server_permissions p "
                    + "JOIN sys.server_principals u ON u.principal_id = p.grantee_principal_id "
                    + "LEFT JOIN sys.server_principals g ON g.principal_id = p.grantor_principal_id "
                    + "WHERE p.class = 100 AND u.name NOT LIKE '##%'")) {
                while (rs.next()) {
                    String state = rs.getString(3).strip();
                    out.add(new Permission(rs.getString(1), server, rs.getString(2), state.equals("D"),
                            state.equals("W"), rs.getString(4)));
                }
            }
            try (ResultSet rs = st.executeQuery("SELECT u.name, r.name FROM sys.server_role_members m "
                    + "JOIN sys.server_principals r ON r.principal_id = m.role_principal_id "
                    + "JOIN sys.server_principals u ON u.principal_id = m.member_principal_id")) {
                while (rs.next()) {
                    memberships.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(rs.getString(2));
                }
            }
            out.add(new Permission("sysadmin", server, "CONTROL SERVER", false, false, ""));
        } catch (SQLException e) {
            // Senza le viste del server restano i permessi del database.
        }
    }

    @Override
    public AdminStatement permission(PermissionAction action, Securable on, String privilege, String grantee,
            boolean grantable) {
        // Vale anche un privilegio letto dal server e non offerto in elenco: si copia e si revoca.
        if (!privilege.matches("[A-Z][A-Z_ ]*")) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.UNKNOWN_PRIVILEGE, privilege));
        }
        if (on.level() == PermissionLevel.SYSTEM) {
            return server(switch (action) {
                case GRANT -> "GRANT " + privilege + " TO " + q(grantee) + (grantable ? " WITH GRANT OPTION" : "") + ";";
                case DENY -> "DENY " + privilege + " TO " + q(grantee) + " CASCADE;";
                case REVOKE -> "REVOKE " + privilege + " FROM " + q(grantee) + " CASCADE;";
            });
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
                        SqlServerText.METADATA_PERMISSION.text()),
                new ServerView("operators", JobText.OPERATORS.text(), "SELECT name, enabled, email_address "
                        + "FROM msdb.dbo.sysoperators ORDER BY name", JobText.VIEW_PERMISSION.text()),
                new ServerView("alerts", JobText.ALERTS.text(), "SELECT a.name, a.enabled, a.message_id, a.severity, "
                        + "a.performance_condition, a.occurrence_count, a.last_occurrence_date, j.name AS job "
                        + "FROM msdb.dbo.sysalerts a LEFT JOIN msdb.dbo.sysjobs j ON j.job_id = a.job_id "
                        + "ORDER BY a.name", JobText.VIEW_PERMISSION.text()),
                new ServerView("mail-log", JobText.MAIL_LOG.text(), "SELECT TOP (500) send_request_date, sent_status, "
                        + "recipients, subject, sent_date FROM msdb.dbo.sysmail_allitems "
                        + "ORDER BY send_request_date DESC", JobText.VIEW_PERMISSION.text()),
                new ServerView(ServerView.ROW_POLICIES, SqlServerText.ROW_POLICIES.text(),
                        "SELECT SCHEMA_NAME(p.schema_id) AS [schema], p.name AS policy, p.is_enabled AS enabled, "
                                + "OBJECT_SCHEMA_NAME(pr.target_object_id) + '.' + OBJECT_NAME(pr.target_object_id) "
                                + "AS target, pr.predicate_type_desc AS type, pr.operation_desc AS operation, "
                                + "pr.predicate_definition AS predicate FROM sys.security_policies p "
                                + "JOIN sys.security_predicates pr ON pr.object_id = p.object_id ORDER BY 1, 2",
                        SqlServerText.RULES_HELP.text()),
                new ServerView(ServerView.MASKED_COLUMNS, SqlServerText.MASKED_COLUMNS.text(),
                        "SELECT OBJECT_SCHEMA_NAME(object_id) AS [schema], OBJECT_NAME(object_id) AS [table], "
                                + "name AS [column], masking_function AS [function] FROM sys.masked_columns "
                                + "WHERE is_masked = 1 ORDER BY 1, 2, 3",
                        SqlServerText.MASK_HELP.text()),
                new ServerView(ServerView.UNMASK, SqlServerText.UNMASK.text(),
                        "SELECT USER_NAME(grantee_principal_id) AS principal, state_desc AS state, class_desc AS "
                                + "scope, ISNULL(OBJECT_SCHEMA_NAME(major_id) + '.' + OBJECT_NAME(major_id), '') AS "
                                + "[object] FROM sys.database_permissions WHERE permission_name = 'UNMASK' "
                                + "UNION ALL SELECT USER_NAME(member_principal_id), 'db_owner', 'DATABASE', '' "
                                + "FROM sys.database_role_members WHERE role_principal_id = USER_ID('db_owner') "
                                + "ORDER BY 1",
                        SqlServerText.UNMASK_HELP.text()),
                new ServerView("labels", SqlServerText.LABELS.text(), LABELS, SqlServerText.RULES_HELP.text()),
                new ServerView("auditSpecs", SqlServerText.AUDIT_SPECS.text(),
                        "SELECT a.name AS audit, a.is_state_enabled AS audit_enabled, s.name AS specification, "
                                + "s.is_state_enabled AS enabled, d.audit_action_name AS action, "
                                + "ISNULL(OBJECT_SCHEMA_NAME(d.major_id) + '.' + OBJECT_NAME(d.major_id), '') AS "
                                + "[object] FROM sys.database_audit_specifications s "
                                + "JOIN sys.database_audit_specification_details d ON "
                                + "d.database_specification_id = s.database_specification_id "
                                + "JOIN sys.server_audits a ON a.audit_guid = s.audit_guid "
                                + "UNION ALL SELECT a.name, a.is_state_enabled, s.name, s.is_state_enabled, "
                                + "d.audit_action_name, '' FROM sys.server_audit_specifications s "
                                + "JOIN sys.server_audit_specification_details d ON "
                                + "d.server_specification_id = s.server_specification_id "
                                + "JOIN sys.server_audits a ON a.audit_guid = s.audit_guid ORDER BY 1, 3",
                        SqlServerText.AUDIT_PERMISSION.text()),
                new ServerView("auditLog", SqlServerText.AUDIT_LOG.text(),
                        "SELECT TOP (2000) f.event_time AS time_utc, f.server_principal_name AS [login], "
                                + "f.database_principal_name AS [user], f.action_id AS action, f.database_name AS "
                                + "[database], f.schema_name AS [schema], f.object_name AS [object], f.succeeded, "
                                + "f.statement FROM sys.server_file_audits a CROSS APPLY "
                                + "sys.fn_get_audit_file(a.log_file_path + '*.sqlaudit', DEFAULT, DEFAULT) f "
                                + "ORDER BY f.event_time DESC",
                        SqlServerText.AUDIT_COVERAGE.text()));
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
    public Optional<deer.client.db.admin.ConstraintSupport> constraints() {
        return Optional.of(new SqlServerConstraints(plugin));
    }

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
    public Optional<deer.client.db.jobs.ServerJobs> jobs() {
        return Optional.of(new SqlServerJobs());
    }

    @Override
    public List<ObjectFolder> serverFolders() {
        return List.of(new ObjectFolder(MetaKind.JOB, DbText.SQL_AGENT_JOBS.text(),
                "SELECT j.name, CASE WHEN j.enabled = 1 THEN 'attivo' ELSE 'spento' END FROM msdb.dbo.sysjobs j "
                        + "ORDER BY 1"),
                new ObjectFolder(MetaKind.DATABASE_TRIGGER, DbText.DATABASE_TRIGGERS.text(),
                        "SELECT name, CASE WHEN is_disabled = 1 THEN 'disabled' ELSE 'enabled' END "
                                + "FROM sys.triggers WHERE parent_class = 0 ORDER BY 1"),
                new ObjectFolder(MetaKind.PARTITION_FUNCTION, DbText.PARTITION_FUNCTIONS.text(),
                        "SELECT name, CAST(fanout AS varchar(10)) FROM sys.partition_functions ORDER BY 1"),
                new ObjectFolder(MetaKind.PARTITION_SCHEME, DbText.PARTITION_SCHEMES.text(),
                        "SELECT s.name, f.name FROM sys.partition_schemes s JOIN sys.partition_functions f "
                                + "ON f.function_id = s.function_id ORDER BY 1"),
                new ObjectFolder(MetaKind.LINKED_SERVER, DbText.LINKED_SERVERS.text(),
                        "SELECT name, data_source FROM sys.servers WHERE is_linked = 1 ORDER BY 1"),
                new ObjectFolder(MetaKind.ASSEMBLY, DbText.ASSEMBLIES.text(),
                        "SELECT name, permission_set_desc FROM sys.assemblies WHERE is_user_defined = 1 ORDER BY 1"),
                new ObjectFolder(MetaKind.CRYPTO_KEY, DbText.KEYS.text(),
                        "SELECT name, algorithm_desc FROM sys.symmetric_keys UNION ALL "
                                + "SELECT name, algorithm_desc FROM sys.asymmetric_keys ORDER BY 1"),
                new ObjectFolder(MetaKind.CERTIFICATE, DbText.CERTIFICATES.text(),
                        "SELECT name, CONVERT(varchar(19), expiry_date, 120) FROM sys.certificates "
                                + "WHERE name NOT LIKE '##%' ORDER BY 1"));
    }

    @Override
    public List<ObjectForm> forms(MetaNode node) {
        if (node.kind() == MetaKind.LINKED_SERVER) {
            return List.of(loginForm(node.name()));
        }
        return node.kind() == MetaKind.FOLDER && node.folderOf() == MetaKind.LINKED_SERVER
                ? List.of(linkedServerForm()) : new SqlServerStructureForms(plugin).forms(node);
    }

    @Override
    public Optional<deer.client.db.admin.FolderProperties> folderProperties(MetaNode folder) {
        String types = switch (folder.folderOf()) {
            case TABLE -> "'U'";
            case VIEW -> "'V'";
            case PROCEDURE -> "'P', 'PC'";
            case FUNCTION -> "'FN', 'IF', 'TF', 'FS', 'FT'";
            case SEQUENCE -> "'SO'";
            case SYNONYM -> "'SN'";
            case TRIGGER -> "'TR'";
            default -> null;
        };
        if (types == null || folder.schema() == null) {
            return Optional.empty();
        }
        return Optional.of(new deer.client.db.admin.FolderProperties("SELECT o.name, "
                + "CONVERT(varchar(16), o.modify_date, 120), (SELECT SUM(p.rows) FROM sys.partitions p "
                + "WHERE p.object_id = o.object_id AND p.index_id IN (0, 1)) FROM sys.objects o "
                + "WHERE SCHEMA_NAME(o.schema_id) = ? AND o.type IN (" + types + ")", List.of(folder.schema()),
                List.of(DbText.COL_MODIFIED.text(), DbText.COL_ROWS.text()), 0));
    }

    @Override
    public List<ObjectCommand> commands(MetaNode node) {
        return node.kind() != MetaKind.LINKED_SERVER ? new SqlServerStructureForms(plugin).commands(node)
                : List.of(new ObjectCommand(DbText.TEST_LINK.text(),
                        List.of(AdminStatement.of("EXEC sp_testlinkedserver " + unicode(node.name())))));
    }

    ObjectForm linkedServerForm() {
        return new ObjectForm(DbText.NEW_LINKED_SERVER.text(), List.of(
                ObjectForm.Field.of("name", DbText.FIELD_NAME.text(), ObjectForm.Type.TEXT),
                ObjectForm.Field.of("address", DbText.FIELD_ADDRESS.text(), ObjectForm.Type.TEXT),
                ObjectForm.Field.of("provider", DbText.FIELD_PROVIDER.text(), ObjectForm.Type.TEXT),
                ObjectForm.Field.of("user", DbText.FIELD_USER.text(), ObjectForm.Type.TEXT),
                ObjectForm.Field.of("password", DbText.FIELD_PASSWORD.text(), ObjectForm.Type.PASSWORD)), v -> {
                    if (v.get("name").isBlank() || v.get("address").isBlank()) {
                        return List.of();
                    }
                    List<AdminStatement> out = new ArrayList<>();
                    String provider = v.get("provider").isBlank() ? "MSOLEDBSQL" : v.get("provider").strip();
                    out.add(AdminStatement.of("EXEC sp_addlinkedserver @server = " + unicode(v.get("name").strip())
                            + ", @srvproduct = N'', @provider = " + unicode(provider) + ", @datasrc = "
                            + unicode(v.get("address").strip())));
                    if (!v.get("user").isBlank()) {
                        out.add(login(v.get("name").strip(), "", v.get("user").strip(), v.get("password")));
                    }
                    return out;
                });
    }

    private ObjectForm loginForm(String server) {
        return new ObjectForm(DbText.MAP_LOGIN.text(), List.of(
                ObjectForm.Field.of("local", DbText.FIELD_LOCAL_LOGIN.text(), ObjectForm.Type.TEXT),
                ObjectForm.Field.of("user", DbText.FIELD_USER.text(), ObjectForm.Type.TEXT),
                ObjectForm.Field.of("password", DbText.FIELD_PASSWORD.text(), ObjectForm.Type.PASSWORD)),
                v -> v.get("user").isBlank() ? List.of()
                        : List.of(login(server, v.get("local").strip(), v.get("user").strip(), v.get("password"))));
    }

    /** L'associazione di un accesso; la password compare solo nel testo che si esegue. */
    private static AdminStatement login(String server, String local, String user, String password) {
        String head = "EXEC sp_addlinkedsrvlogin @rmtsrvname = " + unicode(server) + ", @useself = 'FALSE'"
                + (local.isEmpty() ? "" : ", @locallogin = " + unicode(local)) + ", @rmtuser = " + unicode(user)
                + ", @rmtpassword = ";
        if (password.isEmpty()) {
            return AdminStatement.of(head + "NULL");
        }
        String literal = unicode(password);
        // Nei messaggi del server può tornare il testo o il letterale: si tolgono tutti e due.
        return new AdminStatement(head + literal, head + AdminStatement.MASK, List.of(literal, password));
    }

    /** Il DDL di un job dell'Agent: le chiamate che lo ricreano, con i suoi passi. */
    @Override
    public Optional<String> ddl(Connection connection, MetaNode node) throws SQLException {
        String other = switch (node.kind()) {
            case DATABASE_TRIGGER -> single(connection, "SELECT OBJECT_DEFINITION(object_id) FROM sys.triggers "
                    + "WHERE parent_class = 0 AND name = ?", node.name());
            case TYPE -> single(connection, "SELECT CASE WHEN t.is_table_type = 1 THEN NULL ELSE 'CREATE TYPE ' "
                    + "+ QUOTENAME(SCHEMA_NAME(t.schema_id)) + '.' + QUOTENAME(t.name) + ' FROM ' "
                    + "+ TYPE_NAME(t.system_type_id) + CASE WHEN TYPE_NAME(t.system_type_id) IN "
                    + "('varchar', 'char', 'varbinary', 'binary', 'nvarchar', 'nchar') THEN '(' + CASE "
                    + "WHEN t.max_length = -1 THEN 'max' ELSE CAST(CASE WHEN TYPE_NAME(t.system_type_id) "
                    + "IN ('nvarchar', 'nchar') THEN t.max_length / 2 ELSE t.max_length END AS varchar(10)) END "
                    + "+ ')' WHEN TYPE_NAME(t.system_type_id) IN ('decimal', 'numeric') THEN '(' "
                    + "+ CAST(t.precision AS varchar(3)) + ', ' + CAST(t.scale AS varchar(3)) + ')' ELSE '' END "
                    + "+ CASE WHEN t.is_nullable = 1 THEN ' NULL;' ELSE ' NOT NULL;' END END FROM sys.types t "
                    + "WHERE t.is_user_defined = 1 AND t.name = ? AND SCHEMA_NAME(t.schema_id) = ?", node.name(),
                    node.schema()) instanceof String scalar && !scalar.isBlank() ? scalar
                    : single(connection, SqlServerDefinitions.TABLE_TYPE, node.name(), node.schema());
            case PARTITION_FUNCTION -> single(connection, SqlServerDefinitions.PARTITION_FUNCTION, node.name());
            case PARTITION_SCHEME -> single(connection, SqlServerDefinitions.PARTITION_SCHEME, node.name());
            case LINKED_SERVER -> single(connection, SqlServerDefinitions.LINKED_SERVER, node.name());
            case ASSEMBLY -> single(connection, SqlServerDefinitions.ASSEMBLY, node.name());
            // Delle chiavi e dei certificati il server non dà un comando che li ricrei.
            case CRYPTO_KEY, CERTIFICATE -> "";
            default -> null;
        };
        if (other != null) {
            return Optional.of(other.isBlank() ? DdlWriter.unavailable(node) : other.strip() + "\n");
        }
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

    /** La prima colonna della prima riga, o vuoto. */
    private static String single(Connection connection, String sql, String... parameters) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                ps.setString(i + 1, parameters[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getString(1) != null ? rs.getString(1) : "";
            }
        }
    }

    @Override
    public Optional<Upkeep> upkeep() {
        return Optional.of(new SqlServerUpkeep(plugin));
    }

    // ------------------------------------------------------------------ indici e query

    @Override
    public Optional<UnusedIndexes> unusedIndexes() {
        return Optional.of(new UnusedIndexes(
                "SELECT o.name, i.name, COALESCE(us.user_seeks + us.user_scans + us.user_lookups, 0), "
                        + "CAST(SUM(ps.used_page_count) * 8 AS varchar(20)) + ' KB', "
                        + "CONVERT(varchar(16), (SELECT sqlserver_start_time FROM sys.dm_os_sys_info), 120) "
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
    public Optional<QueryHistory> queryHistory() {
        return Optional.of(new QueryHistory(
                "SELECT TOP (" + QueryHistory.MAX_COUNTERS + ") CONVERT(varchar(34), s.query_hash, 1), "
                        + "SUBSTRING(t.text, (s.statement_start_offset / 2) + 1, ((CASE s.statement_end_offset "
                        + "WHEN -1 THEN DATALENGTH(t.text) ELSE s.statement_end_offset END - s.statement_start_offset) "
                        + "/ 2) + 1), s.execution_count, s.total_elapsed_time / 1000.0, s.total_rows, "
                        + "DB_NAME(t.dbid), CONVERT(varchar(34), s.query_plan_hash, 1) "
                        + "FROM sys.dm_exec_query_stats s CROSS APPLY sys.dm_exec_sql_text(s.sql_handle) t "
                        + "ORDER BY s.total_elapsed_time DESC",
                "SELECT DATEDIFF(SECOND, '19700101', sqlserver_start_time) FROM sys.dm_os_sys_info",
                "SELECT DATEDIFF(SECOND, '19700101', CAST(SWITCHOFFSET(i.start_time, 0) AS datetime2)), "
                        + "CAST(q.query_id AS varchar(20)), t.query_sql_text, SUM(r.count_executions), "
                        + "SUM(r.avg_duration * r.count_executions) / 1000.0, "
                        + "SUM(r.avg_rowcount * r.count_executions), '', CONVERT(varchar(34), p.query_plan_hash, 1) "
                        + "FROM sys.query_store_runtime_stats r "
                        + "JOIN sys.query_store_runtime_stats_interval i "
                        + "ON i.runtime_stats_interval_id = r.runtime_stats_interval_id "
                        + "JOIN sys.query_store_plan p ON p.plan_id = r.plan_id "
                        + "JOIN sys.query_store_query q ON q.query_id = p.query_id "
                        + "JOIN sys.query_store_query_text t ON t.query_text_id = q.query_text_id "
                        + "WHERE i.start_time >= DATEADD(SECOND, {from}, CAST('19700101' AS datetimeoffset)) "
                        + "AND i.start_time < DATEADD(SECOND, {to}, CAST('19700101' AS datetimeoffset)) "
                        + "GROUP BY i.start_time, q.query_id, t.query_sql_text, p.query_plan_hash",
                SqlServerText.HISTORY_NOTICE.text()));
    }

    @Override
    public Optional<deer.client.db.advisor.QueryPlans> queryPlans() {
        return Optional.of(new SqlServerPlans(plugin));
    }

    @Override
    public Optional<deer.client.db.admin.ServerQueryHistory> serverQueryHistory() {
        return Optional.of(new SqlServerQueryHistory());
    }

    @Override
    public Optional<PlanStore> planStore() {
        return Optional.of(new SqlServerPlanStore());
    }

    @Override
    public Optional<IndexUsage> indexUsage() {
        return Optional.of(new IndexUsage(
                "SELECT o.name, i.name, COALESCE(us.user_seeks, 0), COALESCE(us.user_scans, 0), "
                        + "COALESCE(us.user_lookups, 0), COALESCE(us.user_updates, 0), "
                        + "CONVERT(varchar(16), (SELECT sqlserver_start_time FROM sys.dm_os_sys_info), 120) "
                        + "FROM sys.indexes i JOIN sys.objects o ON o.object_id = i.object_id AND o.type = 'U' "
                        + "LEFT JOIN sys.dm_db_index_usage_stats us ON us.object_id = i.object_id "
                        + "AND us.index_id = i.index_id AND us.database_id = DB_ID() "
                        + "WHERE SCHEMA_NAME(o.schema_id) = ? AND i.type > 0 ORDER BY 1, 2",
                SqlServerText.INDEX_USAGE_HELP.text()));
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

    // ------------------------------------------------------------------ regole, etichette e audit

    private static final String LABELS = "SELECT OBJECT_SCHEMA_NAME(major_id) AS [schema], OBJECT_NAME(major_id) AS "
            + "[table], COL_NAME(major_id, minor_id) AS [column], CAST(label AS nvarchar(256)) AS label, "
            + "CAST(information_type AS nvarchar(256)) AS information_type "
            + "FROM sys.sensitivity_classifications ORDER BY 1, 2, 3";

    @Override
    public Optional<String> labelsQuery() {
        return Optional.of(LABELS);
    }

    @Override
    public Optional<String> labelSql(MetaNode table, String column, String label, String informationType) {
        return Optional.of("ADD SENSITIVITY CLASSIFICATION TO " + qualified(table.schema(), table.name()) + "."
                + plugin.quoteIdentifier(column) + " WITH (LABEL = " + plugin.stringLiteral(label)
                + ", INFORMATION_TYPE = " + plugin.stringLiteral(informationType) + ")");
    }

    private String qualified(String schema, String table) {
        return plugin.quoteIdentifier(schema) + "." + plugin.quoteIdentifier(table);
    }

    @Override
    public List<String> rowRuleQueries(MetaNode table) {
        String object = "OBJECT_ID(" + plugin.stringLiteral(qualified(table.schema(), table.name())) + ")";
        return List.of("SELECT 1 FROM sys.security_predicates pr JOIN sys.security_policies p ON "
                        + "p.object_id = pr.object_id WHERE p.is_enabled = 1 AND pr.target_object_id = " + object,
                "SELECT 1 FROM sys.masked_columns WHERE is_masked = 1 AND object_id = " + object);
    }

    @Override
    public String maskSql(String schema, String table, String column, String function) {
        return "ALTER TABLE " + qualified(schema, table) + " ALTER COLUMN " + plugin.quoteIdentifier(column)
                + " ADD MASKED WITH (FUNCTION = " + plugin.stringLiteral(function) + ")";
    }

    @Override
    public String dropMaskSql(String schema, String table, String column) {
        return "ALTER TABLE " + qualified(schema, table) + " ALTER COLUMN " + plugin.quoteIdentifier(column)
                + " DROP MASKED";
    }

    @Override
    public String unmaskSql(String user, boolean grant) {
        return (grant ? "GRANT UNMASK TO " : "REVOKE UNMASK FROM ") + plugin.quoteIdentifier(user);
    }

    @Override
    public String rowPolicySql(String schema, String policy, boolean enabled) {
        return "ALTER SECURITY POLICY " + qualified(schema, policy) + " WITH (STATE = " + (enabled ? "ON" : "OFF")
                + ")";
    }

    private String like(String column, String part) {
        return part.isEmpty() ? "" : " AND " + column + " LIKE " + plugin.stringLiteral("%" + part + "%");
    }

    private String object(String schema, String table) {
        return "OBJECT_ID(" + plugin.stringLiteral(qualified(schema, table)) + ")";
    }

    @Override
    public Optional<String> auditLogSql(String from, String to, String user, String object, String action) {
        return Optional.of("SELECT TOP (2000) f.event_time AS time_utc, f.server_principal_name AS [login], "
                + "f.database_principal_name AS [user], f.action_id AS action, f.database_name AS [database], "
                + "f.schema_name AS [schema], f.object_name AS [object], f.succeeded, f.statement "
                + "FROM sys.server_file_audits a CROSS APPLY sys.fn_get_audit_file(a.log_file_path + "
                + "'*.sqlaudit', DEFAULT, DEFAULT) f WHERE f.event_time >= " + plugin.stringLiteral(from)
                + " AND f.event_time < DATEADD(day, 1, CAST(" + plugin.stringLiteral(to) + " AS date))"
                + like("f.server_principal_name", user) + like("f.object_name", object) + like("f.action_id", action)
                + " ORDER BY f.event_time DESC");
    }

    @Override
    public Optional<String> auditCoverageSql(String schema, String table) {
        String object = object(schema, table);
        return Optional.of("SELECT (SELECT COUNT(*) FROM sys.database_audit_specifications s JOIN "
                + "sys.database_audit_specification_details d ON d.database_specification_id = "
                + "s.database_specification_id WHERE s.is_state_enabled = 1 AND (d.major_id = " + object
                + " OR d.audit_action_name = 'SCHEMA_OBJECT_ACCESS_GROUP')) + (SELECT COUNT(*) FROM "
                + "sys.server_audit_specifications s JOIN sys.server_audit_specification_details d ON "
                + "d.server_specification_id = s.server_specification_id WHERE s.is_state_enabled = 1 AND "
                + "d.audit_action_name = 'SCHEMA_OBJECT_ACCESS_GROUP'), (SELECT CONVERT(varchar(10), "
                + "MIN(f.event_time), 23) FROM sys.server_file_audits a CROSS APPLY sys.fn_get_audit_file("
                + "a.log_file_path + '*.sqlaudit', DEFAULT, DEFAULT) f)");
    }

    @Override
    public Optional<String> auditRuleSql(String schema, String table, List<String> actions, String name,
            String audit) {
        String target = "OBJECT::" + qualified(schema, table);
        return Optional.of("CREATE DATABASE AUDIT SPECIFICATION " + plugin.quoteIdentifier(name)
                + " FOR SERVER AUDIT " + plugin.quoteIdentifier(audit) + " "
                + String.join(", ", actions.stream().map(a -> "ADD (" + a + " ON " + target + " BY public)")
                        .toList()) + " WITH (STATE = ON)");
    }

    @Override
    public Optional<String> tableReadersSql(String schema, String table) {
        return Optional.of("SELECT name FROM sys.database_principals WHERE type IN ('S', 'U', 'G', 'E', 'X') "
                + "AND name NOT IN ('sys', 'INFORMATION_SCHEMA', 'guest') AND name IN (SELECT USER_NAME("
                + "p.grantee_principal_id) FROM sys.database_permissions p WHERE p.state IN ('G', 'W') AND "
                + "p.permission_name = 'SELECT' AND (p.class = 0 OR p.major_id = " + object(schema, table)
                + " OR (p.class = 3 AND p.major_id = SCHEMA_ID(" + plugin.stringLiteral(schema) + "))) "
                + "UNION SELECT USER_NAME(m.member_principal_id) FROM sys.database_role_members m WHERE "
                + "USER_NAME(m.role_principal_id) IN ('db_datareader', 'db_owner')) ORDER BY 1");
    }

    @Override
    public Optional<String> maskedReadersSql(String schema, String table) {
        return tableReadersSql(schema, table).map(sql -> sql.replace(" ORDER BY 1", " AND name NOT IN ("
                + "SELECT USER_NAME(grantee_principal_id) FROM sys.database_permissions WHERE permission_name = "
                + "'UNMASK' AND state IN ('G', 'W') UNION SELECT USER_NAME(member_principal_id) FROM "
                + "sys.database_role_members WHERE USER_NAME(role_principal_id) = 'db_owner') ORDER BY 1"));
    }

    @Override
    public List<deer.client.db.admin.UpgradeCheck> upgradeChecks(String viewId) {
        return SqlServerUpgrade.checks(viewId);
    }

    /** Un catalogo del server collegato per cartella, con le sue tabelle e viste. */
    @Override
    public List<ObjectFolder> nestedFolders(java.sql.Connection connection, deer.client.db.MetaNode node)
            throws java.sql.SQLException {
        if (node.kind() != MetaKind.LINKED_SERVER) {
            return List.of();
        }
        List<ObjectFolder> out = new java.util.ArrayList<>();
        try (var ps = connection.prepareStatement("EXEC sp_catalogs @server_name = ?")) {
            ps.setString(1, node.name());
            try (var rs = ps.executeQuery()) {
                while (rs.next()) {
                    String catalog = rs.getString(1);
                    String from = plugin.quoteIdentifier(node.name()) + "." + plugin.quoteIdentifier(catalog);
                    out.add(new ObjectFolder(MetaKind.OTHER, deer.client.core.Explanation.of(deer.client.db.DbText.CATALOG_FOLDER, catalog),
                            "SELECT TABLE_SCHEMA + '.' + TABLE_NAME, TABLE_TYPE FROM " + from
                                    + ".INFORMATION_SCHEMA.TABLES ORDER BY 1"));
                }
            }
        }
        return out;
    }

    @Override
    public java.util.Optional<String> folderPermission(MetaKind kind) {
        return java.util.Optional.of(kind == MetaKind.LINKED_SERVER ? "VIEW ANY DEFINITION"
                : kind == MetaKind.JOB ? "SQLAgentReaderRole (msdb)" : "VIEW DEFINITION");
    }

    @Override
    public List<deer.client.db.admin.ServerView> tableViews(deer.client.db.MetaNode table) {
        String id = "OBJECT_ID(" + plugin.stringLiteral(plugin.qualified(table)) + ")";
        return List.of(
                new deer.client.db.admin.ServerView("ms.table.partitions",
                        deer.client.db.admin.WorkText.PARTITION_DETAILS.text(),
                        "SELECT p.partition_number, CONVERT(nvarchar(200), v.value) AS boundary, f.name AS filegroup, "
                                + "p.rows, p.data_compression_desc FROM sys.partitions p "
                                + "JOIN sys.indexes i ON i.object_id = p.object_id AND i.index_id = p.index_id "
                                + "LEFT JOIN sys.partition_schemes s ON s.data_space_id = i.data_space_id "
                                + "LEFT JOIN sys.destination_data_spaces d ON d.partition_scheme_id = s.data_space_id "
                                + "AND d.destination_id = p.partition_number "
                                + "LEFT JOIN sys.filegroups f ON f.data_space_id = COALESCE(d.data_space_id, "
                                + "i.data_space_id) LEFT JOIN sys.partition_range_values v "
                                + "ON v.function_id = s.function_id AND v.boundary_id = p.partition_number "
                                + "WHERE p.object_id = " + id + " AND p.index_id IN (0, 1) "
                                + "ORDER BY p.partition_number",
                        deer.client.db.admin.WorkText.PERMISSION.text()),
                new deer.client.db.admin.ServerView("ms.table.space",
                        deer.client.db.admin.WorkText.SPACE_DETAILS.text(),
                        "SELECT i.name AS index_name, i.type_desc, d.name AS data_space, "
                                + "SUM(s.reserved_page_count) * 8 AS reserved_kb, SUM(s.used_page_count) * 8 AS used_kb, "
                                + "SUM(s.row_count) AS row_count FROM sys.dm_db_partition_stats s "
                                + "JOIN sys.indexes i ON i.object_id = s.object_id AND i.index_id = s.index_id "
                                + "JOIN sys.data_spaces d ON d.data_space_id = i.data_space_id WHERE s.object_id = "
                                + id + " GROUP BY i.name, i.type_desc, d.name, i.index_id ORDER BY i.index_id",
                        deer.client.db.admin.WorkText.PERMISSION.text()));
    }

    @Override
    public java.util.Optional<String> tableOptionsSql(deer.client.db.MetaNode table) {
        return java.util.Optional.of("SELECT d.name AS filegroup FROM sys.indexes i JOIN sys.data_spaces d "
                + "ON d.data_space_id = i.data_space_id WHERE i.index_id IN (0, 1) AND i.object_id = OBJECT_ID("
                + plugin.stringLiteral(plugin.qualified(table)) + ")");
    }

    @Override
    public java.util.Optional<String> unavailableOptionsSql() {
        // Prima del 2016 SP1 il partizionamento è solo dell'edizione Enterprise.
        String old = "CAST(SERVERPROPERTY('ProductMajorVersion') AS int) < 13 "
                + "AND CAST(SERVERPROPERTY('EngineEdition') AS int) <> 3";
        return java.util.Optional.of("SELECT 'scheme', '', 'Partitioning' WHERE " + old
                + " UNION ALL SELECT 'key', '', 'Partitioning' WHERE " + old);
    }
    @Override
    public java.util.Optional<deer.client.db.admin.FileStore> fileStore() {
        return java.util.Optional.of(new SqlServerFileStore(plugin));
    }

    @Override
    public java.util.Optional<deer.client.db.admin.AssemblyStore> assemblyStore() {
        return java.util.Optional.of(new SqlServerAssemblies(plugin));
    }

    @Override
    public java.util.Optional<deer.client.db.admin.PolicyStore> policyStore() {
        return java.util.Optional.of(new SqlServerPolicyStore(plugin));
    }

    @Override
    public java.util.Optional<deer.client.db.admin.RuleProbe> ruleProbe(String actionId,
            java.util.Map<String, String> row, java.util.List<String> values) {
        return SqlServerRowRules.probe(plugin, actionId, row, values);
    }
}
