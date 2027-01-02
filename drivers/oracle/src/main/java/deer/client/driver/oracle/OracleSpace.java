package deer.client.driver.oracle;

import deer.client.db.admin.ServerView;
import deer.client.db.admin.SpaceDialect;
import deer.client.db.admin.SpaceFile;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Lo spazio di Oracle, dalle viste DBA: file dei tablespace, temporaneo,
 * undo, segmenti più grandi e ricostruzioni. L'AWR non si legge: richiede
 * una licenza a parte.
 */
final class OracleSpace implements SpaceDialect {
    private static final String OWNERS =
            " IN (SELECT username FROM all_users WHERE oracle_maintained = 'N')";

    private final OraclePlugin plugin;

    OracleSpace(OraclePlugin plugin) {
        this.plugin = plugin;
    }

    private String q(String identifier) {
        return plugin.quoteIdentifier(identifier);
    }

    private static String text(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    @Override
    public List<SpaceFile> files(Connection connection) throws SQLException {
        List<SpaceFile> out = new ArrayList<>();
        try (Statement st = connection.createStatement();
                ResultSet rs = st.executeQuery("SELECT f.tablespace_name, f.file_name, t.contents, f.bytes, "
                        + "NVL((SELECT SUM(s.bytes) FROM dba_free_space s WHERE s.file_id = f.file_id), 0), "
                        + "f.autoextensible, f.increment_by * t.block_size, f.maxbytes, t.status "
                        + "FROM dba_data_files f JOIN dba_tablespaces t ON t.tablespace_name = f.tablespace_name "
                        + "UNION ALL SELECT f.tablespace_name, f.file_name, t.contents, f.bytes, "
                        + "f.bytes - NVL((SELECT SUM(p.bytes_used) FROM v$temp_extent_pool p "
                        + "WHERE p.file_id = f.file_id), 0), f.autoextensible, f.increment_by * t.block_size, "
                        + "f.maxbytes, t.status FROM dba_temp_files f "
                        + "JOIN dba_tablespaces t ON t.tablespace_name = f.tablespace_name ORDER BY 1, 2")) {
            while (rs.next()) {
                String contents = rs.getString(3);
                SpaceFile.Kind kind = "TEMPORARY".equals(contents) ? SpaceFile.Kind.TEMP
                        : "UNDO".equals(contents) ? SpaceFile.Kind.UNDO : SpaceFile.Kind.DATA;
                boolean auto = "YES".equals(rs.getString(6));
                // Oracle non ha un «senza limite»: dichiara il massimo del formato del file.
                out.add(new SpaceFile(rs.getString(1), rs.getString(2), rs.getString(2), kind, rs.getLong(4),
                        rs.getLong(5), auto, auto ? rs.getLong(7) : 0, false, auto ? rs.getLong(8) : rs.getLong(4),
                        rs.getString(9)));
            }
        }
        return out;
    }

    @Override
    public List<ServerView> reports() {
        return List.of(
                new ServerView("spaceObjects", OracleText.SPACE_OBJECTS.text(), segments(""),
                        OracleText.SPACE_PERMISSION.text()),
                new ServerView("spaceTemp", OracleText.SPACE_TEMP.text(),
                        "SELECT s.sid, s.serial#, s.username, s.program, u.tablespace, u.segtype, "
                                + "ROUND(u.blocks * t.block_size / 1048576, 1) AS used_mb, u.sql_id "
                                + "FROM v$tempseg_usage u JOIN v$session s ON s.saddr = u.session_addr "
                                + "JOIN dba_tablespaces t ON t.tablespace_name = u.tablespace "
                                + "ORDER BY u.blocks DESC", OracleText.SPACE_PERMISSION.text()),
                new ServerView("spaceUndo", OracleText.SPACE_UNDO.text(),
                        "SELECT s.sid, s.serial#, s.username, s.program, x.start_time, "
                                + "ROUND(x.used_ublk * p.value / 1048576, 1) AS undo_mb "
                                + "FROM v$transaction x JOIN v$session s ON s.taddr = x.addr "
                                + "CROSS JOIN (SELECT TO_NUMBER(value) AS value FROM v$parameter "
                                + "WHERE name = 'db_block_size') p ORDER BY x.used_ublk DESC",
                        OracleText.SPACE_PERMISSION.text()),
                new ServerView("spaceRetention", OracleText.SPACE_RETENTION.text(),
                        "SELECT begin_time, undoblks, txncount, maxquerylen, tuned_undoretention, ssolderrcnt, "
                                + "nospaceerrcnt FROM v$undostat ORDER BY begin_time DESC "
                                + "FETCH FIRST 144 ROWS ONLY", OracleText.SPACE_PERMISSION.text()));
    }

    /** I segmenti più grandi: tabelle, indici, LOB e partizioni. */
    private static String segments(String where) {
        return "SELECT s.owner, s.segment_name, s.partition_name, s.segment_type, l.table_name, l.column_name, "
                + "s.tablespace_name, ROUND(s.bytes / 1048576, 1) AS used_mb FROM dba_segments s "
                + "LEFT JOIN dba_lobs l ON l.owner = s.owner AND l.segment_name = s.segment_name "
                + "WHERE s.owner" + OWNERS + where + " ORDER BY s.bytes DESC FETCH FIRST 200 ROWS ONLY";
    }

    @Override
    public String occupantsSql(String container) {
        return segments(" AND s.tablespace_name = " + text(container));
    }

    @Override
    public Optional<String> fileMapSql(SpaceFile file) {
        if (file.kind() == SpaceFile.Kind.TEMP) {
            return Optional.empty();
        }
        return Optional.of("SELECT e.block_id, e.blocks, ROUND(e.bytes / 1048576, 2) AS mb, e.owner, "
                + "e.segment_name, e.partition_name, e.segment_type FROM dba_extents e "
                + "WHERE e.file_id = (SELECT file_id FROM dba_data_files WHERE file_name = " + text(file.path())
                + ") ORDER BY e.block_id DESC FETCH FIRST 500 ROWS ONLY");
    }

    @Override
    public OptionalLong minimumBytes(Connection connection, SpaceFile file) throws SQLException {
        if (file.kind() == SpaceFile.Kind.TEMP) {
            return OptionalLong.empty();
        }
        // L'ultimo extent occupato: sotto quel punto il file non si riduce.
        try (PreparedStatement ps = connection.prepareStatement("SELECT NVL(MAX(e.block_id + e.blocks - 1), 0) "
                + "* MAX(t.block_size) FROM dba_data_files f "
                + "JOIN dba_tablespaces t ON t.tablespace_name = f.tablespace_name "
                + "LEFT JOIN dba_extents e ON e.file_id = f.file_id WHERE f.file_name = ?")) {
            ps.setString(1, file.path());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? OptionalLong.of(rs.getLong(1)) : OptionalLong.empty();
            }
        }
    }

