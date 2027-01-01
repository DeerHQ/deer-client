package deer.client.driver.sqlserver;

import deer.client.db.admin.ServerView;
import deer.client.db.admin.SpaceDialect;
import deer.client.db.admin.SpaceFile;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/** Lo spazio di SQL Server: file e gruppi di file del database corrente, log e tempdb. */
final class SqlServerSpace implements SpaceDialect {
    private static final long MB = 1024 * 1024;
    private static final long PAGE = 8192;
    private static final String ALTER = "ALTER DATABASE CURRENT ";

    private final SqlServerPlugin plugin;

    SqlServerSpace(SqlServerPlugin plugin) {
        this.plugin = plugin;
    }

    private String q(String identifier) {
        return plugin.quoteIdentifier(identifier);
    }

    private static String text(String value) {
        return "N'" + value.replace("'", "''") + "'";
    }

    @Override
    public List<SpaceFile> files(Connection connection) throws SQLException {
        List<SpaceFile> out = new ArrayList<>();
        try (Statement st = connection.createStatement();
                ResultSet rs = st.executeQuery("SELECT ISNULL(g.name, 'LOG'), f.name, f.physical_name, f.type_desc, "
                        + "g.type, CAST(f.size AS bigint), CAST(FILEPROPERTY(f.name, 'SpaceUsed') AS bigint), "
                        + "CAST(f.growth AS bigint), f.is_percent_growth, CAST(f.max_size AS bigint), f.state_desc, "
                        + "g.is_read_only, g.is_default FROM sys.database_files f "
                        + "LEFT JOIN sys.filegroups g ON g.data_space_id = f.data_space_id "
                        + "ORDER BY f.type, f.file_id")) {
            while (rs.next()) {
                String type = rs.getString(4);
                SpaceFile.Kind kind = "LOG".equals(type) ? SpaceFile.Kind.LOG
                        : "FILESTREAM".equals(type) ? ("FX".equals(rs.getString(5)) ? SpaceFile.Kind.MEMORY
                                : SpaceFile.Kind.FILESTREAM)
                        : SpaceFile.Kind.DATA;
                long size = rs.getLong(6) * PAGE;
                long used = rs.getLong(7);
                long free = rs.wasNull() ? -1 : size - used * PAGE;
                long growth = rs.getLong(8);
                boolean percent = rs.getBoolean(9);
                long max = rs.getLong(10);
                String state = rs.getString(11) + (rs.getBoolean(12) ? ", READ_ONLY" : "")
                        + (rs.getBoolean(13) ? ", DEFAULT" : "");
                // max_size: -1 senza limite, 0 nessuna crescita, altrimenti pagine.
                out.add(new SpaceFile(rs.getString(1), rs.getString(2), rs.getString(3), kind, size, free,
                        growth > 0 && max != 0, percent ? growth : growth * PAGE, percent,
                        max < 0 ? -1 : max * PAGE, state));
            }
        }
        return out;
    }

    @Override
    public List<ServerView> reports() {
        return List.of(
                new ServerView("spaceObjects", SqlServerText.SPACE_OBJECTS.text(), objects(""), null),
                new ServerView("spaceLog", SqlServerText.SPACE_LOG_WAIT.text(),
                        "SELECT d.log_reuse_wait_desc AS wait_reason, d.recovery_model_desc AS recovery_model, "
                                + "x.session_id, x.login_name, x.begin_time, x.log_bytes, "
                                + "u.total_log_size_in_bytes / 1048576 AS log_mb, "
                                + "u.used_log_space_in_bytes / 1048576 AS used_mb, "
                                + "CAST(u.used_log_space_in_percent AS decimal(5,1)) AS used_percent "
                                + "FROM sys.databases d CROSS JOIN sys.dm_db_log_space_usage u "
                                + "OUTER APPLY (SELECT TOP (1) st.session_id, s.login_name, "
                                + "t.database_transaction_begin_time AS begin_time, "
                                + "t.database_transaction_log_bytes_used AS log_bytes "
                                + "FROM sys.dm_tran_database_transactions t "
                                + "JOIN sys.dm_tran_session_transactions st ON st.transaction_id = t.transaction_id "
                                + "JOIN sys.dm_exec_sessions s ON s.session_id = st.session_id "
                                + "WHERE t.database_id = d.database_id "
                                + "AND t.database_transaction_begin_time IS NOT NULL "
                                + "ORDER BY t.database_transaction_begin_time) x WHERE d.database_id = DB_ID()",
                        SqlServerText.SPACE_LOG_HELP.text()),
                new ServerView("spaceVlf", SqlServerText.SPACE_VLF.text(),
                        "SELECT file_id, vlf_sequence_number, CAST(vlf_size_mb AS decimal(12,2)) AS size_mb, "
                                + "vlf_active, vlf_status FROM sys.dm_db_log_info(DB_ID()) ORDER BY vlf_begin_offset",
                        SqlServerText.SPACE_PERMISSION.text()),
                new ServerView("spaceTemp", SqlServerText.SPACE_TEMP.text(),
                        "SELECT u.session_id, s.login_name, s.host_name, s.program_name, "
                                + "(u.user_objects_alloc_page_count - u.user_objects_dealloc_page_count) / 128 "
                                + "AS user_mb, (u.internal_objects_alloc_page_count "
                                + "- u.internal_objects_dealloc_page_count) / 128 AS internal_mb, "
                                + "(SELECT SUM(unallocated_extent_page_count) / 128 "
                                + "FROM tempdb.sys.dm_db_file_space_usage) AS tempdb_free_mb "
                                + "FROM tempdb.sys.dm_db_session_space_usage u "
                                + "JOIN sys.dm_exec_sessions s ON s.session_id = u.session_id "
                                + "ORDER BY u.user_objects_alloc_page_count - u.user_objects_dealloc_page_count "
                                + "+ u.internal_objects_alloc_page_count - u.internal_objects_dealloc_page_count DESC",
                        SqlServerText.SPACE_PERMISSION.text()));
    }

