package deer.client.driver.sqlserver;

import deer.client.core.Explanation;
import deer.client.db.admin.AdminStatement;
import deer.client.db.backup.ServerBackup;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** {@code BACKUP DATABASE} e {@code BACKUP LOG}, con la verifica {@code RESTORE VERIFYONLY}. */
final class SqlServerBackup implements ServerBackup {
    private final SqlServerPlugin plugin;

    SqlServerBackup(SqlServerPlugin plugin) {
        this.plugin = plugin;
    }

    private String q(String identifier) {
        return plugin.quoteIdentifier(identifier);
    }

    private static String literal(String value) {
        return "N'" + value.replace("'", "''") + "'";
    }

    @Override
    public List<AdminStatement> statements(Request r) {
        String device = (r.url() ? "URL = " : "DISK = ") + literal(r.destination().strip());
        StringBuilder sql = new StringBuilder("BACKUP ").append(r.type() == Type.LOG ? "LOG " : "DATABASE ")
                .append(q(r.database()));
        if (r.type() == Type.FILE) {
            sql.append(" FILE = ").append(literal(r.part()));
        } else if (r.type() == Type.FILEGROUP) {
            sql.append(" FILEGROUP = ").append(literal(r.part()));
        }
        sql.append("\n  TO ").append(device);
        List<String> with = new ArrayList<>();
        if (r.type() == Type.DIFFERENTIAL) {
            with.add("DIFFERENTIAL");
        }
        if (r.copyOnly()) {
            with.add("COPY_ONLY");
        }
        if (r.url() && !r.credential().isBlank()) {
            with.add("CREDENTIAL = " + literal(r.credential().strip()));
        }
        with.add(r.compression() ? "COMPRESSION" : "NO_COMPRESSION");
        if (r.checksum()) {
            with.add("CHECKSUM");
        }
        if (!r.certificate().isBlank()) {
            with.add("ENCRYPTION (ALGORITHM = AES_256, SERVER CERTIFICATE = " + q(r.certificate()) + ")");
        }
        with.add("STATS = 10");
        sql.append("\n  WITH ").append(String.join(", ", with)).append(';');
        List<AdminStatement> list = new ArrayList<>();
        list.add(AdminStatement.of(sql.toString()));
        if (r.verify()) {
            // Il file può contenere più backup: si verifica quello appena scritto, non il primo.
            List<String> options = new ArrayList<>();
            options.add("FILE = @posizione");
            if (r.url() && !r.credential().isBlank()) {
                options.add("CREDENTIAL = " + literal(r.credential().strip()));
            }
            if (r.checksum()) {
                options.add("CHECKSUM");
            }
            list.add(AdminStatement.of("DECLARE @posizione int = ISNULL((SELECT TOP (1) b.position"
                    + " FROM msdb.dbo.backupset b JOIN msdb.dbo.backupmediafamily f"
                    + " ON f.media_set_id = b.media_set_id\n  WHERE f.physical_device_name = "
                    + literal(r.destination().strip()) + " ORDER BY b.backup_set_id DESC), 1);\n"
                    + "RESTORE VERIFYONLY FROM " + device + "\n  WITH " + String.join(", ", options) + ";"));
        }
        return list;
    }