    @Override
    public List<ContainerKind> containerKinds() {
        return List.of(ContainerKind.DATA, ContainerKind.TEMPORARY, ContainerKind.UNDO);
    }

    @Override
    public List<String> createContainerSql(ContainerKind kind, String name, String path, long sizeMb, long growthMb) {
        String what = switch (kind) {
            case TEMPORARY -> "CREATE TEMPORARY TABLESPACE " + q(name) + " TEMPFILE ";
            case UNDO -> "CREATE UNDO TABLESPACE " + q(name) + " DATAFILE ";
            default -> "CREATE TABLESPACE " + q(name) + " DATAFILE ";
        };
        return List.of(what + text(path) + " SIZE " + sizeMb + "M " + autoextend(growthMb, -1) + ";");
    }

    @Override
    public List<ContainerAction> containerActions() {
        return List.of(ContainerAction.values());
    }

    @Override
    public List<String> containerSql(ContainerAction action, String container) {
        String sql = switch (action) {
            case DEFAULT -> "ALTER DATABASE DEFAULT TABLESPACE " + q(container);
            case READ_ONLY -> "ALTER TABLESPACE " + q(container) + " READ ONLY";
            case READ_WRITE -> "ALTER TABLESPACE " + q(container) + " READ WRITE";
        };
        return List.of(sql + ";");
    }

