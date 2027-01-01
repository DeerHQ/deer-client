package deer.client.driver.sqlserver;

import deer.client.core.Explanation;
import deer.client.db.DbText;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.DatabaseManagement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * I database e la configurazione del server di SQL Server, dalle viste del catalogo. Le istruzioni
 * partono da {@code master}: su quella connessione nessuna azione trova occupato il database.
 */
final class SqlServerDatabases implements DatabaseManagement {
    private static final String MASTER = "USE [master]";
    private static final String NOW = " WITH ROLLBACK IMMEDIATE";
    private static final List<String> ON_OFF = List.of("ON", "OFF");

    /** Le opzioni di {@code ALTER DATABASE … SET} accese o spente, con la colonna di {@code sys.databases}. */
    private static final String[][] SWITCHES = {
        {"READ_COMMITTED_SNAPSHOT", "is_read_committed_snapshot_on"},
        {"AUTO_CLOSE", "is_auto_close_on"},
        {"AUTO_SHRINK", "is_auto_shrink_on"},
        {"AUTO_CREATE_STATISTICS", "is_auto_create_stats_on"},
        {"AUTO_UPDATE_STATISTICS", "is_auto_update_stats_on"},
        {"AUTO_UPDATE_STATISTICS_ASYNC", "is_auto_update_stats_async_on"},
        {"TRUSTWORTHY", "is_trustworthy_on"},
    };

    /** Le impostazioni proprie del database ({@code ALTER DATABASE SCOPED CONFIGURATION}). */
    private static final Set<String> SCOPED = Set.of("MAXDOP", "LEGACY_CARDINALITY_ESTIMATION", "PARAMETER_SNIFFING",
            "QUERY_OPTIMIZER_HOTFIXES");

    private final SqlServerPlugin plugin;

    SqlServerDatabases(SqlServerPlugin plugin) {
        this.plugin = plugin;
    }

    private String q(String identifier) {
        return plugin.quoteIdentifier(identifier);
    }

    private static String text(String value) {
        return "N'" + value.replace("'", "''") + "'";
    }