    @Override
    public Overview overview(Connection c, String database) throws SQLException {
        int engine;
        String edition;
        String defaultFolder;
        try (PreparedStatement st = c.prepareStatement("SELECT CAST(SERVERPROPERTY('EngineEdition') AS int), "
                + "CAST(SERVERPROPERTY('Edition') AS nvarchar(128)), "
                + "CAST(SERVERPROPERTY('InstanceDefaultBackupPath') AS nvarchar(512))");
                ResultSet rs = st.executeQuery()) {
            rs.next();
            engine = rs.getInt(1);
            edition = rs.getString(2);
            defaultFolder = rs.getString(3);
        }
        Set<String> folders = new LinkedHashSet<>();
        if (defaultFolder != null) {
            folders.add(defaultFolder);
        }
        // La storia dei backup e le cartelle si leggono solo con certi permessi: se mancano, si scrive a mano.
        for (String path : optional(c, "SELECT TOP (50) f.physical_device_name FROM msdb.dbo.backupmediafamily f "
                + "WHERE f.device_type = 2 ORDER BY f.media_set_id DESC", null)) {
            int cut = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
            if (cut > 0) {
                folders.add(path.substring(0, cut));
            }
        }
        boolean full = false;
        boolean log = false;
        try (PreparedStatement st = c.prepareStatement("SELECT d.recovery_model_desc, "
                + "(SELECT COUNT(*) FROM sys.master_files m WHERE m.database_id = d.database_id AND m.type = 0 "
                + "AND m.differential_base_lsn IS NOT NULL) FROM sys.databases d WHERE d.name = ?")) {
            st.setString(1, database);
            try (ResultSet rs = st.executeQuery()) {
                if (rs.next()) {
                    log = !"SIMPLE".equalsIgnoreCase(rs.getString(1));
                    full = rs.getInt(2) > 0;
                }
            }
        }
        List<String> size = optional(c, "SELECT CAST(SUM(CAST(size AS bigint)) * 8 / 1024 AS varchar(20)) "
                + "FROM sys.master_files WHERE database_id = DB_ID(?)", database);
        return new Overview(optional(c, "SELECT name FROM sys.databases WHERE name <> 'tempdb' ORDER BY name", null),
                optional(c, "SELECT name FROM sys.master_files WHERE database_id = DB_ID(?) AND type <> 1 "
                        + "ORDER BY file_id", database),
                optional(c, "SELECT DISTINCT g.name FROM sys.master_files m CROSS APPLY (SELECT name FROM "
                        + q(database) + ".sys.filegroups f WHERE f.data_space_id = m.data_space_id) g "
                        + "WHERE m.database_id = DB_ID(?)", database),
                optional(c, "SELECT name FROM master.sys.certificates WHERE name NOT LIKE '##%' "
                        + "AND pvt_key_encryption_type <> 'NA' ORDER BY name", null),
                List.copyOf(folders), size.isEmpty() ? 0 : Long.parseLong(size.getFirst()), edition, full, log,
                // 5 e 6: i servizi dove BACKUP non esiste. 4 è Express, che non comprime.
                engine != 5 && engine != 6, engine != 4);
    }

    /** I valori della prima colonna; vuoto se il permesso manca. */
    private static List<String> optional(Connection c, String sql, String parameter) {
        List<String> out = new ArrayList<>();
        try (PreparedStatement st = c.prepareStatement(sql)) {
            if (parameter != null) {
                st.setString(1, parameter);
            }
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    String value = rs.getString(1);
                    if (value != null) {
                        out.add(value);
                    }
                }
            }
        } catch (SQLException e) {
            return List.of();
        }
        return out;
    }

    @Override
    public List<Explanation> problems(Overview o, Request r) {
        List<Explanation> out = new ArrayList<>();
        if (!o.available()) {
            out.add(SqlServerText.BACKUP_UNAVAILABLE.text());
        }
        if (r.database().isBlank() || r.destination().isBlank()) {
            out.add(SqlServerText.BACKUP_NO_DESTINATION.text());
        }
        if ((r.type() == Type.DIFFERENTIAL || r.type() == Type.LOG) && !o.fullExists()) {
            out.add(SqlServerText.BACKUP_NO_FULL.text());
        }
        if (r.type() == Type.LOG && !o.logAllowed()) {
            out.add(SqlServerText.BACKUP_NO_LOG.text());
        }
        if ((r.type() == Type.FILE || r.type() == Type.FILEGROUP) && r.part().isBlank()) {
            out.add(SqlServerText.BACKUP_NO_PART.text());
        }
        if (r.compression() && !o.compressionSupported()) {
            out.add(SqlServerText.BACKUP_NO_COMPRESSION.text());
        }
        if (r.copyOnly() && r.type() == Type.DIFFERENTIAL) {
            out.add(SqlServerText.BACKUP_COPY_ONLY.text());
        }
        return out;
    }

    @Override
    public Optional<Boolean> folderExists(Connection c, String folder) {
        try (PreparedStatement st = c.prepareStatement("EXEC master.dbo.xp_fileexist ?")) {
            st.setString(1, folder);
            try (ResultSet rs = st.executeQuery()) {
                // Seconda colonna: il percorso è una cartella.
                return rs.next() ? Optional.of(rs.getInt(2) == 1) : Optional.empty();
            }
        } catch (SQLException e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<Integer> percent(Connection c, String database) throws SQLException {
        try (PreparedStatement st = c.prepareStatement("SELECT TOP (1) CAST(percent_complete AS int) "
                + "FROM sys.dm_exec_requests WHERE (command LIKE 'BACKUP%' OR command LIKE 'RESTORE VERIFY%') "
                + "AND (database_id = DB_ID(?) OR command LIKE 'RESTORE%')")) {
            st.setString(1, database);
            try (ResultSet rs = st.executeQuery()) {
                return rs.next() ? Optional.of(rs.getInt(1)) : Optional.empty();
            }
        }
    }
}