    private static String autoextend(long growthMb, long maxMb) {
        return growthMb == 0 ? "AUTOEXTEND OFF"
                : "AUTOEXTEND ON NEXT " + growthMb + "M MAXSIZE " + (maxMb < 0 ? "UNLIMITED" : maxMb + "M");
    }

    private static String file(SpaceFile file) {
        return (file.kind() == SpaceFile.Kind.TEMP ? "ALTER DATABASE TEMPFILE " : "ALTER DATABASE DATAFILE ")
                + text(file.path()) + " ";
    }

    private String alterTablespace(SpaceFile file, String verb) {
        return "ALTER TABLESPACE " + q(file.container()) + " " + verb
                + (file.kind() == SpaceFile.Kind.TEMP ? " TEMPFILE " : " DATAFILE ");
    }

    @Override
    public List<String> addFileSql(SpaceFile sibling, String path, long sizeMb, long growthMb, long maxMb) {
        return List.of(alterTablespace(sibling, "ADD") + text(path) + " SIZE " + sizeMb + "M "
                + autoextend(growthMb, maxMb) + ";");
    }

    @Override
    public List<String> resizeSql(SpaceFile file, long sizeMb) {
        return List.of(file(file) + "RESIZE " + sizeMb + "M;");
    }

    @Override
    public List<String> growthSql(SpaceFile file, long growthMb, long maxMb) {
        return List.of(file(file) + autoextend(growthMb, maxMb) + ";");
    }

    @Override
    public List<String> removeSql(SpaceFile file) {
        return List.of(alterTablespace(file, "DROP") + text(file.path()) + ";");
    }

    @Override
    public List<String> shrinkSql(SpaceFile file, long targetMb, boolean tailOnly) {
        return resizeSql(file, Math.max(targetMb, 1));
    }

    @Override
    public Optional<String> statisticsSql(String nameFilter) {
        String like = nameFilter.isBlank() ? ""
                : " AND t.table_name LIKE " + text("%" + nameFilter.strip().toUpperCase(java.util.Locale.ROOT) + "%");
        return Optional.of("SELECT t.owner, t.table_name, t.num_rows, t.sample_size, t.last_analyzed, "
                + "s.stattype_locked, s.stale_stats, (SELECT COUNT(*) FROM dba_tab_col_statistics c "
                + "WHERE c.owner = t.owner AND c.table_name = t.table_name AND c.histogram <> 'NONE') AS histograms "
                + "FROM dba_tables t LEFT JOIN dba_tab_statistics s ON s.owner = t.owner "
                + "AND s.table_name = t.table_name AND s.object_type = 'TABLE' WHERE t.owner" + OWNERS + like
                + " ORDER BY 1, 2 FETCH FIRST 500 ROWS ONLY");
    }