    /** Tabelle e indici, partizione per partizione, con le pagine LOB. */
    private static String objects(String where) {
        return "SELECT TOP (200) s.name AS schema_name, o.name AS object_name, i.name AS index_name, "
                + "i.type_desc AS kind, p.partition_number, ds.name AS filegroup_name, "
                + "CAST(p.used_page_count / 128.0 AS decimal(18,1)) AS used_mb, "
                + "CAST(p.lob_used_page_count / 128.0 AS decimal(18,1)) AS lob_mb, p.row_count "
                + "FROM sys.dm_db_partition_stats p "
                + "JOIN sys.objects o ON o.object_id = p.object_id AND o.is_ms_shipped = 0 "
                + "JOIN sys.schemas s ON s.schema_id = o.schema_id "
                + "JOIN sys.indexes i ON i.object_id = p.object_id AND i.index_id = p.index_id "
                + "LEFT JOIN sys.partition_schemes ps ON ps.data_space_id = i.data_space_id "
                + "LEFT JOIN sys.destination_data_spaces dds ON dds.partition_scheme_id = ps.data_space_id "
                + "AND dds.destination_id = p.partition_number "
                + "JOIN sys.data_spaces ds ON ds.data_space_id = ISNULL(dds.data_space_id, i.data_space_id) "
                + where + "ORDER BY p.used_page_count DESC";
    }

    @Override
    public String occupantsSql(String container) {
        return objects("WHERE ds.name = " + text(container) + " ");
    }

    @Override
    public List<ContainerKind> containerKinds() {
        return List.of(ContainerKind.DATA, ContainerKind.FILESTREAM, ContainerKind.MEMORY);
    }

    @Override
    public List<String> createContainerSql(ContainerKind kind, String name, String path, long sizeMb, long growthMb) {
        String contains = switch (kind) {
            case FILESTREAM -> " CONTAINS FILESTREAM";
            case MEMORY -> " CONTAINS MEMORY_OPTIMIZED_DATA";
            default -> "";
        };
        // FILESTREAM e memoria prendono una cartella: niente dimensione né crescita.
        String size = kind == ContainerKind.DATA
                ? ", SIZE = " + sizeMb + "MB, FILEGROWTH = " + growthMb + "MB" : "";
        return List.of(ALTER + "ADD FILEGROUP " + q(name) + contains + ";",
                ALTER + "ADD FILE (NAME = " + text(name) + ", FILENAME = " + text(path) + size + ") TO FILEGROUP "
                        + q(name) + ";");
    }

    @Override
    public List<ContainerAction> containerActions() {
        return List.of(ContainerAction.values());
    }

    @Override
    public List<String> containerSql(ContainerAction action, String container) {
        return List.of(ALTER + "MODIFY FILEGROUP " + q(container) + " " + action.name() + ";");
    }

    @Override
    public List<String> addFileSql(SpaceFile sibling, String path, long sizeMb, long growthMb, long maxMb) {
        String file = path.substring(Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\')) + 1);
        int dot = file.lastIndexOf('.');
        String name = dot > 0 ? file.substring(0, dot) : file;
        StringBuilder sql = new StringBuilder(ALTER)
                .append(sibling.kind() == SpaceFile.Kind.LOG ? "ADD LOG FILE" : "ADD FILE")
                .append(" (NAME = ").append(text(name)).append(", FILENAME = ").append(text(path));
        if (sibling.kind() == SpaceFile.Kind.DATA || sibling.kind() == SpaceFile.Kind.LOG) {
            sql.append(", SIZE = ").append(sizeMb).append("MB, ").append(growth(growthMb, maxMb));
        }
        sql.append(')');
        if (sibling.kind() != SpaceFile.Kind.LOG) {
            sql.append(" TO FILEGROUP ").append(q(sibling.container()));
        }
        return List.of(sql.append(';').toString());
    }

    private static String growth(long growthMb, long maxMb) {
        return "FILEGROWTH = " + growthMb + "MB, MAXSIZE = " + (maxMb < 0 ? "UNLIMITED" : maxMb + "MB");
    }

    private String modify(SpaceFile file, String what) {
        return ALTER + "MODIFY FILE (NAME = " + text(file.name()) + ", " + what + ");";
    }

    @Override
    public List<String> resizeSql(SpaceFile file, long sizeMb) {
        return List.of(modify(file, "SIZE = " + sizeMb + "MB"));
    }

    @Override
    public List<String> growthSql(SpaceFile file, long growthMb, long maxMb) {
        // Per spegnere la crescita basta FILEGROWTH = 0: MAXSIZE non conta.
        return List.of(modify(file, growthMb == 0 ? "FILEGROWTH = 0" : growth(growthMb, maxMb)));
    }

    @Override
    public List<String> removeSql(SpaceFile file) {
        return List.of(ALTER + "REMOVE FILE " + q(file.name()) + ";");
    }

    @Override
    public boolean supportsTailOnly() {
        return true;
    }

    @Override
    public List<String> shrinkSql(SpaceFile file, long targetMb, boolean tailOnly) {
        return List.of("DBCC SHRINKFILE (" + text(file.name()) + ", "
                + (tailOnly ? "TRUNCATEONLY" : Long.toString(Math.max(targetMb, 1))) + ");");
    }

    @Override
    public List<String> shrinkDatabaseSql(boolean tailOnly) {
        return List.of("DBCC SHRINKDATABASE (0" + (tailOnly ? ", TRUNCATEONLY" : "") + ");");
    }
}