    private static String word(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_]+")) {
            throw new IllegalArgumentException(String.valueOf(value));
        }
        return value;
    }

    private static String number(String value) {
        if (value == null || !value.strip().matches("-?[0-9]{1,19}")) {
            throw new IllegalArgumentException(String.valueOf(value));
        }
        return value.strip();
    }

    private static String name(String value) {
        if (value == null || value.isBlank() || value.length() > 128) {
            throw new IllegalArgumentException(String.valueOf(value));
        }
        return value;
    }

    private static List<List<String>> rows(Connection c, String sql, String... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setString(i + 1, params[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                int n = rs.getMetaData().getColumnCount();
                List<List<String>> out = new ArrayList<>();
                while (rs.next()) {
                    List<String> row = new ArrayList<>(n);
                    for (int i = 1; i <= n; i++) {
                        String v = rs.getString(i);
                        row.add(v == null ? "" : v);
                    }
                    out.add(row);
                }
                return out;
            }
        }
    }

    private static String one(Connection c, String sql) throws SQLException {
        List<List<String>> r = rows(c, sql);
        return r.isEmpty() ? "" : r.getFirst().getFirst();
    }

    @Override
    public boolean managesDatabases() {
        return true;
    }

    /** 5 è il database gestito di Azure, 8 l'istanza gestita: non danno file né stato. */
    private static String edition(Connection c) throws SQLException {
        return one(c, "SELECT CAST(SERVERPROPERTY('EngineEdition') AS int)");
    }

    @Override
    public Set<Action> actions(Connection c) throws SQLException {
        String edition = edition(c);
        EnumSet<Action> out = EnumSet.allOf(Action.class);
        if (edition.equals("5") || edition.equals("8")) {
            out.removeAll(EnumSet.of(Action.OFFLINE, Action.ONLINE, Action.DETACH, Action.ATTACH));
        }
        if (edition.equals("5")) {
            out.removeAll(EnumSet.of(Action.SINGLE_USER, Action.MULTI_USER));
        }
        return out;
    }

    @Override
    public List<Explanation> missingPermissions(Connection c) throws SQLException {
        List<Explanation> out = new ArrayList<>();
        check(c, out, "CREATE ANY DATABASE", SqlServerText.NO_CREATE);
        check(c, out, "ALTER ANY DATABASE", SqlServerText.NO_ALTER_DATABASE);
        check(c, out, "ALTER SETTINGS", SqlServerText.NO_ALTER_SETTINGS);
        check(c, out, "VIEW SERVER STATE", SqlServerText.NO_SERVER_STATE);
        return out;
    }

    private static void check(Connection c, List<Explanation> out, String permission, SqlServerText missing)
            throws SQLException {
        if (!"1".equals(one(c, "SELECT HAS_PERMS_BY_NAME(NULL, NULL, '" + permission + "')"))) {
            out.add(missing.text());
        }
    }

    @Override
    public List<Database> databases(Connection c) throws SQLException {
        return rows(c, "SELECT name, state_desc, user_access_desc, recovery_model_desc, collation_name, "
                + "SUSER_SNAME(owner_sid), CASE WHEN database_id <= 4 THEN 1 ELSE 0 END FROM sys.databases "
                + "ORDER BY name").stream()
                .map(r -> new Database(r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), "1".equals(r.get(6))))
                .toList();
    }

    @Override
    public List<Setting> properties(Connection c, String database) throws SQLException {
        String columns = java.util.Arrays.stream(SWITCHES).map(s -> "CAST(" + s[1] + " AS int)")
                .collect(Collectors.joining(", "));
        List<List<String>> found = rows(c, "SELECT recovery_model_desc, collation_name, compatibility_level, "
                + "containment_desc, page_verify_option_desc, CAST(is_read_only AS int), "
                + "target_recovery_time_in_seconds, snapshot_isolation_state_desc, " + columns
                + " FROM sys.databases WHERE name = ?", database);
        if (found.isEmpty()) {
            return List.of();
        }
        List<String> r = found.getFirst();
        List<Setting> out = new ArrayList<>();
        add(out, "RECOVERY", r.get(0), List.of("FULL", "BULK_LOGGED", "SIMPLE"));
        add(out, "COLLATE", r.get(1), List.of());
        int max = Integer.parseInt(one(c, "SELECT CAST(PARSENAME(CAST(SERVERPROPERTY('ProductVersion') AS "
                + "varchar(32)), 4) AS int)")) * 10;
        List<String> levels = new ArrayList<>();
        for (int level = 100; level <= max; level += 10) {
            levels.add(String.valueOf(level));
        }
        add(out, "COMPATIBILITY_LEVEL", r.get(2), levels);
        add(out, "CONTAINMENT", r.get(3), List.of("NONE", "PARTIAL"));
        add(out, "PAGE_VERIFY", r.get(4), List.of("CHECKSUM", "TORN_PAGE_DETECTION", "NONE"));
        add(out, "READ_ONLY", onOff(r.get(5)), ON_OFF);
        add(out, "TARGET_RECOVERY_TIME", r.get(6), List.of());
        add(out, "ALLOW_SNAPSHOT_ISOLATION", r.get(7).startsWith("ON") ? "ON" : "OFF", ON_OFF);
        for (int i = 0; i < SWITCHES.length; i++) {
            add(out, SWITCHES[i][0], onOff(r.get(8 + i)), ON_OFF);
        }
        try {
            for (List<String> s : rows(c, "SELECT name, CAST(value AS nvarchar(100)) FROM " + q(database)
                    + ".sys.database_scoped_configurations ORDER BY name")) {
                if (SCOPED.contains(s.get(0))) {
                    boolean count = s.get(0).equals("MAXDOP");
                    add(out, s.get(0), count ? s.get(1) : onOff(s.get(1)), count ? List.of() : ON_OFF);
                }
            }
        } catch (SQLException e) {
            // Database non in linea o non accessibile: restano le proprietà di sys.databases.
        }
        return out;
    }

    private static String onOff(String flag) {
        return "1".equals(flag) ? "ON" : "OFF";
    }

    private static void add(List<Setting> out, String id, String value, List<String> choices) {
        out.add(new Setting(id, value, value, choices, true, false, State.APPLIED));
    }

    @Override
    public List<String> files(Connection c, String database) throws SQLException {
        return rows(c, "SELECT physical_name FROM sys.master_files WHERE database_id = DB_ID(?) ORDER BY file_id",
                database).stream().map(List::getFirst).toList();
    }

    @Override
    public List<Setting> serverSettings(Connection c) throws SQLException {
        List<Setting> out = new ArrayList<>();
        info(c, out, "version", "SELECT CAST(SERVERPROPERTY('ProductVersion') AS nvarchar(128))");
        info(c, out, "edition", "SELECT CAST(SERVERPROPERTY('Edition') AS nvarchar(128))");
        info(c, out, "cpu", "SELECT cpu_count FROM sys.dm_os_sys_info");
        info(c, out, "memory", "SELECT physical_memory_kb / 1024 FROM sys.dm_os_sys_info");
        info(c, out, "dataPath", "SELECT CAST(SERVERPROPERTY('InstanceDefaultDataPath') AS nvarchar(512))");
        info(c, out, "logPath", "SELECT CAST(SERVERPROPERTY('InstanceDefaultLogPath') AS nvarchar(512))");
        info(c, out, "loginAudit", "DECLARE @level int; EXEC master.dbo.xp_instance_regread "
                + "N'HKEY_LOCAL_MACHINE', N'Software\\Microsoft\\MSSQLServer\\MSSQLServer', N'AuditLevel', "
                + "@level OUTPUT; SELECT CASE @level WHEN 0 THEN 'NONE' WHEN 1 THEN 'SUCCESSFUL' "
                + "WHEN 2 THEN 'FAILED' WHEN 3 THEN 'SUCCESSFUL, FAILED' END");
        String edition = edition(c);
        boolean managed = edition.equals("5");
        try {
            for (List<String> r : rows(c, "SELECT name, CAST(value AS bigint), CAST(value_in_use AS bigint), "
                    + "CAST(is_dynamic AS int) FROM sys.configurations ORDER BY name")) {
                boolean restart = !"1".equals(r.get(3));
                out.add(new Setting(r.get(0), r.get(1), r.get(2), List.of(), !managed, restart,
                        r.get(1).equals(r.get(2)) ? State.APPLIED : State.PENDING));
            }
        } catch (SQLException e) {
            if (!managed) {
                throw e;
            }
        }
        return out;
    }

    /** Una riga di sole informazioni: senza il permesso di leggerla, si salta. */
    private static void info(Connection c, List<Setting> out, String id, String sql) {
        try {
            String value = one(c, sql);
            if (!value.isEmpty()) {
                out.add(Setting.info(id, value));
            }
        } catch (SQLException e) {
            // Permesso mancante o voce che questo server non ha.
        }
    }

    @Override
    public List<Session> sessions(Connection c, String database) throws SQLException {
        return rows(c, "SELECT s.session_id, s.login_name, s.program_name, s.status FROM sys.dm_exec_sessions s "
                + "WHERE s.is_user_process = 1 AND s.session_id <> @@SPID AND (s.database_id = DB_ID(?) "
                + "OR EXISTS (SELECT 1 FROM sys.dm_tran_locks l WHERE l.request_session_id = s.session_id "
                + "AND l.resource_database_id = DB_ID(?))) ORDER BY s.session_id", database, database).stream()
                .map(r -> new Session(r.get(0), r.get(1), r.get(2), r.get(3))).toList();
    }

    private static List<AdminStatement> fromMaster(String... sql) {
        List<String> all = new ArrayList<>();
        all.add(MASTER);
        all.addAll(List.of(sql));
        return AdminStatement.of(all);
    }

    private static Change change(List<AdminStatement> sql, List<AdminStatement> inverse, boolean closes,
            SqlServerText warning) {
        return new Change(sql, inverse, false, closes, warning == null ? DbText.NONE.text() : warning.text());
    }

    @Override
    public Change create(NewDatabase d) {
        String db = q(name(d.name()));
        StringBuilder sql = new StringBuilder("CREATE DATABASE ").append(db);
        if (!d.dataFile().isBlank()) {
            sql.append(" ON PRIMARY (NAME = ").append(text(d.name())).append(", FILENAME = ")
                    .append(text(d.dataFile().strip())).append(')');
        }
        if (!d.logFile().isBlank()) {
            if (d.dataFile().isBlank()) {
                throw new IllegalArgumentException(d.logFile());
            }
            sql.append(" LOG ON (NAME = ").append(text(d.name() + "_log")).append(", FILENAME = ")
                    .append(text(d.logFile().strip())).append(')');
        }
        if (!d.collation().isBlank()) {
            sql.append(" COLLATE ").append(word(d.collation().strip()));
        }
        List<String> all = new ArrayList<>(List.of(MASTER, sql.toString()));
        if (!d.owner().isBlank()) {
            all.add("ALTER AUTHORIZATION ON DATABASE::" + db + " TO " + q(d.owner().strip()));
        }
        if (!d.recovery().isBlank()) {
            all.add("ALTER DATABASE " + db + " SET RECOVERY " + word(d.recovery()));
        }
        return change(AdminStatement.of(all), fromMaster("DROP DATABASE " + db), false, null);
    }

    @Override
    public Change act(Action action, Database database, String newName, List<String> files) {
        String db = q(name(database.name()));
        String alter = "ALTER DATABASE " + db;
        List<AdminStatement> single = fromMaster(alter + " SET SINGLE_USER" + NOW);
        List<AdminStatement> multi = fromMaster(alter + " SET MULTI_USER" + NOW);
        return switch (action) {
            case OFFLINE -> change(fromMaster(alter + " SET OFFLINE" + NOW), fromMaster(alter + " SET ONLINE"), true,
                    null);
            case ONLINE -> change(fromMaster(alter + " SET ONLINE"), fromMaster(alter + " SET OFFLINE" + NOW),
                    false, null);
            case SINGLE_USER -> change(single, multi, true, null);
            case MULTI_USER -> change(multi, single, false, null);
            case RENAME -> {
                String to = q(name(newName));
                yield change(renaming(db, to, newName), renaming(to, db, database.name()), true, null);
            }
            case DROP -> database.online()
                    ? change(fromMaster(alter + " SET SINGLE_USER" + NOW, "DROP DATABASE " + db), List.of(), true,
                            null)
                    : change(fromMaster("DROP DATABASE " + db), List.of(), true, SqlServerText.DROP_OFFLINE);
            case DETACH -> change(fromMaster(alter + " SET SINGLE_USER" + NOW,
                    "EXEC sys.sp_detach_db @dbname = " + text(database.name())),
                    files.isEmpty() ? List.of() : attach(db, files), true, null);
            case ATTACH -> change(attach(db, files), fromMaster(alter + " SET SINGLE_USER" + NOW,
                    "EXEC sys.sp_detach_db @dbname = " + text(database.name())), false, null);
            case CREATE -> throw new UnsupportedOperationException();
        };
    }

    private static List<AdminStatement> renaming(String from, String to, String newName) {
        name(newName);
        return fromMaster("ALTER DATABASE " + from + " SET SINGLE_USER" + NOW,
                "ALTER DATABASE " + from + " MODIFY NAME = " + to,
                "ALTER DATABASE " + to + " SET MULTI_USER");
    }

    private static List<AdminStatement> attach(String db, List<String> files) {
        if (files.isEmpty()) {
            throw new IllegalArgumentException("FOR ATTACH");
        }
        String list = files.stream().map(f -> "(FILENAME = " + text(f) + ")").collect(Collectors.joining(", "));
        return fromMaster("CREATE DATABASE " + db + " ON " + list + " FOR ATTACH");
    }

    @Override
    public Change alter(String database, Setting property, String newValue) {
        String id = word(property.id());
        String db = q(name(database));
        boolean closes = id.equals("READ_COMMITTED_SNAPSHOT") || id.equals("READ_ONLY");
        return change(altering(db, id, newValue), altering(db, id, property.value()), closes,
                id.equals("COMPATIBILITY_LEVEL") ? SqlServerText.COMPATIBILITY : null);
    }

    private List<AdminStatement> altering(String db, String id, String value) {
        if (SCOPED.contains(id)) {
            return AdminStatement.of(List.of("USE " + db, "ALTER DATABASE SCOPED CONFIGURATION SET " + id + " = "
                    + (id.equals("MAXDOP") ? number(value) : word(value))));
        }
        String alter = "ALTER DATABASE " + db;
        Map<String, String> equals = Map.of("COMPATIBILITY_LEVEL", " = ", "CONTAINMENT", " = ");
        String sql = switch (id) {
            case "COLLATE" -> alter + " COLLATE " + word(value);
            case "READ_ONLY" -> alter + " SET " + (value.equals("ON") ? "READ_ONLY" : "READ_WRITE") + NOW;
            case "TARGET_RECOVERY_TIME" -> alter + " SET TARGET_RECOVERY_TIME = " + number(value) + " SECONDS";
            case "READ_COMMITTED_SNAPSHOT" -> alter + " SET " + id + " " + word(value) + NOW;
            default -> alter + " SET " + id + equals.getOrDefault(id, " ") + word(value);
        };
        return fromMaster(sql);
    }

    @Override
    public Change set(Setting parameter, String newValue, Scope scope) {
        String to = number(newValue);
        boolean advanced = !"show advanced options".equals(parameter.id());
        return new Change(configure(parameter.id(), to, advanced),
                configure(parameter.id(), number(parameter.value()), advanced), parameter.restart(), false,
                advanced ? SqlServerText.ADVANCED_OPTION.text() : DbText.NONE.text());
    }

    /** {@code sp_configure} e {@code RECONFIGURE}; le opzioni avanzate tornano poi com'erano. */
    private static List<AdminStatement> configure(String id, String value, boolean advanced) {
        String set = "EXEC sys.sp_configure " + text(id) + ", " + value;
        if (!advanced) {
            return fromMaster(set, "RECONFIGURE");
        }
        String keep = "IF OBJECT_ID('tempdb..#dc_advanced') IS NULL SELECT CAST(value AS int) AS was INTO "
                + "#dc_advanced FROM sys.configurations WHERE name = 'show advanced options'";
        String back = "DECLARE @was int = (SELECT was FROM #dc_advanced); "
                + "EXEC sys.sp_configure 'show advanced options', @was; RECONFIGURE";
        return fromMaster(keep, "EXEC sys.sp_configure 'show advanced options', 1", "RECONFIGURE", set,
                "RECONFIGURE", back);
    }
}
