package deer.client.driver.oracle;

import deer.client.db.ObjectFolder;
import deer.client.db.admin.ObjectCommand;
import deer.client.db.admin.ObjectForm;
import deer.client.db.admin.ServerView;
import deer.client.db.DbText;
import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.DbProblem;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.admin.IndexUsage;
import deer.client.db.admin.UnusedIndexes;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.MaintenanceScope;
import deer.client.db.admin.MaintenanceTask;
import deer.client.db.admin.ObjectPrivilege;
import deer.client.db.admin.PartitionSupport;
import deer.client.db.admin.AccountSetting;
import deer.client.db.admin.Permission;
import deer.client.db.admin.PermissionAction;
import deer.client.db.admin.PermissionLevel;
import deer.client.db.admin.PermissionList;
import deer.client.db.admin.Securable;
import deer.client.db.admin.RoleFeatures;
import deer.client.db.admin.RoleInfo;
import deer.client.db.admin.RoleOption;
import deer.client.db.admin.RoleSpec;
import deer.client.db.admin.QueryHistory;
import deer.client.db.admin.SlowQueries;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.stream.Collectors;
import java.util.Map;
import java.util.HashMap;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * L'amministrazione di Oracle, l'essenziale: utenti e ruoli (da
 * {@code DBA_USERS} se chi legge può, altrimenti da {@code ALL_USERS}),
 * privilegi da {@code ALL_TAB_PRIVS}, {@code DBMS_STATS} e
 * {@code ALTER INDEX … REBUILD}, partizioni da {@code ALL_TAB_PARTITIONS},
 * il DDL di job, database link e code, query lente da {@code V$SQL}.
 */
final class OracleAdmin implements AdminDialect {
    @Override
    public java.util.Optional<deer.client.db.admin.PlanStore> planStore() {
        return java.util.Optional.of(new OraclePlanStore());
    }

    private final OraclePlugin plugin;

    OracleAdmin(OraclePlugin plugin) {
        this.plugin = plugin;
    }

    private String q(String identifier) {
        return plugin.quoteIdentifier(identifier);
    }

    @Override
    public Optional<deer.client.db.admin.SpaceDialect> space() {
        return Optional.of(new OracleSpace(plugin));
    }

    @Override
    public Optional<deer.client.db.admin.DatabaseManagement> management() {
        return Optional.of(new OracleParameters());
    }

    // ------------------------------------------------------------------ utenti e ruoli

    @Override
    public boolean supportsRoles() {
        return true;
    }

    @Override
    public RoleFeatures roleFeatures() {
        return new RoleFeatures(true, false, false, false, true, true,
                OracleText.ROLE_NOTE.text());
    }

    @Override
    public List<RoleOption> roleOptions() {
        return List.of(
                new RoleOption("ACCOUNT LOCK", DbText.ACCOUNT_LOCKED.text(), OracleText.ACCOUNT_LOCKED_HELP.text()),
                new RoleOption("PASSWORD EXPIRE", DbText.PASSWORD_EXPIRED.text(), DbText.PASSWORD_EXPIRED_HELP.text()));
    }

