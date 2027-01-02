package deer.client.driver.postgresql;

import deer.client.db.DbText;
import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.DbProblem;
import deer.client.db.DdlWriter;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ObjectFolder;
import deer.client.db.admin.IndexUsage;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.MaintenanceScope;
import deer.client.db.admin.MaintenanceTask;
import deer.client.db.admin.ObjectPrivilege;
import deer.client.db.admin.PartitionSupport;
import deer.client.db.admin.Permission;
import deer.client.db.admin.PermissionAction;
import deer.client.db.admin.PermissionLevel;
import deer.client.db.admin.PermissionList;
import deer.client.db.admin.Securable;
import deer.client.db.admin.RoleFeatures;
import deer.client.db.admin.RoleInfo;
import deer.client.db.admin.RoleOption;
import deer.client.db.admin.RoleSpec;
import deer.client.db.admin.ServerView;
import deer.client.db.admin.QueryHistory;
import deer.client.db.admin.SlowQueries;
import deer.client.db.admin.UnusedIndexes;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * L'amministrazione di PostgreSQL: ruoli con {@code CREATE ROLE}, privilegi
 * dalle ACL di {@code pg_class}, {@code VACUUM}, {@code ANALYZE},
 * {@code REINDEX} e {@code CLUSTER}, partizionamento dichiarativo, tipi,
 * trigger di evento, estensioni, replica logica, tablespace, privilegi
 * predefiniti, {@code pg_stat_user_indexes} e {@code pg_stat_statements}.
 *
 * <p>La password di un ruolo diventa un verificatore SCRAM-SHA-256 calcolato
 * qui ({@link ScramVerifier}): il server non la vede mai in chiaro.
 */
final class PostgresAdmin implements AdminDialect {
    private static final List<String> OPTIONS = List.of("SUPERUSER", "CREATEDB", "CREATEROLE", "INHERIT",
            "REPLICATION", "BYPASSRLS");

    private final PostgresPlugin plugin;

    PostgresAdmin(PostgresPlugin plugin) {
        this.plugin = plugin;
    }

    private String q(String identifier) {
        return plugin.quoteIdentifier(identifier);
    }

    // ------------------------------------------------------------------ ruoli

    @Override
    public boolean supportsRoles() {
        return true;
    }

    @Override
    public RoleFeatures roleFeatures() {
        return new RoleFeatures(true, true, true, false, true, true,
                PgText.ROLE_NOTE.text());
    }

    @Override
    public List<RoleOption> roleOptions() {
        return List.of(
                new RoleOption("SUPERUSER", PgText.SUPERUSER.text(), PgText.SUPERUSER_HELP.text()),
                new RoleOption("CREATEDB", PgText.CREATEDB.text(), PgText.CREATEDB_HELP.text()),
                new RoleOption("CREATEROLE", PgText.CREATEROLE.text(), PgText.CREATEROLE_HELP.text()),
                new RoleOption("INHERIT", PgText.INHERIT.text(), PgText.INHERIT_HELP.text(), true),
                new RoleOption("REPLICATION", PgText.REPLICATION.text(), PgText.REPLICATION_HELP.text()),
                new RoleOption("BYPASSRLS", PgText.BYPASSRLS.text(), PgText.BYPASSRLS_HELP.text()));
    }

