package deer.client.driver.sqlserver;

import deer.client.core.Explanation;
import deer.client.db.restore.BackupFileInfo;
import deer.client.db.restore.BackupSet;
import deer.client.db.restore.DatabaseSnapshot;
import deer.client.db.restore.LogMark;
import deer.client.db.restore.RestoreDialect;
import deer.client.db.restore.RestorePlan;
import deer.client.db.restore.RestoreServer;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

/** RESTORE e fotografie di database in T-SQL. I percorsi sono quelli visti dal server. */
final class SqlServerRestore implements RestoreDialect {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS");

    @Override
    public Optional<Explanation> unavailable(Connection c) throws SQLException {
        // 1-4 sono le edizioni installate; le altre sono servizi gestiti.
        int edition = Integer.parseInt(scalar(c, "SELECT CAST(SERVERPROPERTY('EngineEdition') AS int)"));
        return edition >= 1 && edition <= 4 ? Optional.empty() : Optional.of(SqlServerText.RESTORE_MANAGED.text());
    }

    @Override
    public RestoreServer server(Connection c) throws SQLException {
        String data = text(scalar(c, "SELECT CAST(SERVERPROPERTY('InstanceDefaultDataPath') AS nvarchar(4000))"));
        String log = text(scalar(c, "SELECT CAST(SERVERPROPERTY('InstanceDefaultLogPath') AS nvarchar(4000))"));
        String backup = text(scalar(c,
                "SELECT CAST(SERVERPROPERTY('InstanceDefaultBackupPath') AS nvarchar(4000))"));
        LocalDateTime now = LocalDateTime.parse(scalar(c, "SELECT CONVERT(varchar(23), GETDATE(), 126)"));
        List<RestoreServer.Database> databases = new ArrayList<>();
        String sql = "SELECT d.name, d.state_desc, d.recovery_model_desc, d.is_in_standby, r.last_lsn, "
                + "CAST(r.last_recovery_fork_guid AS varchar(40)), r.backup_finish_date, "
                // Senza backup completo, o dopo il ritorno a una fotografia, la catena dei log non c'è.
                // Se lo stato non si può leggere, la coda si tenta comunque.
                + "CASE WHEN k.database_guid IS NOT NULL AND k.last_log_backup_lsn IS NULL THEN 0 ELSE 1 END "
                + "FROM sys.databases d "
                + "LEFT JOIN sys.database_recovery_status k ON k.database_id = d.database_id "
                + "OUTER APPLY (SELECT TOP 1 b.last_lsn, b.last_recovery_fork_guid, b.backup_finish_date "
                + "FROM msdb.dbo.restorehistory h JOIN msdb.dbo.backupset b ON b.backup_set_id = h.backup_set_id "
                + "WHERE h.destination_database_name = d.name AND (d.state = 1 OR d.is_in_standby = 1) "
                + "ORDER BY h.restore_history_id DESC) r WHERE d.source_database_id IS NULL ORDER BY d.name";
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                databases.add(new RestoreServer.Database(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getBoolean(4), rs.getBigDecimal(5), upper(rs.getString(6)), time(rs, 7), rs.getBoolean(8)));
            }
        }
        List<String> used = new ArrayList<>();
        try (Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("SELECT physical_name FROM sys.master_files")) {
            while (rs.next()) {
                used.add(rs.getString(1));
            }
        }
        boolean snapshots = "1".equals(scalar(c, "SELECT CASE WHEN CAST(SERVERPROPERTY('EngineEdition') AS int) = 3 "
                + "OR CAST(SERVERPROPERTY('ProductMajorVersion') AS int) >= 14 THEN 1 ELSE 0 END"));
        return new RestoreServer(data, log, backup, now, databases, used, free(c, data), snapshots);
    }

    private static OptionalLong free(Connection c, String directory) {
        // Senza VIEW SERVER STATE lo spazio resta sconosciuto, e l'interfaccia lo dice.
        String sql = "SELECT TOP 1 v.available_bytes FROM sys.master_files f CROSS APPLY "
                + "sys.dm_os_volume_stats(f.database_id, f.file_id) v WHERE ? LIKE v.volume_mount_point + '%' "
                + "ORDER BY LEN(v.volume_mount_point) DESC";
        try (PreparedStatement s = c.prepareStatement(sql)) {
            s.setString(1, directory);
            try (ResultSet rs = s.executeQuery()) {
                return rs.next() ? OptionalLong.of(rs.getLong(1)) : OptionalLong.empty();
            }
        } catch (SQLException e) {
            return OptionalLong.empty();
        }
    }

    @Override
    public List<BackupSet> history(Connection c, String database) throws SQLException {
        String sql = "SELECT b.backup_set_id, b.database_name, b.type, b.backup_start_date, b.backup_finish_date, "
                + "CONCAT(b.software_major_version, '.', b.software_minor_version, '.', b.software_build_version), "
                + "b.first_lsn, b.last_lsn, b.checkpoint_lsn, b.database_backup_lsn, "
                + "CAST(b.first_recovery_fork_guid AS varchar(40)), "
                + "CAST(b.last_recovery_fork_guid AS varchar(40)), b.position, b.backup_size, b.is_copy_only, "
                + "m.physical_device_name FROM msdb.dbo.backupset b JOIN msdb.dbo.backupmediafamily m "
                + "ON m.media_set_id = b.media_set_id AND m.mirror = 0 WHERE b.database_name = ? "
                + "AND b.is_snapshot = 0 ORDER BY b.backup_finish_date, b.backup_set_id, m.family_sequence_number";
        Map<Long, BackupSet> sets = new LinkedHashMap<>();
        try (PreparedStatement s = c.prepareStatement(sql)) {
            s.setString(1, database);
            try (ResultSet rs = s.executeQuery()) {
                while (rs.next()) {
                    long id = rs.getLong(1);
                    List<String> files = new ArrayList<>();
                    if (sets.containsKey(id)) {
                        files.addAll(sets.get(id).locations());
                    }
                    files.add(rs.getString(16));
                    sets.put(id, new BackupSet(rs.getString(2), type(rs.getString(3)), time(rs, 4), time(rs, 5),
                            rs.getString(6), rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getBigDecimal(9),
                            rs.getBigDecimal(10), upper(rs.getString(11)), upper(rs.getString(12)), files,
                            rs.getInt(13), rs.getLong(14), rs.getBoolean(15)));
                }
            }
        }
        return new ArrayList<>(sets.values());
    }

    static BackupSet.Type type(String code) {
        return switch (text(code)) {
            case "D", "1" -> BackupSet.Type.FULL;
            case "I", "5" -> BackupSet.Type.DIFFERENTIAL;
            case "L", "2" -> BackupSet.Type.LOG;
            case "F", "G", "4", "6" -> BackupSet.Type.FILE;
            default -> BackupSet.Type.OTHER;
        };
    }

    @Override
    public List<BackupSet> read(Connection c, String location, String credential) throws SQLException {
        List<BackupSet> out = new ArrayList<>();
        String sql = "RESTORE HEADERONLY FROM " + devices(List.of(location)) + with(credential);
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                out.add(new BackupSet(rs.getString("DatabaseName"), type(rs.getString("BackupType")),
                        time(rs, rs.findColumn("BackupStartDate")), time(rs, rs.findColumn("BackupFinishDate")),
                        rs.getInt("SoftwareVersionMajor") + "." + rs.getInt("SoftwareVersionMinor") + "."
                                + rs.getInt("SoftwareVersionBuild"),
                        rs.getBigDecimal("FirstLSN"), rs.getBigDecimal("LastLSN"),
                        rs.getBigDecimal("CheckpointLSN"), rs.getBigDecimal("DatabaseBackupLSN"),
                        upper(rs.getString("FirstRecoveryForkID")), upper(rs.getString("RecoveryForkID")),
                        List.of(location), rs.getInt("Position"), rs.getLong("BackupSize"),
                        rs.getBoolean("IsCopyOnly")));
            }
        }
        return out;
    }

    @Override
    public List<BackupFileInfo> files(Connection c, BackupSet set, String credential) throws SQLException {
        List<BackupFileInfo> out = new ArrayList<>();
        String sql = "RESTORE FILELISTONLY FROM " + devices(set.locations()) + " WITH FILE = " + set.position()
                + more(credential);
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                out.add(new BackupFileInfo(rs.getString("LogicalName"), rs.getString("PhysicalName"),
                        "L".equals(rs.getString("Type")), text(rs.getString("FileGroupName")),
                        rs.getLong("Size")));
            }
        }
        return out;
    }

    @Override
    public void verify(Connection c, BackupSet set, String credential) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("RESTORE VERIFYONLY FROM " + devices(set.locations()) + " WITH FILE = " + set.position()
                    + more(credential));
        }
    }

    @Override
    public List<LogMark> marks(Connection c, String database) throws SQLException {
        List<LogMark> out = new ArrayList<>();
        try (PreparedStatement s = c.prepareStatement("SELECT mark_name, mark_time, lsn "
                + "FROM msdb.dbo.logmarkhistory WHERE database_name = ? ORDER BY mark_time DESC")) {
            s.setString(1, database);
            try (ResultSet rs = s.executeQuery()) {
                while (rs.next()) {
                    out.add(new LogMark(rs.getString(1), time(rs, 2), rs.getBigDecimal(3)));
                }
            }
        }
        return out;
    }

    @Override
    public List<String> sessions(Connection c, String database) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement s = c.prepareStatement("SELECT session_id, login_name, host_name, program_name "
                + "FROM sys.dm_exec_sessions WHERE database_id = DB_ID(?) AND session_id <> @@SPID "
                + "ORDER BY session_id")) {
            s.setString(1, database);
            try (ResultSet rs = s.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getInt(1) + " · " + text(rs.getString(2)) + " · " + text(rs.getString(3)) + " · "
                            + text(rs.getString(4)));
                }
            }
        }
        return out;
    }

    @Override
    public List<DatabaseSnapshot> snapshots(Connection c) throws SQLException {
        List<DatabaseSnapshot> out = new ArrayList<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT name, "
                + "DB_NAME(source_database_id), create_date FROM sys.databases "
                + "WHERE source_database_id IS NOT NULL ORDER BY create_date")) {
            while (rs.next()) {
                out.add(new DatabaseSnapshot(rs.getString(1), rs.getString(2), time(rs, 3)));
            }
        }
        return out;
    }

    @Override
    public List<BackupFileInfo> databaseFiles(Connection c, String database) throws SQLException {
        List<BackupFileInfo> out = new ArrayList<>();
        String sql = "SELECT f.name, f.physical_name, f.type, g.name, f.size * CAST(8192 AS bigint) FROM "
                + quote(database) + ".sys.database_files f LEFT JOIN " + quote(database)
                + ".sys.filegroups g ON g.data_space_id = f.data_space_id ORDER BY f.file_id";
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                out.add(new BackupFileInfo(rs.getString(1), rs.getString(2), rs.getInt(3) == 1,
                        text(rs.getString(4)), rs.getLong(5)));
            }
        }
        return out;
    }

    @Override
    public List<BackupFileInfo> relocate(List<BackupFileInfo> files, String database, RestoreServer server) {
        Set<String> used = new HashSet<>();
        server.usedFiles().forEach(f -> used.add(f.toLowerCase(Locale.ROOT)));
        List<BackupFileInfo> out = new ArrayList<>();
        for (BackupFileInfo f : files) {
            String directory = f.log() ? server.logDirectory() : server.dataDirectory();
            String old = f.physical();
            int dot = old.lastIndexOf('.');
            String extension = dot > Math.max(old.lastIndexOf('/'), old.lastIndexOf('\\')) ? old.substring(dot) : "";
            String base = join(directory, safe(database) + "_" + safe(f.logical()));
            String path = base + extension;
            for (int n = 2; !used.add(path.toLowerCase(Locale.ROOT)); n++) {
                path = base + "_" + n + extension;
            }
            out.add(new BackupFileInfo(f.logical(), path, f.log(), f.filegroup(), f.size()));
        }
        return out;
    }

    @Override
    public List<String> restore(RestorePlan plan, Options o, RestoreServer server, String credential) {
        require(plan);
        String db = quote(o.database());
        List<String> out = new ArrayList<>();
        RestoreServer.Database existing = server.database(o.database());
        if (o.overwrite() && existing != null && "ONLINE".equals(existing.state())) {
            out.add("ALTER DATABASE " + db + " SET SINGLE_USER WITH ROLLBACK IMMEDIATE");
            if (o.tailLog() != null) {
                out.add(tail(o.database(), o.tailLog(), credential));
            }
        }
        for (BackupSet set : plan.steps()) {
            List<String> with = new ArrayList<>();
            with.add("FILE = " + set.position());
            if (set.type() == BackupSet.Type.FULL) {
                for (BackupFileInfo f : o.files()) {
                    with.add("MOVE " + literal(f.logical()) + " TO " + literal(f.physical()));
                }
                if (o.overwrite()) {
                    with.add("REPLACE");
                }
            }
            with.add("NORECOVERY");
            if (set.type() == BackupSet.Type.LOG) {
                stop(plan, with);
            }
            out.add(statement(set, o.database(), "", with, credential));
        }
        if (o.finish() == Finish.RECOVERY) {
            out.add(recover(o.database()));
        } else if (o.finish() == Finish.STANDBY) {
            out.add("RESTORE DATABASE " + db + " WITH STANDBY = "
                    + literal(join(server.dataDirectory(), safe(o.database()) + "_undo.dat")));
        }
        // Un database che aspetta altri log non accetta ALTER: resta a un utente fino al recupero.
        if (o.overwrite() && o.finish() == Finish.RECOVERY) {
            out.add("ALTER DATABASE " + db + " SET MULTI_USER");
        }
        return out;
    }

    @Override
    public List<String> restorePart(RestorePlan plan, String database, List<String> filegroups, List<String> pages,
            String tailLog, String credential) {
        require(plan);
        if (tailLog == null || filegroups.isEmpty() == pages.isEmpty()) {
            throw new IllegalArgumentException("filegroups or pages, and a tail log");
        }
        String part = pages.isEmpty()
                ? String.join(", ", filegroups.stream().map(g -> "FILEGROUP = " + literal(g)).toList())
                : "PAGE = " + literal(String.join(", ", pages.stream().map(SqlServerRestore::page).toList()));
        List<String> out = new ArrayList<>();
        out.add(tail(database, tailLog, credential));
        for (BackupSet set : plan.steps()) {
            List<String> with = List.of("FILE = " + set.position(), "NORECOVERY");
            out.add(statement(set, database, set.type() == BackupSet.Type.LOG ? "" : " " + part, with, credential));
        }
        out.add("RESTORE LOG " + quote(database) + " FROM " + devices(List.of(tailLog)) + " WITH NORECOVERY"
                + more(credential));
        out.add(recover(database));
        return out;
    }

    private static String page(String page) {
        String p = page.strip();
        if (!p.matches("\\d+:\\d+")) {
            throw new IllegalArgumentException(page);
        }
        return p;
    }

    private static String statement(BackupSet set, String database, String part, List<String> with,
            String credential) {
        String verb = set.type() == BackupSet.Type.LOG ? "RESTORE LOG " : "RESTORE DATABASE ";
        return verb + quote(database) + part + " FROM " + devices(set.locations()) + " WITH "
                + String.join(", ", with) + more(credential);
    }

    private static String tail(String database, String path, String credential) {
        return "BACKUP LOG " + quote(database) + " TO " + devices(List.of(path)) + " WITH NORECOVERY, NOFORMAT"
                + more(credential);
    }

    private static void stop(RestorePlan plan, List<String> with) {
        LogMark mark = plan.target().mark();
        if (mark != null) {
            with.add("STOPATMARK = " + literal(mark.name()) + " AFTER " + literal(TIME.format(mark.time())));
        } else if (plan.target().time() != null) {
            with.add("STOPAT = " + literal(TIME.format(plan.target().time())));
        }
    }

    private static void require(RestorePlan plan) {
        if (!plan.complete()) {
            throw new IllegalArgumentException(plan.problem().name());
        }
    }

    @Override
    public String recover(String database) {
        return "RESTORE DATABASE " + quote(database) + " WITH RECOVERY";
    }

    @Override
    public String createSnapshot(String database, String name, List<BackupFileInfo> files, RestoreServer server) {
        Set<String> used = new HashSet<>();
        server.usedFiles().forEach(f -> used.add(f.toLowerCase(Locale.ROOT)));
        List<String> parts = new ArrayList<>();
        for (BackupFileInfo f : files) {
            if (f.log() || f.filegroup().isEmpty()) {
                continue;
            }
            String base = join(server.dataDirectory(), safe(name) + "_" + safe(f.logical()));
            String path = base + ".ss";
            for (int n = 2; !used.add(path.toLowerCase(Locale.ROOT)); n++) {
                path = base + "_" + n + ".ss";
            }
            parts.add("(NAME = " + quote(f.logical()) + ", FILENAME = " + literal(path) + ")");
        }
        return "CREATE DATABASE " + quote(name) + " ON " + String.join(", ", parts) + " AS SNAPSHOT OF "
                + quote(database);
    }

    @Override
    public String dropSnapshot(String name) {
        return "DROP DATABASE " + quote(name);
    }

    @Override
    public List<String> revertSnapshot(String database, String name) {
        return List.of("ALTER DATABASE " + quote(database) + " SET SINGLE_USER WITH ROLLBACK IMMEDIATE",
                "RESTORE DATABASE " + quote(database) + " FROM DATABASE_SNAPSHOT = " + literal(name),
                "ALTER DATABASE " + quote(database) + " SET MULTI_USER");
    }

    private static String devices(List<String> locations) {
        return String.join(", ", locations.stream().map(l -> (url(l) ? "URL = " : "DISK = ") + literal(l)).toList());
    }

    private static boolean url(String location) {
        return location.regionMatches(true, 0, "https://", 0, 8) || location.regionMatches(true, 0, "s3://", 0, 5);
    }

    private static String with(String credential) {
        return credential == null || credential.isBlank() ? "" : " WITH CREDENTIAL = " + literal(credential.strip());
    }

    private static String more(String credential) {
        return credential == null || credential.isBlank() ? "" : ", CREDENTIAL = " + literal(credential.strip());
    }

    static String quote(String name) {
        return "[" + name.replace("]", "]]") + "]";
    }

    static String literal(String value) {
        return "N'" + value.replace("'", "''") + "'";
    }

    private static String safe(String name) {
        return name.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    private static String join(String directory, String file) {
        String separator = directory.contains("\\") ? "\\" : "/";
        return directory.endsWith(separator) ? directory + file : directory + separator + file;
    }

    private static String scalar(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : "";
        }
    }

    private static String text(String s) {
        return s == null ? "" : s.strip();
    }

    private static String upper(String s) {
        return s == null ? null : s.toUpperCase(Locale.ROOT);
    }

    private static LocalDateTime time(ResultSet rs, int column) throws SQLException {
        var t = rs.getTimestamp(column);
        return t == null ? null : t.toLocalDateTime();
    }
}