    @Override
    public List<String> statisticsActionSql(StatisticsAction action, String owner, String table,
            StatisticsChoice choice) {
        String own = "ownname => " + text("\"" + owner + "\"");
        String target = own + ", tabname => " + text("\"" + table + "\"");
        String body = switch (action) {
            case GATHER -> "  DBMS_STATS.GATHER_TABLE_STATS(" + target + ", estimate_percent => "
                    + (choice.percent() > 0 ? String.valueOf(Math.min(choice.percent(), 100))
                            : "DBMS_STATS.AUTO_SAMPLE_SIZE")
                    + ", method_opt => 'FOR ALL COLUMNS SIZE " + (choice.histograms() ? "AUTO" : "1")
                    + "', cascade => TRUE);\n";
            case LOCK -> "  DBMS_STATS.LOCK_TABLE_STATS(" + target + ");\n";
            case UNLOCK -> "  DBMS_STATS.UNLOCK_TABLE_STATS(" + target + ");\n";
            case EXPORT -> "  SELECT COUNT(*) INTO n FROM all_tables WHERE owner = " + text(owner)
                    + " AND table_name = 'DC_STATS';\n  IF n = 0 THEN\n    DBMS_STATS.CREATE_STAT_TABLE(" + own
                    + ", stattab => 'DC_STATS');\n  END IF;\n  DBMS_STATS.EXPORT_TABLE_STATS(" + target
                    + ", stattab => 'DC_STATS', statid => " + text(tag(choice)) + ");\n";
            case IMPORT -> "  DBMS_STATS.IMPORT_TABLE_STATS(" + target + ", stattab => 'DC_STATS', statid => "
                    + text(tag(choice)) + ");\n";
            case RESTORE -> {
                if (!choice.asOf().strip().matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}")) {
                    throw new IllegalArgumentException("AAAA-MM-GG HH:MM");
                }
                yield "  DBMS_STATS.RESTORE_TABLE_STATS(" + target + ", as_of_timestamp => TO_TIMESTAMP("
                        + text(choice.asOf().strip()) + ", 'YYYY-MM-DD HH24:MI'));\n";
            }
        };
        String declare = action == StatisticsAction.EXPORT ? "DECLARE\n  n PLS_INTEGER;\n" : "";
        return List.of(declare + "BEGIN\n" + body + "END;");
    }

    private static String tag(StatisticsChoice choice) {
        String tag = choice.tag().strip().toUpperCase(java.util.Locale.ROOT);
        if (!tag.matches("[A-Z][A-Z0-9_]{0,29}")) {
            throw new IllegalArgumentException("A-Z 0-9 _");
        }
        return tag;
    }

    @Override
    public Optional<String> reclaimSql(long minMb) {
        long bytes = Math.max(0, minMb) * 1024 * 1024;
        // Recuperabile: lo spazio del segmento meno le righe stimate dalle statistiche (10% di margine).
        return Optional.of("SELECT * FROM (SELECT 'TABLE' AS kind, t.owner, t.table_name AS name, "
                + "CAST(NULL AS VARCHAR2(128)) AS lob_column, ROUND(s.bytes / 1048576, 1) AS used_mb, "
                + "ROUND(GREATEST(s.bytes - t.num_rows * t.avg_row_len * 1.1, 0) / 1048576, 1) AS reclaimable_mb, "
                + "t.chain_cnt AS chained_rows, CAST(NULL AS VARCHAR2(128)) AS partition_name FROM dba_tables t JOIN dba_segments s ON s.owner = t.owner "
                + "AND s.segment_name = t.table_name AND s.segment_type = 'TABLE' WHERE t.owner" + OWNERS
                + " AND (s.bytes - t.num_rows * t.avg_row_len * 1.1 >= " + bytes + " OR t.chain_cnt > 0) "
                + "UNION ALL SELECT 'INDEX', i.owner, i.index_name, NULL, ROUND(s.bytes / 1048576, 1), NULL, NULL, NULL "
                + "FROM dba_indexes i JOIN dba_segments s ON s.owner = i.owner AND s.segment_name = i.index_name "
                + "AND s.segment_type = 'INDEX' WHERE i.index_type <> 'LOB' AND i.owner" + OWNERS
                + " AND s.bytes >= " + bytes + " UNION ALL SELECT 'LOB', l.owner, l.table_name, l.column_name, "
                + "ROUND(s.bytes / 1048576, 1), NULL, NULL, NULL FROM dba_lobs l JOIN dba_segments s "
                + "ON s.owner = l.owner AND s.segment_name = l.segment_name AND s.segment_type = 'LOBSEGMENT' "
                + "WHERE l.owner" + OWNERS + " AND s.bytes >= " + bytes
                + " UNION ALL SELECT 'PARTITION', p.table_owner, p.table_name, NULL, ROUND(s.bytes / 1048576, 1), "
                + "ROUND(GREATEST(s.bytes - p.num_rows * p.avg_row_len * 1.1, 0) / 1048576, 1), p.chain_cnt, "
                + "p.partition_name FROM dba_tab_partitions p JOIN dba_segments s ON s.owner = p.table_owner "
                + "AND s.segment_name = p.table_name AND s.partition_name = p.partition_name "
                + "AND s.segment_type = 'TABLE PARTITION' WHERE p.table_owner" + OWNERS
                + " AND (s.bytes - p.num_rows * p.avg_row_len * 1.1 >= " + bytes + " OR p.chain_cnt > 0)"
                + " UNION ALL SELECT 'INDEX PARTITION', s.owner, s.segment_name, NULL, "
                + "ROUND(s.bytes / 1048576, 1), NULL, NULL, s.partition_name FROM dba_segments s "
                + "WHERE s.segment_type = 'INDEX PARTITION' AND s.owner" + OWNERS + " AND s.bytes >= " + bytes
                + " UNION ALL SELECT 'LOB PARTITION', l.table_owner, l.table_name, l.column_name, "
                + "ROUND(s.bytes / 1048576, 1), NULL, NULL, l.partition_name FROM dba_lob_partitions l "
                + "JOIN dba_segments s ON s.owner = l.table_owner AND s.segment_name = l.lob_name "
                + "AND s.partition_name = l.lob_partition_name WHERE l.table_owner" + OWNERS
                + " AND s.bytes >= " + bytes
                + ") ORDER BY reclaimable_mb DESC NULLS LAST, used_mb DESC");
    }

    @Override
    public List<String> rebuildSql(Connection connection, List<String> row, String tablespace) throws SQLException {
        String owner = row.get(1);
        String name = q(owner) + "." + q(row.get(2));
        String to = tablespace.isBlank() ? "" : " TABLESPACE " + q(tablespace.strip());
        switch (row.get(0)) {
            case "PARTITION" -> {
                return List.of("ALTER TABLE " + name + " MOVE PARTITION " + q(row.get(7)) + to + " UPDATE INDEXES;");
            }
            case "INDEX PARTITION" -> {
                return List.of("ALTER INDEX " + name + " REBUILD PARTITION " + q(row.get(7)) + to + ";");
            }
            case "LOB PARTITION" -> {
                String where = tablespace.isBlank()
                        ? lobPartitionTablespace(connection, owner, row.get(2), row.get(3), row.get(7))
                        : tablespace.strip();
                return List.of("ALTER TABLE " + name + " MOVE PARTITION " + q(row.get(7)) + " LOB (" + q(row.get(3))
                        + ") STORE AS (TABLESPACE " + q(where) + ");");
            }
            case "INDEX" -> {
                return List.of("ALTER INDEX " + name + " REBUILD" + to + ";");
            }
            case "LOB" -> {
                String where = tablespace.isBlank() ? lobTablespace(connection, owner, row.get(2), row.get(3))
                        : tablespace.strip();
                return List.of("ALTER TABLE " + name + " MOVE LOB (" + q(row.get(3)) + ") STORE AS (TABLESPACE "
                        + q(where) + ");");
            }
            default -> {
                // MOVE conserva vincoli, trigger, permessi e commenti, ma lascia gli indici inutilizzabili.
                List<String> out = new ArrayList<>();
                out.add("ALTER TABLE " + name + " MOVE" + to + ";");
                try (PreparedStatement ps = connection.prepareStatement("SELECT owner, index_name FROM all_indexes "
                        + "WHERE table_owner = ? AND table_name = ? AND index_type NOT IN ('LOB', 'IOT - TOP') "
                        + "AND partitioned = 'NO' ORDER BY 1, 2")) {
                    ps.setString(1, owner);
                    ps.setString(2, row.get(2));
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            out.add("ALTER INDEX " + q(rs.getString(1)) + "." + q(rs.getString(2)) + " REBUILD;");
                        }
                    }
                }
                return out;
            }
        }
    }

    private static String lobPartitionTablespace(Connection connection, String owner, String table, String column,
            String partition) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT tablespace_name FROM all_lob_partitions "
                + "WHERE table_owner = ? AND table_name = ? AND column_name = ? AND partition_name = ?")) {
            ps.setString(1, owner);
            ps.setString(2, table);
            ps.setString(3, column);
            ps.setString(4, partition);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && rs.getString(1) != null) {
                    return rs.getString(1);
                }
                throw new SQLException("LOB " + owner + "." + table + "." + column + " " + partition);
            }
        }
    }

    private static String lobTablespace(Connection connection, String owner, String table, String column)
            throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT tablespace_name FROM all_lobs "
                + "WHERE owner = ? AND table_name = ? AND column_name = ?")) {
            ps.setString(1, owner);
            ps.setString(2, table);
            ps.setString(3, column);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && rs.getString(1) != null) {
                    return rs.getString(1);
                }
                throw new SQLException("LOB " + owner + "." + table + "." + column);
            }
        }
    }
}