    @Override
    public List<RoleInfo> roles(Connection connection) throws SQLException {
        List<RoleInfo> out = new ArrayList<>();
        boolean dba = true;
        try (var st = connection.createStatement(); ResultSet rs = st.executeQuery("SELECT username, account_status "
                + "FROM dba_users WHERE oracle_maintained = 'N' ORDER BY 1")) {
            while (rs.next()) {
                String status = rs.getString(2) == null ? "" : rs.getString(2);
                Set<String> options = new LinkedHashSet<>();
                if (status.contains("LOCKED")) {
                    options.add("ACCOUNT LOCK");
                }
                if (status.contains("EXPIRED")) {
                    options.add("PASSWORD EXPIRE");
                }
                out.add(new RoleInfo(rs.getString(1), "", true, options, "", -1, List.of()));
            }
        } catch (SQLException e) {
            // Senza i permessi di DBA si vedono solo i nomi degli utenti.
            dba = false;
            try (var st = connection.createStatement(); ResultSet rs = st.executeQuery("SELECT username FROM all_users "
                    + "WHERE oracle_maintained = 'N' ORDER BY 1")) {
                while (rs.next()) {
                    out.add(new RoleInfo(rs.getString(1), "", true, Set.of(), "", -1, List.of()));
                }
            }
        }
        if (dba) {
            try (var st = connection.createStatement(); ResultSet rs = st.executeQuery(
                    "SELECT role FROM dba_roles WHERE oracle_maintained = 'N' ORDER BY 1")) {
                while (rs.next()) {
                    out.add(new RoleInfo(rs.getString(1), "", false, Set.of(), "", -1, List.of()));
                }
            }
            List<RoleInfo> withRoles = new ArrayList<>();
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT granted_role FROM dba_role_privs WHERE grantee = ? ORDER BY 1")) {
                for (RoleInfo r : out) {
                    ps.setString(1, r.name());
                    List<String> roles = new ArrayList<>();
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            roles.add(rs.getString(1));
                        }
                    }
                    withRoles.add(new RoleInfo(r.name(), "", r.canLogin(), r.options(), "", -1, roles));
                }
            }
            out = withRoles;
        }
        out.sort(java.util.Comparator.comparing(RoleInfo::name));
        return out;
    }

    @Override
    public List<String> builtInRoles(Connection connection) throws SQLException {
        List<String> out = new ArrayList<>();
        try (var st = connection.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT role FROM dba_roles WHERE oracle_maintained = 'Y' ORDER BY 1")) {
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
            StringBuilder tail = new StringBuilder();
            if (spec.options().contains("PASSWORD EXPIRE")) {
                tail.append(" PASSWORD EXPIRE");
            }
            if (spec.options().contains("ACCOUNT LOCK")) {
                tail.append(" ACCOUNT LOCK");
            }
            if (spec.hasPassword()) {
                out.add(withPassword("CREATE USER " + q(spec.name()) + " IDENTIFIED BY ", tail + ";", spec));
            } else {
                out.add(AdminStatement.of("CREATE USER " + q(spec.name()) + " NO AUTHENTICATION" + tail + ";"));
            }
            out.add(AdminStatement.of("GRANT CREATE SESSION TO " + q(spec.name()) + ";"));
        } else {
            out.add(AdminStatement.of("CREATE ROLE " + q(spec.name()) + ";"));
        }
        for (String r : spec.memberOf()) {
            out.add(AdminStatement.of("GRANT " + q(r) + " TO " + q(spec.name()) + ";"));
        }
        return out;
    }

    @Override
    public List<AdminStatement> alterRole(RoleInfo current, RoleSpec wanted) {
        check(wanted);
        if (!wanted.name().equals(current.name())) {
            throw new ExplainedArgumentException(Explanation.of(OracleProblem.NO_RENAME));
        }
        List<AdminStatement> out = new ArrayList<>();
        String who = q(current.name());
        if (current.canLogin()) {
            List<String> parts = new ArrayList<>();
            if (wanted.options().contains("PASSWORD EXPIRE") && !current.options().contains("PASSWORD EXPIRE")) {
                parts.add("PASSWORD EXPIRE");
            }
            boolean lock = wanted.options().contains("ACCOUNT LOCK");
            if (lock != current.options().contains("ACCOUNT LOCK")) {
                parts.add(lock ? "ACCOUNT LOCK" : "ACCOUNT UNLOCK");
            }
            String tail = (parts.isEmpty() ? "" : " " + String.join(" ", parts)) + ";";
            if (wanted.hasPassword()) {
                out.add(withPassword("ALTER USER " + who + " IDENTIFIED BY ", tail, wanted));
            } else if (!parts.isEmpty()) {
                out.add(AdminStatement.of("ALTER USER " + who + tail));
            }
        }
        for (String r : wanted.memberOf()) {
            if (!current.memberOf().contains(r)) {
                out.add(AdminStatement.of("GRANT " + q(r) + " TO " + who + ";"));
            }
        }
        for (String r : current.memberOf()) {
            if (!wanted.memberOf().contains(r)) {
                out.add(AdminStatement.of("REVOKE " + q(r) + " FROM " + who + ";"));
            }
        }
        return out;
    }

    @Override
    public List<AdminStatement> dropRole(RoleInfo role) {
        return List.of(AdminStatement.of((role.canLogin() ? "DROP USER " : "DROP ROLE ") + q(role.name()) + ";"));
    }

    /** La password tra virgolette doppie, come vuole Oracle: non può contenerne. */
    private AdminStatement withPassword(String head, String tail, RoleSpec spec) {
        char[] pw = spec.password().chars();
        try {
            String clear = new String(pw);
            if (clear.indexOf('"') >= 0) {
                throw new ExplainedArgumentException(Explanation.of(OracleProblem.QUOTE_IN_PASSWORD));
            }
            String literal = "\"" + clear + "\"";
            return new AdminStatement(head + literal + tail, head + "\"" + AdminStatement.MASK + "\"" + tail,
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

    private static final List<String> SYSTEM_PRIVILEGES = List.of("CREATE SESSION", "CREATE TABLE",
            "CREATE VIEW", "CREATE SEQUENCE", "CREATE PROCEDURE", "CREATE TRIGGER", "CREATE TYPE", "CREATE SYNONYM",
            "CREATE MATERIALIZED VIEW", "CREATE USER", "ALTER USER", "DROP USER", "CREATE ROLE", "CREATE ANY TABLE",
            "SELECT ANY TABLE", "INSERT ANY TABLE", "UPDATE ANY TABLE", "DELETE ANY TABLE", "DROP ANY TABLE",
            "EXECUTE ANY PROCEDURE", "GRANT ANY PRIVILEGE", "GRANT ANY ROLE", "ALTER SYSTEM", "ALTER DATABASE",
            "UNLIMITED TABLESPACE");

    @Override
    public List<PermissionLevel> permissionLevels() {
        return List.of(PermissionLevel.SYSTEM, PermissionLevel.OBJECT, PermissionLevel.COLUMN,
                PermissionLevel.ROUTINE, PermissionLevel.SEQUENCE, PermissionLevel.TYPE, PermissionLevel.DIRECTORY);
    }

    @Override
    public List<String> privileges(PermissionLevel level) {
        return switch (level) {
            case SYSTEM -> SYSTEM_PRIVILEGES;
            case OBJECT -> tablePrivileges();
            case COLUMN -> List.of("INSERT", "UPDATE", "REFERENCES");
            case ROUTINE, TYPE -> List.of("EXECUTE");
            case SEQUENCE -> List.of("SELECT", "ALTER");
            case DIRECTORY -> List.of("READ", "WRITE");
            default -> List.of();
        };
    }

    @Override
    public List<String> implicitRoles() {
        return List.of("PUBLIC");
    }

    @Override
    public boolean powerful(String privilege) {
        return privilege.contains(" ANY ") || Set.of("DBA", "SYSDBA", "ALTER SYSTEM", "ALTER DATABASE",
                "CREATE USER", "ALTER USER", "DROP USER", "IMP_FULL_DATABASE", "EXP_FULL_DATABASE")
                .contains(privilege);
    }

    @Override
    public PermissionList permissions(Connection connection) throws SQLException {
        List<Permission> out = new ArrayList<>();
        Map<String, List<String>> memberships = new HashMap<>();
        boolean complete = true;
        try {
            read(connection, "dba_sys_privs", "dba_tab_privs", "dba_col_privs", "dba_role_privs", "dba_objects",
                    out, memberships);
        } catch (SQLException e) {
            // Senza le viste di DBA si vede solo ciò che riguarda chi è collegato.
            out.clear();
            memberships.clear();
            complete = false;
            read(connection, null, "all_tab_privs", "all_col_privs", null, "all_objects", out, memberships);
        }
        return new PermissionList(out, memberships, complete);
    }

    private static void read(Connection connection, String system, String tables, String columns, String roles,
            String objects, List<Permission> out, Map<String, List<String>> memberships) throws SQLException {
        String owner = tables.startsWith("all_") ? "table_schema" : "owner";
        try (var st = connection.createStatement()) {
            try (ResultSet rs = st.executeQuery(system != null ? "SELECT grantee, privilege, admin_option FROM "
                    + system : "SELECT USER, privilege, admin_option FROM user_sys_privs")) {
                while (rs.next()) {
                    out.add(new Permission(rs.getString(1), new Securable(PermissionLevel.SYSTEM, "", "", ""),
                            rs.getString(2), false, "YES".equals(rs.getString(3)), ""));
                }
            }
            try (ResultSet rs = st.executeQuery("SELECT p.grantee, p." + owner + ", p.table_name, p.privilege, "
                    + "p.grantable, p.grantor, o.object_type FROM " + tables + " p LEFT JOIN " + objects
                    + " o ON o.owner = p." + owner + " AND o.object_name = p.table_name "
                    + "AND o.subobject_name IS NULL AND o.object_type NOT LIKE '% BODY' "
                    + "WHERE p." + owner + " NOT IN (SELECT username FROM all_users WHERE oracle_maintained = 'Y') "
                    + "OR o.object_type = 'DIRECTORY'")) {
                while (rs.next()) {
                    PermissionLevel level = switch (String.valueOf(rs.getString(7))) {
                        case "FUNCTION", "PROCEDURE", "PACKAGE" -> PermissionLevel.ROUTINE;
                        case "SEQUENCE" -> PermissionLevel.SEQUENCE;
                        case "TYPE" -> PermissionLevel.TYPE;
                        case "DIRECTORY" -> PermissionLevel.DIRECTORY;
                        default -> PermissionLevel.OBJECT;
                    };
                    out.add(new Permission(rs.getString(1), new Securable(level,
                            level == PermissionLevel.DIRECTORY ? "" : rs.getString(2), rs.getString(3), ""),
                            rs.getString(4), false, "YES".equals(rs.getString(5)), rs.getString(6)));
                }
            }
            try (ResultSet rs = st.executeQuery("SELECT grantee, " + owner + ", table_name, column_name, privilege, "
                    + "grantable, grantor FROM " + columns)) {
                while (rs.next()) {
                    out.add(new Permission(rs.getString(1), new Securable(PermissionLevel.COLUMN, rs.getString(2),
                            rs.getString(3), rs.getString(4)), rs.getString(5), false, "YES".equals(rs.getString(6)),
                            rs.getString(7)));
                }
            }
            try (ResultSet rs = st.executeQuery(roles != null ? "SELECT grantee, granted_role FROM " + roles
                    : "SELECT username, granted_role FROM user_role_privs")) {
                while (rs.next()) {
                    memberships.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(rs.getString(2));
                }
            }
        }
    }

    @Override
    public AdminStatement permission(PermissionAction action, Securable on, String privilege, String grantee,
            boolean grantable) {
        // Vale anche un privilegio letto dal server e non offerto in elenco: si copia e si revoca.
        if (action == PermissionAction.DENY || !privilege.matches("[A-Z][A-Z0-9_ ]*")) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.UNKNOWN_PRIVILEGE, privilege));
        }
        boolean grant = action == PermissionAction.GRANT;
        String who = grantee.equals("PUBLIC") ? "PUBLIC" : q(grantee);
        String preposition = grant ? " TO " : " FROM ";
        if (on.level() == PermissionLevel.SYSTEM) {
            return AdminStatement.of((grant ? "GRANT " : "REVOKE ") + privilege + preposition + who
                    + (grant && grantable ? " WITH ADMIN OPTION" : "") + ";");
        }
        boolean directory = on.level() == PermissionLevel.DIRECTORY;
        if (on.name().isEmpty() || !directory && on.schema().isEmpty()
                || on.level() == PermissionLevel.COLUMN && on.column().isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.NAME_REQUIRED));
        }
        // Oracle revoca solo l'intera tabella: la revoca di una colonna toglierebbe anche le altre.
        if (on.level() == PermissionLevel.COLUMN && !grant) {
            throw new ExplainedArgumentException(Explanation.of(OracleProblem.NO_COLUMN_REVOKE));
        }
        String target = directory ? "DIRECTORY " + q(on.name()) : q(on.schema()) + "." + q(on.name());
        String what = privilege + (on.level() == PermissionLevel.COLUMN ? " (" + q(on.column()) + ")" : "");
        return AdminStatement.of((grant ? "GRANT " : "REVOKE ") + what + " ON " + target + preposition + who
                + (grant && grantable ? " WITH GRANT OPTION" : "") + ";");
    }

    @Override
    public List<ServerView> serverViews() {
        var help = deer.client.db.jobs.JobText.VIEW_PERMISSION.text();
        return List.of(
                view("profiles", OracleText.PROFILES, "SELECT profile, resource_name, resource_type, limit "
                        + "FROM dba_profiles ORDER BY 1, 2"),
                view("quotas", OracleText.QUOTAS, "SELECT username, tablespace_name, bytes, "
                        + "CASE WHEN max_bytes = -1 THEN 'UNLIMITED' ELSE TO_CHAR(max_bytes) END "
                        + "FROM dba_ts_quotas ORDER BY 1, 2"),
                view("role-members", OracleText.ROLE_MEMBERS, "SELECT granted_role, grantee, admin_option, "
                        + "default_role FROM dba_role_privs ORDER BY 1, 2"),
                view("proxy-users", OracleText.PROXY_USERS, "SELECT proxy, client, authentication FROM dba_proxies "
                        + "ORDER BY 1, 2"),
                new ServerView("chain-steps", deer.client.db.jobs.JobText.CHAIN_STEPS.text(),
                        "SELECT owner, job_name, chain_name, step_name, state, error_code, start_date, end_date "
                        + "FROM all_scheduler_running_chains ORDER BY 1, 2, 4", help),
                new ServerView("dbms-job", deer.client.db.jobs.JobText.OLD_JOBS.text(),
                        "SELECT job, schema_user, what, interval, next_date, broken, failures FROM all_jobs "
                        + "ORDER BY job", help),
                new ServerView("rowPolicies.oracle", OracleText.ROW_POLICIES.text(),
                        "SELECT object_owner, object_name, policy_name, enable, sel, ins, upd, del, function, "
                                + "package FROM all_policies ORDER BY 1, 2, 3", OracleText.RULES_HELP.text()),
                new ServerView("redaction", OracleText.REDACTION.text(),
                        "SELECT object_owner, object_name, column_name, function_type FROM redaction_columns "
                                + "ORDER BY 1, 2, 3", OracleText.REDACTION_HELP.text()),
                new ServerView("exemptUsers", OracleText.EXEMPT.text(),
                        "SELECT grantee, privilege FROM dba_sys_privs WHERE privilege IN "
                                + "('EXEMPT REDACTION POLICY', 'EXEMPT ACCESS POLICY') ORDER BY 2, 1",
                        OracleText.RULES_HELP.text()),
                new ServerView("contexts", OracleText.CONTEXTS.text(),
                        "SELECT namespace, schema, package FROM all_context ORDER BY 1",
                        OracleText.RULES_HELP.text()),
                new ServerView("auditSpecs", OracleText.AUDIT_POLICIES.text(),
                        "SELECT * FROM audit_unified_enabled_policies ORDER BY 1, 2",
                        OracleText.AUDIT_PERMISSION.text()),
                new ServerView("fineAudit", OracleText.FINE_AUDIT.text(),
                        "SELECT object_schema, object_name, policy_name, policy_column, enabled, sel, ins, upd, del "
                                + "FROM all_audit_policies ORDER BY 1, 2, 3", OracleText.AUDIT_PERMISSION.text()),
                new ServerView("auditLog", OracleText.AUDIT_LOG.text(),
                        "SELECT event_timestamp, dbusername, action_name, object_schema, object_name, return_code, "
                                + "sql_text FROM unified_audit_trail ORDER BY event_timestamp DESC "
                                + "FETCH FIRST 2000 ROWS ONLY", OracleText.AUDIT_COVERAGE.text()));
    }

    private static ServerView view(String id, OracleText title, String sql) {
        return new ServerView(id, title.text(), sql, OracleText.DBA_PERMISSION.text());
    }

    // ------------------------------------------------------------------ impostazioni e profili

    @Override
    public List<AccountSetting> accountSettings() {
        return List.of(AccountSetting.PROFILE, AccountSetting.DEFAULT_TABLESPACE,
                AccountSetting.TEMPORARY_TABLESPACE, AccountSetting.QUOTA, AccountSetting.DEFAULT_ROLE);
    }

    @Override
    public AdminStatement accountSetting(AccountSetting setting, String user, String value, String quota) {
        if (user.isBlank() || value.isBlank()) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.NAME_REQUIRED));
        }
        String head = "ALTER USER " + q(user.strip()) + " ";
        String v = value.strip();
        return AdminStatement.of(head + switch (setting) {
            case PROFILE -> "PROFILE " + q(v);
            case DEFAULT_TABLESPACE -> "DEFAULT TABLESPACE " + q(v);
            case TEMPORARY_TABLESPACE -> "TEMPORARY TABLESPACE " + q(v);
            case QUOTA -> "QUOTA " + limit(quota, "UNLIMITED|[0-9]+[KMGT]?") + " ON " + q(v);
            case DEFAULT_ROLE -> "DEFAULT ROLE " + (v.equalsIgnoreCase("ALL") || v.equalsIgnoreCase("NONE")
                    ? v.toUpperCase(java.util.Locale.ROOT)
                    : Arrays.stream(v.split(",")).map(r -> q(r.strip())).collect(Collectors.joining(", ")));
            case DEFAULT_SCHEMA -> throw new ExplainedArgumentException(Explanation.of(DbProblem.NAME_REQUIRED));
        } + ";");
    }

    private static String limit(String value, String pattern) {
        String v = value == null ? "" : value.strip().toUpperCase(java.util.Locale.ROOT);
        if (!v.matches(pattern)) {
            throw new ExplainedArgumentException(Explanation.of(OracleProblem.BAD_LIMIT, v));
        }
        return v;
    }

    @Override
    public List<String> profileLimits() {
        return List.of("SESSIONS_PER_USER", "CPU_PER_SESSION", "CONNECT_TIME", "IDLE_TIME",
                "FAILED_LOGIN_ATTEMPTS", "PASSWORD_LIFE_TIME", "PASSWORD_REUSE_TIME", "PASSWORD_REUSE_MAX",
                "PASSWORD_LOCK_TIME", "PASSWORD_GRACE_TIME");
    }

    @Override
    public AdminStatement createProfile(String name, Map<String, String> limits) {
        if (name.isBlank() || limits.isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.NAME_REQUIRED));
        }
        StringBuilder sql = new StringBuilder("CREATE PROFILE " + q(name.strip()) + " LIMIT");
        for (String key : profileLimits()) {
            if (limits.containsKey(key)) {
                sql.append(' ').append(key).append(' ')
                        .append(limit(limits.get(key), "UNLIMITED|DEFAULT|[0-9]+"));
            }
        }
        return AdminStatement.of(sql.append(';').toString());
    }

    // ------------------------------------------------------------------ privilegi

    @Override
    public List<String> tablePrivileges() {
        return List.of("SELECT", "INSERT", "UPDATE", "DELETE", "ALTER", "INDEX", "REFERENCES");
    }

    @Override
    public List<ObjectPrivilege> privilegesOf(Connection connection, String catalog, String schema, RoleInfo role)
            throws SQLException {
        List<ObjectPrivilege> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT table_name, privilege FROM all_tab_privs "
                + "WHERE table_schema = ? AND grantee = ? ORDER BY 1, 2")) {
            ps.setString(1, schema);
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
                new MaintenanceTask("gather", "DBMS_STATS.GATHER_*_STATS",
                        OracleText.GATHER.text(),
                        List.of("CASCADE"),
                        Set.of(MaintenanceScope.TABLE, MaintenanceScope.SCHEMA, MaintenanceScope.DATABASE)),
                new MaintenanceTask("rebuild", "ALTER INDEX … REBUILD",
                        OracleText.REBUILD.text(),
                        List.of("ONLINE"), Set.of(MaintenanceScope.INDEX)));
        return all.stream().filter(t -> t.scopes().contains(scope)).toList();
    }

    @Override
    public List<String> maintenanceSql(MaintenanceTask task, Set<String> options, MetaNode target) {
        return switch (task.id()) {
            case "gather" -> {
                String cascade = options.contains("CASCADE") ? ", cascade => TRUE" : "";
                if (target == null) {
                    yield List.of("BEGIN\n  DBMS_STATS.GATHER_DATABASE_STATS(" + cascade.replaceFirst("^, ", "")
                            + ");\nEND;");
                }
                // I nomi tra virgolette dentro il letterale: senza, DBMS_STATS li porta in maiuscolo e
                // non trova una tabella dal nome minuscolo (ORA-20000).
                yield List.of("BEGIN\n  DBMS_STATS.GATHER_TABLE_STATS(ownname => " + plugin.stringLiteral(
                        plugin.quoteIdentifier(target.schema())) + ", tabname => " + plugin.stringLiteral(
                        plugin.quoteIdentifier(target.name())) + cascade + ");\nEND;");
            }
            case "rebuild" -> {
                if (target == null || target.kind() != MetaKind.INDEX) {
                    throw new ExplainedArgumentException(Explanation.of(OracleProblem.INDEX_REQUIRED));
                }
                MetaNode index = new MetaNode(MetaKind.INDEX, target.name(), target.catalog(), target.schema(), null,
                        null, "", true);
                yield List.of("ALTER INDEX " + plugin.qualified(index) + " REBUILD"
                        + (options.contains("ONLINE") ? " ONLINE" : "") + ";");
            }
            default -> AdminDialect.super.maintenanceSql(task, options, target);
        };
    }

    // ------------------------------------------------------------------ partizioni e oggetti

    /** {@code HIGH_VALUE} è un {@code LONG}, che non si concatena: si mostrano posizione e righe. */
    @Override
    public Optional<deer.client.db.admin.ConstraintSupport> constraints() {
        return Optional.of(new OracleConstraints(plugin));
    }

    @Override
    public Optional<PartitionSupport> partitions() {
        return Optional.of(new PartitionSupport(
                "SELECT 1 FROM all_part_tables WHERE owner = ? AND table_name = ?",
                "SELECT partition_name, 'posizione ' || partition_position || ' · ~' || NVL(num_rows, 0) || ' righe' "
                        + "FROM all_tab_partitions WHERE table_owner = ? AND table_name = ? ORDER BY partition_position",
                "VALUES LESS THAN (DATE '2027-01-01')", true, false, true));
    }

    @Override
    public String createPartitionSql(MetaNode table, String name, String bounds) {
        String b = bounds == null ? "" : bounds.strip();
        if (b.isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.BOUNDS_REQUIRED,
                    "VALUES LESS THAN (DATE '2027-01-01')"));
        }
        return "ALTER TABLE " + plugin.qualified(table) + " ADD PARTITION " + q(name) + " " + b + ";";
    }

    @Override
    public String dropPartitionSql(MetaNode table, MetaNode partition) {
        return "ALTER TABLE " + plugin.qualified(table) + " DROP PARTITION " + q(partition.name()) + ";";
    }

    @Override
    public Optional<deer.client.db.jobs.ServerJobs> jobs() {
        return Optional.of(new OracleJobs(plugin));
    }

    // ------------------------------------------------------------------ azioni sugli oggetti

    @Override
    public List<ObjectFolder> serverFolders() {
        List<ObjectFolder> folders = new java.util.ArrayList<>(List.of(
                new ObjectFolder(MetaKind.DIRECTORY, DbText.DIRECTORIES.text(),
                        "SELECT directory_name, directory_path FROM all_directories ORDER BY 1"),
                new ObjectFolder(MetaKind.PUBLIC_SYNONYM, DbText.PUBLIC_SYNONYMS.text(),
                        "SELECT synonym_name, table_owner || '.' || table_name FROM all_synonyms "
                                + "WHERE owner = 'PUBLIC' AND table_owner NOT IN "
                                + "(SELECT username FROM all_users WHERE oracle_maintained = 'Y') ORDER BY 1")));
        folders.addAll(OracleApex.folders());
        return folders;
    }

    /** Il nome di un database link va nell'istruzione senza virgolette: solo i caratteri che può avere. */
    static String linkName(String name) {
        String s = name.strip();
        if (!s.matches("[\\p{L}][\\p{L}0-9_$#.@]*")) {
            throw new IllegalArgumentException(s);
        }
        return s;
    }

    @Override
    public List<ObjectForm> forms(MetaNode node) {
        OracleStructureForms structure = new OracleStructureForms(plugin);
        if (node.kind() != MetaKind.FOLDER || node.folderOf() == MetaKind.TABLE) {
            return structure.forms(node);
        }
        return switch (node.folderOf()) {
            case DB_LINK -> List.of(databaseLinkForm());
            case DIRECTORY -> List.of(directoryForm());
            case MATERIALIZED_VIEW -> List.of(materializedViewForm(node.schema()));
            default -> List.of();
        };
    }

    ObjectForm databaseLinkForm() {
        return new ObjectForm(DbText.NEW_DB_LINK.text(), List.of(
                ObjectForm.Field.of("name", DbText.FIELD_NAME.text(), ObjectForm.Type.TEXT),
                ObjectForm.Field.of("user", DbText.FIELD_USER.text(), ObjectForm.Type.TEXT),
                ObjectForm.Field.of("password", DbText.FIELD_PASSWORD.text(), ObjectForm.Type.PASSWORD),
                ObjectForm.Field.of("address", DbText.FIELD_ADDRESS.text(), ObjectForm.Type.TEXT),
                ObjectForm.Field.of("public", DbText.FIELD_PUBLIC.text(), ObjectForm.Type.CHECK)), v -> {
                    String password = v.get("password");
                    // Fra virgolette la password non può contenerne altre.
                    if (v.get("name").isBlank() || v.get("user").isBlank() || password.isEmpty()
                            || password.indexOf('"') >= 0 || v.get("address").isBlank()) {
                        return List.of();
                    }
                    String head = "CREATE " + ("true".equals(v.get("public")) ? "PUBLIC " : "") + "DATABASE LINK "
                            + linkName(v.get("name")) + "\nCONNECT TO " + q(v.get("user").strip())
                            + " IDENTIFIED BY \"";
                    String tail = "\"\nUSING " + plugin.stringLiteral(v.get("address").strip());
                    return List.of(new AdminStatement(head + password + tail, head + AdminStatement.MASK + tail,
                            List.of(password)));
                });
    }

    private ObjectForm directoryForm() {
        return new ObjectForm(DbText.NEW_DIRECTORY.text(), List.of(
                ObjectForm.Field.of("name", DbText.FIELD_NAME.text(), ObjectForm.Type.TEXT),
                ObjectForm.Field.of("path", DbText.FIELD_PATH.text(), ObjectForm.Type.TEXT)),
                v -> v.get("name").isBlank() || v.get("path").isBlank() ? List.of()
                        : List.of(AdminStatement.of("CREATE DIRECTORY " + q(v.get("name").strip()) + " AS "
                                + plugin.stringLiteral(v.get("path").strip()))));
    }

    private ObjectForm materializedViewForm(String schema) {
        return new ObjectForm(DbText.NEW_MVIEW.text(), List.of(
                ObjectForm.Field.of("name", DbText.FIELD_NAME.text(), ObjectForm.Type.TEXT),
                new ObjectForm.Field("method", DbText.FIELD_METHOD.text(), ObjectForm.Type.CHOICE,
                        List.of("FORCE", "FAST", "COMPLETE")),
                new ObjectForm.Field("build", DbText.FIELD_BUILD.text(), ObjectForm.Type.CHOICE,
                        List.of("IMMEDIATE", "DEFERRED")),
                ObjectForm.Field.of("query", DbText.FIELD_QUERY.text(), ObjectForm.Type.MULTILINE)), v -> {
                    String query = deer.client.db.DatabasePlugin.stripTerminator(v.get("query"));
                    if (v.get("name").isBlank() || query.isBlank()) {
                        return List.of();
                    }
                    MetaNode view = new MetaNode(MetaKind.MATERIALIZED_VIEW, v.get("name").strip(), null, schema,
                            null, null, "", true);
                    return List.of(AdminStatement.of("CREATE MATERIALIZED VIEW " + plugin.qualified(view)
                            + "\nBUILD " + v.get("build") + "\nREFRESH " + v.get("method") + " ON DEMAND AS\n"
                            + query));
                });
    }

    @Override
    public Optional<deer.client.db.admin.FolderProperties> folderProperties(MetaNode folder) {
        String type = switch (folder.folderOf()) {
            case TABLE, VIEW, PROCEDURE, FUNCTION, PACKAGE, TRIGGER, SEQUENCE, SYNONYM, TYPE ->
                    folder.folderOf().name();
            case MATERIALIZED_VIEW -> "MATERIALIZED VIEW";
            default -> null;
        };
        if (type == null || folder.schema() == null) {
            return Optional.empty();
        }
        return Optional.of(new deer.client.db.admin.FolderProperties("SELECT o.object_name, o.status, "
                + "TO_CHAR(o.last_ddl_time, 'YYYY-MM-DD HH24:MI'), t.num_rows FROM all_objects o "
                + "LEFT JOIN all_tables t ON t.owner = o.owner AND t.table_name = o.object_name "
                + "WHERE o.owner = ? AND o.object_type = ?", List.of(folder.schema(), type),
                List.of(DbText.COL_STATUS.text(), DbText.COL_MODIFIED.text(), DbText.COL_ROWS.text()), 1));
    }

    @Override
    public List<ObjectCommand> commands(MetaNode node) {
        if (node.kind() == MetaKind.DB_LINK) {
            return List.of(new ObjectCommand(DbText.TEST_LINK.text(),
                    List.of(AdminStatement.of("SELECT 1 FROM DUAL@" + linkName(node.name())))));
        }
        if (node.kind() != MetaKind.MATERIALIZED_VIEW) {
            return new OracleStructureForms(plugin).commands(node);
        }
        return List.of(refresh(DbText.REFRESH_COMPLETE, node, "C"), refresh(DbText.REFRESH_FAST, node, "F"));
    }

    private ObjectCommand refresh(DbText label, MetaNode view, String method) {
        return new ObjectCommand(label.text(), List.of(AdminStatement.of("BEGIN DBMS_MVIEW.REFRESH("
                + plugin.stringLiteral(plugin.qualified(view)) + ", method => '" + method + "'); END;")));
    }

    /** I permessi sulla directory, come {@code GRANT}. */
    private String directoryGrants(Connection c, MetaNode node) throws SQLException {
        StringBuilder sb = new StringBuilder();
        try (PreparedStatement ps = c.prepareStatement("SELECT privilege, grantee FROM all_tab_privs "
                + "WHERE table_name = ? AND type = 'DIRECTORY' ORDER BY grantee, privilege")) {
            ps.setString(1, node.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    sb.append("GRANT ").append(rs.getString(1)).append(" ON DIRECTORY ").append(q(node.name()))
                            .append(" TO ").append(q(rs.getString(2))).append(";\n");
                }
            }
        }
        return sb.toString();
    }

    /** Gli oggetti dell'amministrazione da {@code DBMS_METADATA}; una coda con i suoi dati principali. */
    @Override
    public Optional<String> ddl(Connection connection, MetaNode node) throws SQLException {
        String type = switch (node.kind()) {
            case JOB -> "PROCOBJ";
            case DB_LINK -> "DB_LINK";
            case PARTITION -> "TABLE";
            case TYPE -> "TYPE";
            case DIRECTORY -> "DIRECTORY";
            case PUBLIC_SYNONYM -> "SYNONYM";
            case REFRESH_GROUP -> "REFGROUP";
            default -> null;
        };
        if (node.kind() == MetaKind.QUEUE) {
            return Optional.of(queueDdl(connection, node));
        }
        if (node.kind() == MetaKind.MVIEW_LOG) {
            String log = OraclePlugin.dependentMetadata(connection, "MATERIALIZED_VIEW_LOG", node);
            return Optional.of(log.isEmpty() ? deer.client.db.DdlWriter.unavailable(node) : log + "\n");
        }
        if (type == null) {
            return Optional.empty();
        }
        try (CallableStatement cs = connection.prepareCall("BEGIN DBMS_METADATA.SET_TRANSFORM_PARAM("
                + "DBMS_METADATA.SESSION_TRANSFORM, 'SQLTERMINATOR', TRUE); END;")) {
            cs.execute();
        }
        try (PreparedStatement ps = connection.prepareStatement("SELECT DBMS_METADATA.GET_DDL(?, ?, ?) FROM DUAL")) {
            ps.setString(1, type);
            ps.setString(2, node.kind() == MetaKind.PARTITION ? node.table() : node.name());
            ps.setString(3, node.kind() == MetaKind.PUBLIC_SYNONYM ? "PUBLIC" : node.schema());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && rs.getString(1) != null) {
                    return Optional.of(rs.getString(1).strip() + "\n"
                            + (node.kind() == MetaKind.DIRECTORY
                                    ? directoryGrants(connection, node) + directoryFiles(connection, node) : ""));
                }
            }
        }
        return Optional.empty();
    }

    private String queueDdl(Connection c, MetaNode node) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT queue_table, queue_type, max_retries, retry_delay, "
                + "enqueue_enabled, dequeue_enabled, user_comment FROM all_queues WHERE owner = ? AND name = ?")) {
            ps.setString(1, node.schema());
            ps.setString(2, node.name());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return deer.client.db.DdlWriter.unavailable(node);
                }
                return "BEGIN\n  DBMS_AQADM.CREATE_QUEUE(queue_name => " + plugin.stringLiteral(node.schema() + "."
                        + node.name()) + ", queue_table => " + plugin.stringLiteral(node.schema() + "."
                        + rs.getString(1)) + ", max_retries => " + rs.getInt(3) + ", retry_delay => " + rs.getInt(4)
                        + (rs.getString(7) == null ? "" : ", comment => " + plugin.stringLiteral(rs.getString(7)))
                        + ");\nEND;\n/\n" + deer.client.db.SqlComment.of(OracleNote.QUEUE, rs.getString(2),
                                rs.getString(5).strip(), rs.getString(6).strip()) + "\n";
            }
        }
    }

    // ------------------------------------------------------------------ istanza

    @Override
    public java.util.Optional<deer.client.db.admin.InstancePower> instancePower() {
        return java.util.Optional.of(new OraclePower());
    }

    @Override
    public List<deer.client.db.admin.ServerView> instanceViews() {
        return OracleInstance.views();
    }

    @Override
    public Optional<deer.client.db.admin.NetworkFiles> networkFiles() {
        return Optional.of(new OracleNetwork());
    }

    @Override
    public Optional<deer.client.db.admin.Obfuscation> obfuscation() {
        return Optional.of(new OracleObfuscation(plugin));
    }

    @Override
    public Optional<String> affectedQuery(String actionId, java.util.Map<String, String> row) {
        return actionId.equals("edition.drop") ? OracleEditions.lost(plugin, row) : Optional.empty();
    }

    @Override
    public Optional<deer.client.db.admin.ProgramUpload> programUpload() {
        return Optional.of(new OracleJavaUpload());
    }

    @Override
    public Optional<String> interruptedWorkQuery() {
        return Optional.of(OracleRedefinition.INTERRUPTED_SQL);
    }

    @Override
    public List<deer.client.db.admin.ServerPanel> panels() {
        return List.of(OracleRestore.panel(), OracleRedefinition.panel(),
                OracleEditions.panel(), OracleNetwork.panel(),
                OracleCatalogObjects.panel(), OracleResources.panel(), OracleAsm.panel(), OracleApex.panel(), OracleUpgrade.panel());
    }

    @Override
    public List<deer.client.db.admin.InstanceAction> instanceActions(String viewId) {
        if (viewId.startsWith(OracleRestore.PREFIX)) {
            return OracleRestore.actions(viewId, plugin);
        }
        if (viewId.startsWith(OracleRedefinition.PREFIX)) {
            return OracleRedefinition.actions(viewId, plugin);
        }
        if (viewId.startsWith(OracleEditions.PREFIX)) {
            return OracleEditions.actions(viewId, plugin);
        }
        if (viewId.startsWith(OracleResources.PREFIX)) {
            return OracleResources.actions(viewId, plugin);
        }
        if (viewId.startsWith(OracleAsm.PREFIX)) {
            return OracleAsm.actions(viewId, plugin);
        }
        if (viewId.startsWith(OracleApex.PREFIX)) {
            return OracleApex.actions(viewId, plugin);
        }
        if (viewId.startsWith(OracleUpgrade.PREFIX)) {
            return OracleUpgrade.actions(plugin);
        }
        if (viewId.startsWith(OracleCatalogObjects.PREFIX)) {
            return OracleCatalogObjects.actions(viewId, plugin);
        }
        if (viewId.startsWith("trg.")) {
            return OracleTriggers.actions(plugin);
        }
        if (viewId.startsWith("mem.")) {
            return OracleMemory.actions(viewId);
        }
        if (viewId.startsWith("inm.")) {
            return OracleInMemory.actions(viewId, plugin);
        }
        if (viewId.startsWith("imt.")) {
            return OracleImmutable.actions(viewId, plugin);
        }
        if (viewId.startsWith("rls.")) {
            return OracleRowRules.actions(viewId);
        }
        return viewId.startsWith("aq.") ? OracleQueues.actions(viewId, plugin)
                : OracleInstance.actions(viewId, plugin);
    }

    @Override
    public List<deer.client.db.admin.ToolArea> toolAreas() {
        return List.of(OracleQueues.area(), OracleTriggers.area(), OracleMemory.area(), OracleInMemory.area(),
                OracleImmutable.area(), OracleRowRules.area());
    }

    @Override
    public List<Explanation> instanceWarnings(String viewId, List<java.util.Map<String, String>> rows) {
        if (viewId.equals("rls.options")) {
            return rows.stream().filter(r -> "FALSE".equalsIgnoreCase(r.get("AVAILABLE")))
                    .map(r -> Explanation.of(deer.client.db.admin.ToolText.RLS_OPTION_OFF, r.get("FEATURE"))).toList();
        }
        if (viewId.startsWith("mem.")) {
            return OracleMemory.warnings(viewId, rows);
        }
        if (viewId.startsWith(OracleRestore.PREFIX)) {
            return OracleRestore.warnings(viewId, rows);
        }
        if (viewId.startsWith(OracleResources.PREFIX)) {
            return OracleResources.warnings(viewId, rows);
        }
        if (viewId.startsWith(OracleAsm.PREFIX)) {
            return OracleAsm.warnings(viewId, rows);
        }
        return OracleInstance.warnings(viewId, rows);
    }

    // ------------------------------------------------------------------ query

    @Override
    public Optional<QueryHistory> queryHistory() {
        return Optional.of(new QueryHistory(
                "SELECT sql_id, sql_fulltext, executions, elapsed_time / 1000, rows_processed, parsing_schema_name, "
                        + "TO_CHAR(plan_hash_value) FROM v$sql WHERE executions > 0 ORDER BY elapsed_time DESC "
                        + "FETCH FIRST " + QueryHistory.MAX_COUNTERS + " ROWS ONLY",
                "SELECT ROUND((startup_time - DATE '1970-01-01') * 86400) FROM v$instance",
                "SELECT ROUND((CAST(SYS_EXTRACT_UTC(FROM_TZ(n.end_interval_time, TO_CHAR(SYSTIMESTAMP, 'TZR'))) "
                        + "AS DATE) - DATE '1970-01-01') * 86400), s.sql_id, t.sql_text, s.executions_delta, "
                        + "s.elapsed_time_delta / 1000, s.rows_processed_delta, s.parsing_schema_name, "
                        + "TO_CHAR(s.plan_hash_value) FROM dba_hist_sqlstat s "
                        + "JOIN dba_hist_snapshot n ON n.snap_id = s.snap_id AND n.dbid = s.dbid "
                        + "AND n.instance_number = s.instance_number "
                        + "JOIN dba_hist_sqltext t ON t.sql_id = s.sql_id AND t.dbid = s.dbid "
                        + "WHERE s.executions_delta > 0 "
                        + "AND n.end_interval_time >= CAST(FROM_TZ(TIMESTAMP '1970-01-01 00:00:00' "
                        + "+ NUMTODSINTERVAL({from}, 'SECOND'), 'UTC') AT LOCAL AS TIMESTAMP) "
                        + "AND n.end_interval_time < CAST(FROM_TZ(TIMESTAMP '1970-01-01 00:00:00' "
                        + "+ NUMTODSINTERVAL({to}, 'SECOND'), 'UTC') AT LOCAL AS TIMESTAMP)",
                OracleText.HISTORY_NOTICE.text(), true));
    }

    @Override
    public Optional<UnusedIndexes> unusedIndexes() {
        return Optional.of(new UnusedIndexes(
                "SELECT i.table_name, i.index_name, 0, NULL, TO_CHAR(o.created, 'YYYY-MM-DD HH24:MI') "
                        + "FROM all_indexes i JOIN all_objects o ON o.owner = i.owner AND o.object_name = i.index_name "
                        + "AND o.object_type = 'INDEX' "
                        + "LEFT JOIN dba_index_usage u ON u.owner = i.owner AND u.name = i.index_name "
                        + "WHERE i.table_owner = ? AND u.name IS NULL AND i.uniqueness <> 'UNIQUE' "
                        + "AND i.index_type <> 'LOB' AND NOT EXISTS (SELECT 1 FROM all_constraints c "
                        + "WHERE c.index_name = i.index_name AND c.owner = i.table_owner) ORDER BY 1, 2",
                OracleText.UNUSED_INDEXES_HELP.text()));
    }

    @Override
    public Optional<IndexUsage> indexUsage() {
        return Optional.of(new IndexUsage(
                "SELECT i.table_name, i.index_name, NULL, NVL(u.total_access_count, 0), NULL, NULL, "
                        + "TO_CHAR(o.created, 'YYYY-MM-DD HH24:MI') "
                        + "FROM all_indexes i JOIN all_objects o ON o.owner = i.owner AND o.object_name = i.index_name "
                        + "AND o.object_type = 'INDEX' "
                        + "LEFT JOIN dba_index_usage u ON u.owner = i.owner AND u.name = i.index_name "
                        + "WHERE i.table_owner = ? AND i.index_type <> 'LOB' ORDER BY 1, 2",
                OracleText.INDEX_USAGE_HELP.text()));
    }

    @Override
    public Optional<SlowQueries> slowQueries() {
        return Optional.of(new SlowQueries(
                "SELECT sql_fulltext, executions, ROUND(elapsed_time / 1000, 2), "
                        + "ROUND(elapsed_time / 1000 / NULLIF(executions, 0), 2), rows_processed, "
                        + "parsing_schema_name FROM v$sql "
                        + "WHERE executions > 0 ORDER BY elapsed_time DESC FETCH FIRST 200 ROWS ONLY",
                "",
                DbText.NONE.text(),
                OracleText.SLOW_HOWTO.text(),
                OracleText.SLOW_PERMISSION.text()));
    }

    @Override
    public Optional<deer.client.db.history.PerformanceHistory> performanceHistory() {
        return Optional.of(new OracleHistory(plugin::stringLiteral));
    }

    @Override
    public Optional<deer.client.db.advisor.QueryPlans> queryPlans() {
        return Optional.of(new OraclePlans(plugin));
    }

    // ------------------------------------------------------------------ regole e audit, in sola lettura

    @Override
    public List<String> rowRuleQueries(MetaNode table) {
        String owner = plugin.stringLiteral(table.schema());
        String name = plugin.stringLiteral(table.name());
        return List.of("SELECT 1 FROM all_policies WHERE enable = 'YES' AND object_owner = " + owner
                        + " AND object_name = " + name,
                "SELECT 1 FROM redaction_columns WHERE object_owner = " + owner + " AND object_name = " + name);
    }

    @Override
    public Optional<String> auditLogSql(String from, String to, String user, String object, String action) {
        return Optional.of("SELECT event_timestamp, dbusername, action_name, object_schema, object_name, "
                + "return_code, sql_text FROM unified_audit_trail WHERE event_timestamp >= DATE "
                + plugin.stringLiteral(from) + " AND event_timestamp < DATE " + plugin.stringLiteral(to)
                + " + 1" + like("dbusername", user) + like("object_name", object) + like("action_name", action)
                + " ORDER BY event_timestamp DESC FETCH FIRST 2000 ROWS ONLY");
    }

    private String like(String column, String part) {
        return part.isEmpty() ? ""
                : " AND UPPER(" + column + ") LIKE UPPER(" + plugin.stringLiteral("%" + part + "%") + ")";
    }

    @Override
    public Optional<String> auditCoverageSql(String schema, String table) {
        return Optional.of("SELECT (SELECT COUNT(*) FROM audit_unified_enabled_policies e JOIN "
                + "audit_unified_policies p ON p.policy_name = e.policy_name WHERE p.object_schema = "
                + plugin.stringLiteral(schema) + " AND p.object_name = " + plugin.stringLiteral(table)
                + "), (SELECT TO_CHAR(MIN(event_timestamp), 'YYYY-MM-DD') FROM unified_audit_trail) FROM dual");
    }

    @Override
    public Optional<String> auditRuleSql(String schema, String table, List<String> actions, String name,
            String audit) {
        String target = plugin.quoteIdentifier(schema) + "." + plugin.quoteIdentifier(table);
        return Optional.of("CREATE AUDIT POLICY " + plugin.quoteIdentifier(name) + " ACTIONS "
                + String.join(", ", actions.stream().map(a -> a + " ON " + target).toList()));
    }

    @Override
    public java.util.Optional<String> processSessionQuery(long pid) {
        return java.util.Optional.of("SELECT s.sid, s.serial#, s.username, s.status, s.program, s.sql_id, "
                + "q.sql_text FROM v$process p JOIN v$session s ON s.paddr = p.addr "
                + "LEFT JOIN v$sql q ON q.sql_id = s.sql_id AND q.child_number = s.sql_child_number "
                + "WHERE p.spid = '" + pid + "'");
    }

    @Override
    public List<deer.client.db.admin.UpgradeCheck> upgradeChecks(String viewId) {
        return OracleUpgrade.checks(viewId);
    }

    @Override
    public java.util.Optional<String> folderPermission(MetaKind kind) {
        return java.util.Optional.of(kind == MetaKind.APP_CONTEXT || kind == MetaKind.OTHER
                ? "SELECT_CATALOG_ROLE" : "SELECT ANY DICTIONARY");
    }

    /** I file di una directory, dove il server li sa elencare (Autonomous Database o Amazon RDS). */
    private String directoryFiles(Connection c, MetaNode node) {
        for (String sql : List.of("SELECT object_name, bytes FROM TABLE(DBMS_CLOUD.LIST_FILES(?)) ORDER BY 1",
                "SELECT filename, filesize FROM TABLE(rdsadmin.rds_file_util.listdir(?)) ORDER BY 1")) {
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setString(1, node.name());
                ps.setMaxRows(1000);
                try (ResultSet rs = ps.executeQuery()) {
                    StringBuilder sb = new StringBuilder("\n-- File nella directory:\n");
                    while (rs.next()) {
                        sb.append("-- ").append(rs.getString(1).replaceAll("[\r\n]", " ")).append("  ")
                                .append(rs.getLong(2)).append(" byte\n");
                    }
                    return sb.toString();
                }
            } catch (SQLException e) {
                // Quel modo non c'è su questo server: si prova il successivo.
            }
        }
        return "\n-- Elenco dei file non disponibile: il server non lo espone (serve DBMS_CLOUD o rdsadmin),\n"
                + "-- oppure manca il permesso di leggere la directory.\n";
    }

    @Override
    public List<deer.client.db.admin.ServerView> tableViews(MetaNode table) {
        String owner = plugin.stringLiteral(table.schema());
        String name = plugin.stringLiteral(table.name());
        return List.of(
                new deer.client.db.admin.ServerView("ora.table.partitions",
                        deer.client.db.admin.WorkText.PARTITION_DETAILS.text(),
                        "SELECT partition_position, partition_name, high_value, tablespace_name, compression, "
                                + "num_rows, blocks, subpartition_count FROM all_tab_partitions WHERE table_owner = "
                                + owner + " AND table_name = " + name + " ORDER BY partition_position",
                        deer.client.db.admin.WorkText.PERMISSION.text()),
                new deer.client.db.admin.ServerView("ora.table.space",
                        deer.client.db.admin.WorkText.SPACE_DETAILS.text(),
                        "SELECT segment_name, partition_name, segment_type, tablespace_name, bytes, blocks, extents "
                                + "FROM dba_segments WHERE owner = " + owner + " AND (segment_name = " + name
                                + " OR segment_name IN (SELECT index_name FROM all_indexes WHERE table_owner = "
                                + owner + " AND table_name = " + name + ") OR segment_name IN (SELECT segment_name "
                                + "FROM all_lobs WHERE owner = " + owner + " AND table_name = " + name
                                + ")) ORDER BY bytes DESC",
                        deer.client.db.admin.WorkText.PERMISSION.text()));
    }

    @Override
    public java.util.Optional<String> tableOptionsSql(MetaNode table) {
        return java.util.Optional.of("SELECT tablespace_name AS tablespace, CASE compression WHEN 'ENABLED' THEN "
                + "CASE compress_for WHEN 'BASIC' THEN 'ROW STORE COMPRESS BASIC' "
                + "ELSE 'ROW STORE COMPRESS ADVANCED' END ELSE 'NOCOMPRESS' END AS compression FROM all_tables "
                + "WHERE owner = " + plugin.stringLiteral(table.schema()) + " AND table_name = "
                + plugin.stringLiteral(table.name()));
    }

    @Override
    public java.util.Optional<String> unavailableOptionsSql() {
        List<String> parts = new java.util.ArrayList<>();
        for (String[] o : new String[][] {
                {"Partitioning", "method", ""}, {"Partitioning", "submethod", ""}, {"Partitioning", "local", ""},
                {"Partitioning", "global", ""}, {"Bit-mapped indexes", "type", "BITMAP"},
                {"Advanced Compression", "compression", "ROW STORE COMPRESS ADVANCED"},
                {"Advanced Compression", "lobCompression", ""}}) {
            parts.add("SELECT '" + o[1] + "', '" + o[2] + "', parameter FROM v$option WHERE parameter = '" + o[0]
                    + "' AND value = 'FALSE'");
        }
        return java.util.Optional.of(String.join(" UNION ALL ", parts));
    }

    @Override
    public java.util.Optional<deer.client.db.admin.RuleProbe> ruleProbe(String actionId,
            java.util.Map<String, String> row, java.util.List<String> values) {
        return OracleRowRules.probe(actionId, row, values);
    }
}