    @Override
    public List<RoleInfo> roles(Connection connection) throws SQLException {
        String sql = "SELECT r.rolname, r.rolcanlogin, r.rolsuper, r.rolcreatedb, r.rolcreaterole, r.rolinherit, "
                + "r.rolreplication, r.rolbypassrls, to_char(r.rolvaliduntil, 'YYYY-MM-DD HH24:MI:SS'), "
                + "r.rolconnlimit, ARRAY(SELECT b.rolname FROM pg_auth_members m JOIN pg_roles b ON b.oid = m.roleid "
                + "WHERE m.member = r.oid ORDER BY 1) FROM pg_roles r WHERE r.rolname !~ '^pg_' ORDER BY 1";
        List<RoleInfo> out = new ArrayList<>();
        try (var st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                Set<String> options = new LinkedHashSet<>();
                for (int i = 0; i < OPTIONS.size(); i++) {
                    if (rs.getBoolean(3 + i)) {
                        options.add(OPTIONS.get(i));
                    }
                }
                String valid = rs.getString(9);
                if (valid != null && valid.startsWith("infinity")) {
                    valid = "";
                }
                out.add(new RoleInfo(rs.getString(1), "", rs.getBoolean(2), options, valid, rs.getInt(10),
                        strings(rs.getArray(11))));
            }
        }
        return out;
    }

    private static List<String> strings(Array array) throws SQLException {
        if (array == null) {
            return List.of();
        }
        Object[] values = (Object[]) array.getArray();
        return Arrays.stream(values).map(String::valueOf).toList();
    }

    @Override
    public List<AdminStatement> createRole(RoleSpec spec) {
        check(spec);
        List<String> parts = new ArrayList<>();
        parts.add(spec.canLogin() ? "LOGIN" : "NOLOGIN");
        for (String o : OPTIONS) {
            boolean on = spec.options().contains(o);
            if (o.equals("INHERIT") ? !on : on) {
                parts.add(on ? o : "NO" + o);
            }
        }
        // Un limite che PostgreSQL non prevede si scrive com'è: lo rifiuta il server, non diventa «nessun limite».
        if (spec.connectionLimit() != -1) {
            parts.add("CONNECTION LIMIT " + spec.connectionLimit());
        }
        if (!spec.validUntil().isEmpty()) {
            parts.add("VALID UNTIL " + plugin.stringLiteral(spec.validUntil()));
        }
        List<AdminStatement> out = new ArrayList<>();
        out.add(withPassword("CREATE ROLE " + q(spec.name()) + " WITH " + String.join(" ", parts), spec));
        for (String r : spec.memberOf()) {
            out.add(AdminStatement.of("GRANT " + q(r) + " TO " + q(spec.name()) + ";"));
        }
        return out;
    }

    @Override
    public List<AdminStatement> alterRole(RoleInfo current, RoleSpec wanted) {
        check(wanted);
        List<AdminStatement> out = new ArrayList<>();
        String name = current.name();
        if (!wanted.name().equals(current.name())) {
            out.add(AdminStatement.of("ALTER ROLE " + q(name) + " RENAME TO " + q(wanted.name()) + ";"));
            name = wanted.name();
        }
        List<String> parts = new ArrayList<>();
        if (wanted.canLogin() != current.canLogin()) {
            parts.add(wanted.canLogin() ? "LOGIN" : "NOLOGIN");
        }
        for (String o : OPTIONS) {
            boolean on = wanted.options().contains(o);
            if (on != current.options().contains(o)) {
                parts.add(on ? o : "NO" + o);
            }
        }
        if (wanted.connectionLimit() != current.connectionLimit()) {
            parts.add("CONNECTION LIMIT " + wanted.connectionLimit());
        }
        if (!wanted.validUntil().equals(current.validUntil())) {
            parts.add("VALID UNTIL " + plugin.stringLiteral(wanted.validUntil().isEmpty() ? "infinity"
                    : wanted.validUntil()));
        }
        if (!parts.isEmpty() || wanted.hasPassword()) {
            String head = "ALTER ROLE " + q(name) + " WITH" + (parts.isEmpty() ? "" : " " + String.join(" ", parts));
            out.add(withPassword(head, wanted));
        }
        for (String r : wanted.memberOf()) {
            if (!current.memberOf().contains(r)) {
                out.add(AdminStatement.of("GRANT " + q(r) + " TO " + q(name) + ";"));
            }
        }
        for (String r : current.memberOf()) {
            if (!wanted.memberOf().contains(r)) {
                out.add(AdminStatement.of("REVOKE " + q(r) + " FROM " + q(name) + ";"));
            }
        }
        return out;
    }

    @Override
    public List<AdminStatement> dropRole(RoleInfo role) {
        return List.of(AdminStatement.of("DROP ROLE " + q(role.name()) + ";"));
    }

    /**
     * L'istruzione con {@code PASSWORD} in fondo, se la richiesta ne ha una:
     * il verificatore SCRAM nel testo eseguito, la maschera in quello mostrato.
     */
    private AdminStatement withPassword(String head, RoleSpec spec) {
        if (!spec.hasPassword()) {
            return AdminStatement.of(head + ";");
        }
        char[] pw = spec.password().chars();
        try {
            String value = ScramVerifier.supports(pw) ? ScramVerifier.of(pw) : new String(pw);
            String shown = head + " PASSWORD '" + AdminStatement.MASK + "';";
            String hiddenPassword = new String(pw);
            return new AdminStatement(head + " PASSWORD " + plugin.stringLiteral(value) + ";", shown,
                    List.of(value, hiddenPassword));
        } finally {
            Arrays.fill(pw, '\0');
        }
    }

    private static void check(RoleSpec spec) {
        if (spec.name().isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.NAME_REQUIRED));
        }
        if (!RoleSpec.validDate(spec.validUntil())) {
            throw new ExplainedArgumentException(Explanation.of(PgProblem.BAD_EXPIRY, spec.validUntil()));
        }
    }

    @Override
    public List<String> builtInRoles(Connection connection) throws SQLException {
        return column(connection, "SELECT rolname FROM pg_roles WHERE rolname ~ '^pg_' "
                + "AND rolname <> 'pg_database_owner' ORDER BY 1");
    }

    private static List<String> column(Connection connection, String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (var st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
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
            case DATABASE -> List.of("CONNECT", "CREATE", "TEMPORARY");
            case SCHEMA -> List.of("USAGE", "CREATE");
            case OBJECT -> tablePrivileges();
            case COLUMN -> List.of("SELECT", "INSERT", "UPDATE", "REFERENCES");
            case ROUTINE -> List.of("EXECUTE");
            case SEQUENCE -> List.of("USAGE", "SELECT", "UPDATE");
            case TYPE -> List.of("USAGE");
            default -> List.of();
        };
    }

    @Override
    public List<String> implicitRoles() {
        return List.of("public");
    }

    @Override
    public boolean powerful(String privilege) {
        return Set.of("pg_read_all_data", "pg_write_all_data", "pg_execute_server_program",
                "pg_read_server_files", "pg_write_server_files").contains(privilege);
    }

    @Override
    public PermissionList permissions(Connection connection) throws SQLException {
        String who = "COALESCE((SELECT rolname FROM pg_roles WHERE oid = a.grantee), 'public'), "
                + "COALESCE((SELECT rolname FROM pg_roles WHERE oid = a.grantor), ''), a.privilege_type, a.is_grantable";
        String user = "n.nspname !~ '^pg_' AND n.nspname <> 'information_schema'";
        String sql = "SELECT 'DATABASE', '', '', '', " + who + " FROM pg_database d CROSS JOIN LATERAL "
                + "aclexplode(d.datacl) a WHERE d.datname = current_database() "
                + "UNION ALL SELECT 'SCHEMA', n.nspname, '', '', " + who + " FROM pg_namespace n CROSS JOIN LATERAL "
                + "aclexplode(n.nspacl) a WHERE " + user
                + " UNION ALL SELECT CASE WHEN c.relkind = 'S' THEN 'SEQUENCE' ELSE 'OBJECT' END, n.nspname, "
                + "c.relname, '', " + who + " FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace "
                + "CROSS JOIN LATERAL aclexplode(c.relacl) a WHERE " + user
                + " UNION ALL SELECT 'COLUMN', n.nspname, c.relname, t.attname, " + who + " FROM pg_attribute t "
                + "JOIN pg_class c ON c.oid = t.attrelid JOIN pg_namespace n ON n.oid = c.relnamespace "
                + "CROSS JOIN LATERAL aclexplode(t.attacl) a WHERE NOT t.attisdropped AND " + user
                + " UNION ALL SELECT 'ROUTINE', n.nspname, p.proname || '(' || "
                + "pg_get_function_identity_arguments(p.oid) || ')', '', " + who + " FROM pg_proc p "
                + "JOIN pg_namespace n ON n.oid = p.pronamespace CROSS JOIN LATERAL aclexplode(p.proacl) a WHERE "
                + user + " UNION ALL SELECT 'TYPE', n.nspname, y.typname, '', " + who + " FROM pg_type y "
                + "JOIN pg_namespace n ON n.oid = y.typnamespace CROSS JOIN LATERAL aclexplode(y.typacl) a WHERE "
                + user;
        List<Permission> out = new ArrayList<>();
        try (var st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                out.add(new Permission(rs.getString(5), new Securable(PermissionLevel.valueOf(rs.getString(1)),
                        rs.getString(2), rs.getString(3), rs.getString(4)), rs.getString(7), false, rs.getBoolean(8),
                        rs.getString(6)));
            }
        }
        // Dalla 16 l'eredità è di ogni appartenenza, prima del membro.
        Map<String, List<String>> memberships = new HashMap<>();
        try (var st = connection.createStatement(); ResultSet rs = st.executeQuery("SELECT u.rolname, r.rolname "
                + "FROM pg_auth_members m JOIN pg_roles r ON r.oid = m.roleid JOIN pg_roles u ON u.oid = m.member "
                + "WHERE COALESCE((to_jsonb(m) ->> 'inherit_option')::boolean, u.rolinherit)")) {
            while (rs.next()) {
                memberships.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(rs.getString(2));
            }
        }
        return new PermissionList(out, memberships, true);
    }

    @Override
    public AdminStatement permission(PermissionAction action, Securable on, String privilege, String grantee,
            boolean grantable) {
        // Vale anche un privilegio letto dal server e non offerto in elenco: si copia e si revoca.
        if (action == PermissionAction.DENY || !privilege.matches("[A-Z][A-Z0-9_ ]*")) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.UNKNOWN_PRIVILEGE, privilege));
        }
        boolean needsSchema = on.level() != PermissionLevel.DATABASE;
        boolean needsName = needsSchema && on.level() != PermissionLevel.SCHEMA;
        if (needsSchema && on.schema().isEmpty() || needsName && on.name().isEmpty()
                || on.level() == PermissionLevel.COLUMN && on.column().isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.NAME_REQUIRED));
        }
        String target = switch (on.level()) {
            case DATABASE -> "DATABASE " + q(on.name());
            case SCHEMA -> "SCHEMA " + q(on.schema());
            case ROUTINE -> "ROUTINE " + q(on.schema()) + "." + routine(on.name());
            default -> (on.level() == PermissionLevel.SEQUENCE ? "SEQUENCE "
                    : on.level() == PermissionLevel.TYPE ? "TYPE " : "TABLE ") + q(on.schema()) + "." + q(on.name());
        };
        String what = privilege + (on.level() == PermissionLevel.COLUMN ? " (" + q(on.column()) + ")" : "");
        String who = grantee.equals("public") ? "PUBLIC" : q(grantee);
        // Il database della connessione non ha un nome nel permesso: lo chiede il server stesso.
        if (on.level() == PermissionLevel.DATABASE && on.name().isEmpty()) {
            String command = action == PermissionAction.GRANT
                    ? "GRANT " + what + " ON DATABASE %I TO " + who + (grantable ? " WITH GRANT OPTION" : "")
                    : "REVOKE " + what + " ON DATABASE %I FROM " + who + " CASCADE";
            return AdminStatement.of("DO $do$ BEGIN EXECUTE format(" + plugin.stringLiteral(command)
                    + ", current_database()); END $do$;");
        }
        return AdminStatement.of(action == PermissionAction.GRANT
                ? "GRANT " + what + " ON " + target + " TO " + who + (grantable ? " WITH GRANT OPTION" : "") + ";"
                : "REVOKE " + what + " ON " + target + " FROM " + who + " CASCADE;");
    }

    /** Nome e argomenti di una routine: il nome si cita, gli argomenti restano come li scrive il server. */
    private String routine(String signature) {
        int open = signature.indexOf('(');
        if (open < 0) {
            return q(signature);
        }
        if (!signature.endsWith(")") || signature.indexOf(';') >= 0) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.NAME_REQUIRED));
        }
        return q(signature.substring(0, open)) + signature.substring(open);
    }

    // ------------------------------------------------------------------ privilegi

    @Override
    public List<String> tablePrivileges() {
        return List.of("SELECT", "INSERT", "UPDATE", "DELETE", "TRUNCATE", "REFERENCES", "TRIGGER");
    }

    /** Dalle ACL di {@code pg_class}: valgono anche per i ruoli di cui chi legge non è membro. */
    @Override
    public List<ObjectPrivilege> privilegesOf(Connection connection, String catalog, String schema, RoleInfo role)
            throws SQLException {
        String sql = "SELECT c.relname, a.privilege_type FROM pg_class c "
                + "JOIN pg_namespace n ON n.oid = c.relnamespace CROSS JOIN LATERAL aclexplode(c.relacl) a "
                + "JOIN pg_roles r ON r.oid = a.grantee WHERE n.nspname = ? AND r.rolname = ? "
                + "AND c.relkind IN ('r', 'v', 'm', 'p', 'f') ORDER BY 1, 2";
        List<ObjectPrivilege> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, schema == null ? "public" : schema);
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
        return AdminStatement.of("GRANT " + privilege(privilege) + " ON TABLE " + plugin.qualified(object) + " TO "
                + q(grantee.name()) + ";");
    }

    @Override
    public AdminStatement revoke(MetaNode object, String privilege, RoleInfo grantee) {
        return AdminStatement.of("REVOKE " + privilege(privilege) + " ON TABLE " + plugin.qualified(object) + " FROM "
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
                new MaintenanceTask("vacuum", "VACUUM",
                        PgText.VACUUM.text(),
                        List.of("FULL", "FREEZE", "ANALYZE", "VERBOSE"),
                        Set.of(MaintenanceScope.TABLE, MaintenanceScope.SCHEMA, MaintenanceScope.DATABASE)),
                new MaintenanceTask("analyze", "ANALYZE",
                        PgText.ANALYZE.text(), List.of("VERBOSE"),
                        Set.of(MaintenanceScope.TABLE, MaintenanceScope.SCHEMA, MaintenanceScope.DATABASE)),
                new MaintenanceTask("reindex", "REINDEX",
                        PgText.REINDEX.text(),
                        List.of("CONCURRENTLY", "VERBOSE"),
                        Set.of(MaintenanceScope.TABLE, MaintenanceScope.INDEX, MaintenanceScope.SCHEMA)),
                new MaintenanceTask("cluster", "CLUSTER",
                        PgText.CLUSTER.text(),
                        List.of("VERBOSE"), Set.of(MaintenanceScope.TABLE, MaintenanceScope.DATABASE)));
        return all.stream().filter(t -> t.scopes().contains(scope)).toList();
    }

    @Override
    public List<String> maintenanceSql(MaintenanceTask task, Set<String> options, MetaNode target) {
        List<String> opts = task.options().stream().filter(options::contains).toList();
        String parens = opts.isEmpty() ? "" : " (" + String.join(", ", opts.stream()
                .filter(o -> !o.equals("CONCURRENTLY")).toList()) + ")";
        if (parens.equals(" ()")) {
            parens = "";
        }
        String what = target == null ? "" : " " + plugin.qualified(target);
        return switch (task.id()) {
            case "vacuum" -> List.of("VACUUM" + parens + what + ";");
            case "analyze" -> List.of("ANALYZE" + parens + what + ";");
            case "cluster" -> List.of("CLUSTER" + parens + what + ";");
            case "reindex" -> {
                if (target == null) {
                    throw new ExplainedArgumentException(Explanation.of(DbProblem.TABLE_OR_INDEX_REQUIRED,
                            "REINDEX"));
                }
                String kind = target.kind() == MetaKind.INDEX ? "INDEX" : "TABLE";
                String concurrently = options.contains("CONCURRENTLY") ? " CONCURRENTLY" : "";
                MetaNode named = target.kind() == MetaKind.INDEX
                        ? new MetaNode(MetaKind.INDEX, target.name(), target.catalog(), target.schema(), null, null, "",
                                true)
                        : target;
                yield List.of("REINDEX" + parens + " " + kind + concurrently + " " + plugin.qualified(named) + ";");
            }
            default -> AdminDialect.super.maintenanceSql(task, options, target);
        };
    }

    // ------------------------------------------------------------------ partizioni

    @Override
    public Optional<deer.client.db.admin.ConstraintSupport> constraints() {
        return Optional.of(new PostgresConstraints(plugin));
    }

    @Override
    public Optional<PartitionSupport> partitions() {
        return Optional.of(new PartitionSupport(
                "SELECT 1 FROM pg_partitioned_table pt JOIN pg_class c ON c.oid = pt.partrelid "
                        + "JOIN pg_namespace n ON n.oid = c.relnamespace WHERE n.nspname = ? AND c.relname = ?",
                "SELECT c.relname, pg_get_expr(c.relpartbound, c.oid) || ' · ~' "
                        + "|| GREATEST(c.reltuples, 0)::bigint || ' righe', nc.nspname FROM pg_inherits i "
                        + "JOIN pg_class c ON c.oid = i.inhrelid JOIN pg_class p ON p.oid = i.inhparent "
                        + "JOIN pg_namespace nc ON nc.oid = c.relnamespace JOIN pg_namespace n ON n.oid = p.relnamespace "
                        + "WHERE n.nspname = ? AND p.relname = ? ORDER BY 1, 3",
                "FOR VALUES FROM ('2026-01-01') TO ('2027-01-01')", true, true, true));
    }

    @Override
    public String createPartitionSql(MetaNode table, String name, String bounds) {
        return createPartitionSql(table, table.otherTable(null, name), bounds);
    }

    private String createPartitionSql(MetaNode table, MetaNode part, String bounds) {
        return "CREATE TABLE " + plugin.qualified(part) + " PARTITION OF " + plugin.qualified(table) + "\n    "
                + bounds(bounds) + ";";
    }

    @Override
    public String attachPartitionSql(MetaNode table, MetaNode partition, String bounds) {
        return "ALTER TABLE " + plugin.qualified(table) + " ATTACH PARTITION "
                + plugin.qualified(partition) + "\n    " + bounds(bounds) + ";";
    }

    @Override
    public String detachPartitionSql(MetaNode table, MetaNode partition) {
        return "ALTER TABLE " + plugin.qualified(table) + " DETACH PARTITION "
                + plugin.qualified(partition) + ";";
    }

    @Override
    public String dropPartitionSql(MetaNode table, MetaNode partition) {
        return "DROP TABLE " + plugin.qualified(partition) + ";";
    }

    private static String bounds(String bounds) {
        String b = bounds == null ? "" : bounds.strip();
        while (b.endsWith(";")) {
            b = b.substring(0, b.length() - 1).strip();
        }
        if (b.isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(PgProblem.PARTITION_BOUNDS));
        }
        return b.toUpperCase(Locale.ROOT).startsWith("FOR VALUES") || b.equalsIgnoreCase("DEFAULT") ? b
                : "FOR VALUES " + b;
    }

    // ------------------------------------------------------------------ oggetti del server

    @Override
    public List<ObjectFolder> serverFolders() {
        return List.of(new ObjectFolder(MetaKind.TRIGGER, DbText.EVENT_TRIGGERS.text(),
                "SELECT evtname, evtevent FROM pg_event_trigger ORDER BY 1"));
    }

    @Override
    public Optional<String> ddl(Connection connection, MetaNode node) throws SQLException {
        if (node.kind() == MetaKind.TRIGGER && node.schema() == null && node.catalog() == null) {
            return Optional.of(eventTriggerDdl(connection, node.name()));
        }
        if (node.kind() == MetaKind.TYPE) {
            return Optional.of(PostgresTypes.ddl(connection, plugin, node));
        }
        if (node.kind() == MetaKind.PARTITION && node.table() != null) {
            // Una scheda ripristinata può non avere lo schema della madre. Lo rileggiamo dalla figlia.
            try (PreparedStatement ps = connection.prepareStatement("SELECT pg_get_expr(c.relpartbound, c.oid), n.nspname "
                    + "FROM pg_class c JOIN pg_inherits i ON i.inhrelid = c.oid JOIN pg_class p ON p.oid = i.inhparent "
                    + "JOIN pg_namespace nc ON nc.oid = c.relnamespace "
                    + "JOIN pg_namespace n ON n.oid = p.relnamespace WHERE nc.nspname = ? AND c.relname = ? "
                    + "AND p.relname = ? AND c.relispartition")) {
                ps.setString(1, node.schema() == null ? "public" : node.schema());
                ps.setString(2, node.name());
                ps.setString(3, node.table());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        MetaNode parent = node.otherTable(rs.getString(2), node.table());
                        return Optional.of(createPartitionSql(parent, node, rs.getString(1)) + "\n");
                    }
                }
            }
        }
        return Optional.empty();
    }

    private String eventTriggerDdl(Connection c, String name) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT evtevent, evtfoid::regproc::text, "
                + "array_to_string(evttags, ''','''), evtenabled FROM pg_event_trigger WHERE evtname = ?")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return DdlWriter.unavailable(new MetaNode(MetaKind.TRIGGER, name, null, null, null, null, "",
                            true));
                }
                StringBuilder sb = new StringBuilder("CREATE EVENT TRIGGER ").append(q(name)).append(" ON ")
                        .append(rs.getString(1));
                String tags = rs.getString(3);
                if (tags != null && !tags.isEmpty()) {
                    sb.append("\n    WHEN TAG IN ('").append(tags).append("')");
                }
                sb.append("\n    EXECUTE FUNCTION ").append(rs.getString(2)).append("();\n");
                if ("D".equals(rs.getString(4))) {
                    sb.append("ALTER EVENT TRIGGER ").append(q(name)).append(" DISABLE;\n");
                }
                return sb.toString();
            }
        }
    }

    @Override
    public List<ServerView> serverViews() {
        return List.of(
                new ServerView(ServerView.EXTENSIONS, PgText.EXTENSIONS.text(),
                        "SELECT a.name AS estensione, COALESCE(a.installed_version, '') AS installata, "
                                + "a.default_version AS disponibile, COALESCE(n.nspname, '') AS schema, "
                                + "COALESCE(a.comment, '') AS descrizione FROM pg_available_extensions a "
                                + "LEFT JOIN pg_extension e ON e.extname = a.name "
                                + "LEFT JOIN pg_namespace n ON n.oid = e.extnamespace "
                                + "ORDER BY (a.installed_version IS NULL), a.name",
                        DbText.NONE.text()),
                new ServerView(ServerView.PUBLICATIONS, PgText.PUBLICATIONS.text(),
                        "SELECT p.pubname AS pubblicazione, pg_get_userbyid(p.pubowner) AS proprietario, "
                                + "p.puballtables AS tutte_le_tabelle, p.pubinsert AS insert, p.pubupdate AS update, "
                                + "p.pubdelete AS delete, p.pubtruncate AS truncate, COALESCE((SELECT string_agg("
                                + "t.schemaname || '.' || t.tablename, ', ' ORDER BY 1) FROM pg_publication_tables t "
                                + "WHERE t.pubname = p.pubname), '') AS tabelle FROM pg_publication p ORDER BY 1",
                        PgText.PUBLICATIONS_HELP.text()),
                new ServerView(ServerView.SUBSCRIPTIONS, PgText.SUBSCRIPTIONS.text(),
                        "SELECT s.subname AS sottoscrizione, pg_get_userbyid(s.subowner) AS proprietario, "
                                + "s.subenabled AS attiva, array_to_string(s.subpublications, ', ') AS pubblicazioni "
                                + "FROM pg_subscription s JOIN pg_database d ON d.oid = s.subdbid "
                                + "WHERE d.datname = current_database() ORDER BY 1",
                        PgText.SUBSCRIPTIONS_HELP.text()),
                new ServerView("role-members", PgText.ROLE_MEMBERS.text(),
                        "SELECT r.rolname AS ruolo, u.rolname AS membro, m.admin_option AS puo_darlo "
                                + "FROM pg_auth_members m JOIN pg_roles r ON r.oid = m.roleid "
                                + "JOIN pg_roles u ON u.oid = m.member ORDER BY 1, 2",
                        DbText.NONE.text()),
                new ServerView("tablespaces", PgText.TABLESPACES.text(),
                        "SELECT t.spcname AS tablespace, pg_get_userbyid(t.spcowner) AS proprietario, "
                                + "pg_tablespace_location(t.oid) AS percorso, CASE WHEN has_tablespace_privilege(t.oid, "
                                + "'CREATE') OR pg_has_role('pg_read_all_stats', 'member') THEN "
                                + "pg_size_pretty(pg_tablespace_size(t.oid)) ELSE '' END AS dimensione, "
                                + "COALESCE(array_to_string(t.spcoptions, ', '), '') AS opzioni "
                                + "FROM pg_tablespace t ORDER BY 1",
                        DbText.NONE.text()),
                new ServerView("defaultPrivileges", PgText.DEFAULT_PRIVILEGES.text(),
                        "SELECT pg_get_userbyid(d.defaclrole) AS ruolo, COALESCE(n.nspname, '(tutti gli schemi)') "
                                + "AS schema, CASE d.defaclobjtype WHEN 'r' THEN 'tabelle' WHEN 'S' THEN 'sequenze' "
                                + "WHEN 'f' THEN 'funzioni' WHEN 'T' THEN 'tipi' WHEN 'n' THEN 'schemi' "
                                + "ELSE d.defaclobjtype::text END AS oggetti, "
                                + "array_to_string(d.defaclacl, ', ') AS privilegi FROM pg_default_acl d "
                                + "LEFT JOIN pg_namespace n ON n.oid = d.defaclnamespace ORDER BY 1, 2, 3",
                        PgText.DEFAULT_PRIVILEGES_HELP.text()));
    }

    @Override
    public String createExtensionSql(String name, String schema) {
        return "CREATE EXTENSION IF NOT EXISTS " + q(name)
                + (schema == null || schema.isBlank() ? "" : " SCHEMA " + q(schema.strip())) + ";";
    }

    @Override
    public String dropExtensionSql(String name, boolean cascade) {
        return "DROP EXTENSION " + q(name) + (cascade ? " CASCADE" : "") + ";";
    }

    @Override
    public String createPublicationSql(String name, List<String> tables) {
        if (tables.isEmpty()) {
            return "CREATE PUBLICATION " + q(name) + " FOR ALL TABLES;";
        }
        List<String> quoted = new ArrayList<>();
        for (String t : tables) {
            int dot = t.indexOf('.');
            quoted.add(dot < 0 ? q(t.strip()) : q(t.substring(0, dot).strip()) + "." + q(t.substring(dot + 1).strip()));
        }
        return "CREATE PUBLICATION " + q(name) + " FOR TABLE " + String.join(", ", quoted) + ";";
    }

    /**
     * {@code CREATE SUBSCRIPTION}. Se la stringa di connessione ha una
     * {@code password=}, il testo mostrato la sostituisce con la maschera.
     */
    @Override
    public AdminStatement createSubscription(String name, String connection, List<String> publications) {
        if (publications.isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(PgProblem.NO_PUBLICATION));
        }
        String pubs = String.join(", ", publications.stream().map(p -> q(p.strip())).toList());
        String head = "CREATE SUBSCRIPTION " + q(name) + "\n    CONNECTION ";
        String tail = "\n    PUBLICATION " + pubs + ";";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)(password\\s*=\\s*)('(?:[^'\\\\]|\\\\.)*'|\\S+)")
                .matcher(connection);
        List<String> hidden = new ArrayList<>();
        StringBuilder shown = new StringBuilder();
        while (m.find()) {
            hidden.add(m.group(2));
            m.appendReplacement(shown, java.util.regex.Matcher.quoteReplacement(m.group(1) + AdminStatement.MASK));
        }
        m.appendTail(shown);
        return new AdminStatement(head + plugin.stringLiteral(connection) + tail,
                head + plugin.stringLiteral(shown.toString()) + tail, hidden);
    }

    @Override
    public String dropReplicationSql(String viewId, String name) {
        return switch (viewId) {
            case ServerView.PUBLICATIONS -> "DROP PUBLICATION " + q(name) + ";";
            case ServerView.SUBSCRIPTIONS -> "DROP SUBSCRIPTION " + q(name) + ";";
            default -> AdminDialect.super.dropReplicationSql(viewId, name);
        };
    }

    // ------------------------------------------------------------------ indici e query

    @Override
    public Optional<UnusedIndexes> unusedIndexes() {
        return Optional.of(new UnusedIndexes(
                "SELECT s.relname, s.indexrelname, s.idx_scan, pg_size_pretty(pg_relation_size(s.indexrelid)), "
                        + "to_char((SELECT stats_reset FROM pg_stat_database WHERE datname = current_database()), "
                        + "'YYYY-MM-DD HH24:MI') "
                        + "FROM pg_stat_user_indexes s JOIN pg_index i ON i.indexrelid = s.indexrelid "
                        + "WHERE s.schemaname = ? AND s.idx_scan = 0 AND NOT i.indisunique AND NOT i.indisprimary "
                        + "AND NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.conindid = s.indexrelid) "
                        + "ORDER BY pg_relation_size(s.indexrelid) DESC, 1, 2",
                PgText.UNUSED_INDEXES_HELP.text()));
    }

    @Override
    public Optional<QueryHistory> queryHistory() {
        return Optional.of(new QueryHistory(
                "SELECT queryid::text, query, calls, total_exec_time, rows, '', '' FROM pg_stat_statements "
                        + "WHERE dbid = (SELECT oid FROM pg_database WHERE datname = current_database()) "
                        + "AND queryid IS NOT NULL ORDER BY total_exec_time DESC LIMIT " + QueryHistory.MAX_COUNTERS,
                "SELECT extract(epoch FROM pg_postmaster_start_time())::bigint",
                "", null));
    }

    @Override
    public Optional<IndexUsage> indexUsage() {
        return Optional.of(new IndexUsage(
                "SELECT s.relname, s.indexrelname, NULL, s.idx_scan, s.idx_tup_fetch, NULL, "
                        + "to_char((SELECT stats_reset FROM pg_stat_database WHERE datname = current_database()), "
                        + "'YYYY-MM-DD HH24:MI') "
                        + "FROM pg_stat_user_indexes s WHERE s.schemaname = ? ORDER BY 1, 2",
                PgText.INDEX_USAGE_HELP.text()));
    }

    @Override
    public Optional<SlowQueries> slowQueries() {
        return Optional.of(new SlowQueries(
                "SELECT query, calls, round(total_exec_time::numeric, 2), round(mean_exec_time::numeric, 2), rows "
                        + "FROM pg_stat_statements WHERE dbid = (SELECT oid FROM pg_database "
                        + "WHERE datname = current_database()) ORDER BY total_exec_time DESC LIMIT 200",
                "SELECT CASE WHEN NOT EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'pg_stat_statements') "
                        + "THEN 'pg_stat_statements' END",
                PgText.STATEMENTS_MISSING.text(),
                PgText.STATEMENTS_HOWTO.text(),
                PgText.STATEMENTS_PERMISSION.text()));
    }

    @Override
    public Optional<deer.client.db.advisor.QueryPlans> queryPlans() {
        return Optional.of(new PostgresPlans(plugin));
    }

    @Override
    public List<String> rowRuleQueries(MetaNode table) {
        return List.of("SELECT 1 FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace "
                + "WHERE c.relrowsecurity AND n.nspname = " + plugin.stringLiteral(table.schema())
                + " AND c.relname = " + plugin.stringLiteral(table.name()));
    }

    @Override
    public List<deer.client.db.admin.ToolArea> toolAreas() {
        return List.of(PostgresRowRules.area());
    }

    @Override
    public List<deer.client.db.admin.InstanceAction> instanceActions(String viewId) {
        return PostgresRowRules.actions(viewId, plugin);
    }

    @Override
    public List<deer.client.core.Explanation> instanceWarnings(String viewId,
            List<java.util.Map<String, String>> rows) {
        return viewId.equals("rls.tables") ? PostgresRowRules.warnings(rows) : List.of();
    }

    @Override
    public java.util.Optional<String> processSessionQuery(long pid) {
        return java.util.Optional.of("SELECT pid, usename, datname, state, query FROM pg_stat_activity "
                + "WHERE pid = " + pid);
    }

    @Override
    public java.util.Optional<deer.client.db.admin.RuleProbe> ruleProbe(String actionId,
            java.util.Map<String, String> row, java.util.List<String> values) {
        return PostgresRowRules.probe(plugin, actionId, row, values);
    }
}
