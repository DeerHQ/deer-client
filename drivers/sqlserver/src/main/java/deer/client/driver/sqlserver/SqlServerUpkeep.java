package deer.client.driver.sqlserver;

import deer.client.db.admin.MaintenancePlan;
import deer.client.db.admin.Upkeep;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** La manutenzione di SQL Server: viste di sistema, {@code DBCC} e il piano in T-SQL. */
final class SqlServerUpkeep implements Upkeep {
    /** Le misure di un intero database possono durare, ma non per sempre. */
    private static final int TIMEOUT_SECONDS = 1800;

    private static final Pattern IDENTITY = Pattern.compile(
            "identity value '([^']*)', current column value '([^']*)'");

    private final SqlServerPlugin plugin;

    SqlServerUpkeep(SqlServerPlugin plugin) {
        this.plugin = plugin;
    }

    private String q(String identifier) {
        return plugin.quoteIdentifier(identifier);
    }

    private String table(String schema, String table) {
        return q(schema) + "." + q(table);
    }

    private static String literal(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }

    @Override
    public Features features(Connection c) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT CAST(SERVERPROPERTY('EngineEdition') AS int), "
                        + "CAST(PARSENAME(CAST(SERVERPROPERTY('ProductVersion') AS nvarchar(64)), 4) AS int)")) {
            rs.next();
            return features(rs.getInt(1), rs.getInt(2));
        }
    }

    /** Le edizioni 5 e 8 sono quelle in cloud: la versione che dichiarano è ferma, ma hanno tutto. */
    static Features features(int edition, int version) {
        boolean cloud = edition == 5 || edition == 8;
        boolean online = edition == 3 || cloud;
        boolean compression = online || version >= 13;
        return new Features(online, online && (cloud || version >= 14), compression,
                compression && (cloud || version >= 15), edition != 4 && edition != 5, edition != 5);
    }

    private static PreparedStatement prepare(Connection c, String sql, Consumer<Statement> running,
            String... parameters) throws SQLException {
        PreparedStatement ps = c.prepareStatement(sql);
        ps.setQueryTimeout(TIMEOUT_SECONDS);
        for (int i = 0; i < parameters.length; i++) {
            ps.setString(i + 1, parameters[i]);
        }
        running.accept(ps);
        return ps;
    }

    // ------------------------------------------------------------------ indici

    /** La frammentazione di un columnstore sono le righe cancellate: la vista c'è da SQL Server 2016. */
    private static String columnstore(String column) {
        return "CASE WHEN i.type IN (5, 6) THEN " + column;
    }

    private static String indexQuery(String mode) {
        return "SELECT s.name, o.name, COALESCE(i.name, N''), i.index_id, i.is_disabled, i.fill_factor, "
                + columnstore("COALESCE(z.pages, 0)") + " ELSE COALESCE(p.pages, 0) END, "
                + columnstore("COALESCE(z.deleted, 0)") + " ELSE COALESCE(p.fragmentation, 0) END, "
                + columnstore("-1") + " ELSE COALESCE(p.density, -1) END, "
                + "COALESCE(u.user_seeks + u.user_scans + u.user_lookups, 0) AS reads, i.type "
                + "FROM sys.indexes i JOIN sys.objects o ON o.object_id = i.object_id AND o.type = 'U' "
                + "AND o.is_ms_shipped = 0 JOIN sys.schemas s ON s.schema_id = o.schema_id "
                + "OUTER APPLY (SELECT SUM(f.page_count) AS pages, SUM(f.avg_fragmentation_in_percent * f.page_count) "
                + "/ NULLIF(SUM(f.page_count), 0) AS fragmentation, AVG(f.avg_page_space_used_in_percent) AS density "
                + "FROM sys.dm_db_index_physical_stats(DB_ID(), i.object_id, i.index_id, NULL, '" + mode + "') f "
                + "WHERE f.index_level = 0 AND f.alloc_unit_type_desc = 'IN_ROW_DATA') p "
                + "OUTER APPLY (SELECT (SELECT SUM(d.used_page_count) FROM sys.dm_db_partition_stats d "
                + "WHERE d.object_id = i.object_id AND d.index_id = i.index_id) AS pages, (SELECT "
                + "SUM(r.deleted_rows) * 100.0 / NULLIF(SUM(r.total_rows), 0) "
                + "FROM sys.dm_db_column_store_row_group_physical_stats r WHERE r.object_id = i.object_id "
                + "AND r.index_id = i.index_id) AS deleted) z "
                + "LEFT JOIN sys.dm_db_index_usage_stats u ON u.database_id = DB_ID() "
                + "AND u.object_id = i.object_id AND u.index_id = i.index_id "
                + "WHERE i.type IN (0, 1, 2, 5, 6) AND i.is_hypothetical = 0";
    }

    @Override
    public List<IndexHealth> indexes(Connection c, String schema, String table, Depth depth,
            Consumer<Statement> running) throws SQLException {
        String mode = switch (depth) {
            case LIGHT -> "LIMITED";
            case SAMPLED -> "SAMPLED";
            case FULL -> "DETAILED";
        };
        Map<String, Resumable> resumable = resumable(c);
        String sql = indexQuery(mode) + (schema.isEmpty() ? "" : " AND s.name = ?")
                + (table.isEmpty() ? "" : " AND o.name = ?") + " ORDER BY 1, 2, i.index_id";
        String[] parameters = schema.isEmpty() ? new String[0]
                : table.isEmpty() ? new String[] {schema} : new String[] {schema, table};
        List<IndexHealth> out = new ArrayList<>();
        try (PreparedStatement ps = prepare(c, sql, running, parameters); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String s = rs.getString(1);
                String t = rs.getString(2);
                String i = rs.getString(3);
                int type = rs.getInt(11);
                Shape shape = type == 0 ? Shape.HEAP : type == 5 || type == 6 ? Shape.COLUMNSTORE : Shape.ROWSTORE;
                out.add(new IndexHealth(s, t, i, rs.getInt(4) <= 1 || type == 5, rs.getBoolean(5), rs.getLong(7),
                        rs.getDouble(8), rs.getDouble(9), rs.getInt(6), rs.getLong(10),
                        resumable.getOrDefault(s + "\n" + t + "\n" + i, Resumable.NONE), shape));
            }
        }
        return out;
    }

    private Map<String, Resumable> resumable(Connection c) throws SQLException {
        Map<String, Resumable> out = new HashMap<>();
        if (!features(c).resumable()) {
            return out;
        }
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT OBJECT_SCHEMA_NAME(object_id), OBJECT_NAME(object_id), name, state_desc "
                        + "FROM sys.index_resumable_operations")) {
            while (rs.next()) {
                out.put(rs.getString(1) + "\n" + rs.getString(2) + "\n" + rs.getString(3),
                        "PAUSED".equals(rs.getString(4)) ? Resumable.PAUSED : Resumable.RUNNING);
            }
        }
        return out;
    }

    private String alter(IndexHealth i) {
        return "ALTER INDEX " + q(i.index()) + " ON " + table(i.schema(), i.table()) + " ";
    }

    @Override
    public String rebuildSql(IndexHealth index, Rebuild options) {
        List<String> with = new ArrayList<>();
        boolean rows = index.shape() == Shape.ROWSTORE;
        if (rows && options.fillFactor() > 0 && options.fillFactor() <= 100) {
            with.add("FILLFACTOR = " + options.fillFactor());
        }
        if (options.online() || options.resumable()) {
            with.add("ONLINE = ON");
        }
        if (rows && options.resumable()) {
            with.add("RESUMABLE = ON");
        }
        String target = index.heap() ? "ALTER TABLE " + table(index.schema(), index.table()) + " " : alter(index);
        return target + "REBUILD" + (with.isEmpty() ? "" : " WITH (" + String.join(", ", with) + ")") + ";";
    }

    @Override
    public String reorganizeSql(IndexHealth index) {
        return alter(index) + "REORGANIZE;";
    }

    @Override
    public String disableSql(IndexHealth index) {
        return alter(index) + "DISABLE;";
    }

    @Override
    public String pauseSql(IndexHealth index) {
        return alter(index) + "PAUSE;";
    }

    @Override
    public String resumeSql(IndexHealth index) {
        return alter(index) + "RESUME;";
    }

    @Override
    public String abortSql(IndexHealth index) {
        return alter(index) + "ABORT;";
    }

    // ------------------------------------------------------------------ statistiche

    @Override
    public List<Statistic> statistics(Connection c, String schema, String table, Consumer<Statement> running)
            throws SQLException {
        String sql = "SELECT s.name, o.name, st.name, STUFF((SELECT ', ' + col.name FROM sys.stats_columns sc "
                + "JOIN sys.columns col ON col.object_id = sc.object_id AND col.column_id = sc.column_id "
                + "WHERE sc.object_id = st.object_id AND sc.stats_id = st.stats_id ORDER BY sc.stats_column_id "
                + "FOR XML PATH(''), TYPE).value('.', 'nvarchar(max)'), 1, 2, ''), "
                + "CONVERT(varchar(19), p.last_updated, 120), COALESCE(DATEDIFF(DAY, p.last_updated, SYSDATETIME()), -1), "
                + "COALESCE(p.rows, 0), COALESCE(p.rows_sampled, 0), COALESCE(p.modification_counter, 0), "
                + "CASE WHEN EXISTS (SELECT 1 FROM sys.indexes i WHERE i.object_id = st.object_id "
                + "AND i.index_id = st.stats_id) THEN 1 ELSE 0 END "
                + "FROM sys.stats st JOIN sys.objects o ON o.object_id = st.object_id AND o.type = 'U' "
                + "AND o.is_ms_shipped = 0 JOIN sys.schemas s ON s.schema_id = o.schema_id "
                + "OUTER APPLY sys.dm_db_stats_properties(st.object_id, st.stats_id) p WHERE 1 = 1"
                + (schema.isEmpty() ? "" : " AND s.name = ?") + (table.isEmpty() ? "" : " AND o.name = ?")
                + " ORDER BY 1, 2, 3";
        String[] parameters = schema.isEmpty() ? new String[0]
                : table.isEmpty() ? new String[] {schema} : new String[] {schema, table};
        List<Statistic> out = new ArrayList<>();
        try (PreparedStatement ps = prepare(c, sql, running, parameters); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(new Statistic(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5) == null ? "" : rs.getString(5), rs.getLong(6), rs.getLong(7), rs.getLong(8),
                        rs.getLong(9), rs.getInt(10) == 1));
            }
        }
        return out;
    }

    @Override
    public List<List<String>> histogram(Connection c, Statistic s, Consumer<Statement> running) throws SQLException {
        String sql = "DBCC SHOW_STATISTICS (" + literal(table(s.schema(), s.table())) + ", " + literal(s.name())
                + ") WITH HISTOGRAM, NO_INFOMSGS";
        List<List<String>> out = new ArrayList<>();
        try (Statement st = c.createStatement()) {
            running.accept(st);
            try (ResultSet rs = st.executeQuery(sql)) {
                ResultSetMetaData md = rs.getMetaData();
                List<String> header = new ArrayList<>();
                for (int i = 1; i <= md.getColumnCount(); i++) {
                    header.add(md.getColumnLabel(i));
                }
                out.add(header);
                while (rs.next()) {
                    List<String> row = new ArrayList<>();
                    for (int i = 1; i <= md.getColumnCount(); i++) {
                        row.add(String.valueOf(rs.getString(i)));
                    }
                    out.add(row);
                }
            }
        }
        return out;
    }

    @Override
    public String createStatisticsSql(String schema, String table, String name, List<String> columns) {
        return "CREATE STATISTICS " + q(name) + " ON " + table(schema, table) + " ("
                + String.join(", ", columns.stream().map(this::q).toList()) + ");";
    }

    @Override
    public String updateStatisticsSql(Statistic s, boolean fullScan) {
        return "UPDATE STATISTICS " + table(s.schema(), s.table()) + " " + q(s.name())
                + (fullScan ? " WITH FULLSCAN" : "") + ";";
    }

    @Override
    public String dropStatisticsSql(Statistic s) {
        return "DROP STATISTICS " + table(s.schema(), s.table()) + "." + q(s.name()) + ";";
    }

    // ------------------------------------------------------------------ compressione

    @Override
    public List<Estimate> estimate(Connection c, String schema, String table, Compression compression,
            Consumer<Statement> running) throws SQLException {
        // Nome, tipo e dimensione di ogni indice; l'archivio vale solo per gli indici a colonne.
        Map<Integer, String> names = new HashMap<>();
        try (PreparedStatement ps = prepare(c, "SELECT index_id, COALESCE(name, ''), type FROM sys.indexes "
                + "WHERE object_id = OBJECT_ID(?)", running, table(schema, table));
                ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                boolean columnstore = rs.getInt(3) == 5 || rs.getInt(3) == 6;
                if (columnstore == (compression == Compression.COLUMNSTORE_ARCHIVE)) {
                    names.put(rs.getInt(1), rs.getString(2));
                }
            }
        }
        Map<Integer, long[]> sizes = new java.util.TreeMap<>();
        for (int id : names.keySet()) {
            try (PreparedStatement ps = prepare(c, "EXEC sys.sp_estimate_data_compression_savings "
                    + "@schema_name = ?, @object_name = ?, @index_id = " + id + ", @partition_number = NULL, "
                    + "@data_compression = '" + compression.name() + "'", running, schema, table);
                    ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long[] size = sizes.computeIfAbsent(id, k -> new long[2]);
                    size[0] += rs.getLong(5);
                    size[1] += rs.getLong(6);
                }
            }
        }
        return sizes.entrySet().stream()
                .map(e -> new Estimate(names.get(e.getKey()), e.getValue()[0], e.getValue()[1])).toList();
    }

    @Override
    public String compressSql(String schema, String table, Estimate e, Compression compression) {
        String target = e.index().isEmpty() ? "ALTER TABLE " + table(schema, table)
                : "ALTER INDEX " + q(e.index()) + " ON " + table(schema, table);
        return target + " REBUILD WITH (DATA_COMPRESSION = " + compression.name() + ");";
    }

    // ------------------------------------------------------------------ controlli

    /** Il comando del controllo. Nessuno ripara: {@code NORESEED} non tocca il contatore. */
    String checkSql(Check check, String schema, String table) {
        String name = table.isEmpty() ? "" : literal(table(schema, table));
        return switch (check) {
            case DATABASE -> "DBCC CHECKDB WITH NO_INFOMSGS, TABLERESULTS";
            case TABLE -> "DBCC CHECKTABLE (" + name + ") WITH NO_INFOMSGS, TABLERESULTS";
            case ALLOCATION -> "DBCC CHECKALLOC WITH NO_INFOMSGS, TABLERESULTS";
            case CATALOG -> "DBCC CHECKCATALOG WITH NO_INFOMSGS";
            case CONSTRAINTS -> "DBCC CHECKCONSTRAINTS" + (name.isEmpty() ? "" : " (" + name + ")")
                    + " WITH ALL_CONSTRAINTS";
            case IDENTITY -> "DBCC CHECKIDENT (" + name + ", NORESEED)";
        };
    }

    /** Vero per i numeri dei messaggi di corruzione; gli altri errori dicono che il controllo non è partito. */
    static boolean corruption(int code) {
        // Nello stesso intervallo stanno anche avvisi di rito, come la fine di ogni DBCC (2528).
        if (code == 2528 || code == 2536 || code == 2593) {
            return false;
        }
        return code >= 8900 && code <= 8999 || code >= 2500 && code <= 2599 && code != 2501
                || code >= 3850 && code <= 3859;
    }

    @Override
    public CheckResult check(Connection c, Check check, String schema, String table, Consumer<Statement> running)
            throws SQLException {
        String sql = checkSql(check, schema, table);
        List<Problem> problems = new ArrayList<>();
        StringBuilder out = new StringBuilder();
        Map<Integer, String> objects = new HashMap<>();
        try (Statement st = c.createStatement()) {
            st.setQueryTimeout(TIMEOUT_SECONDS);
            running.accept(st);
            c.clearWarnings();
            Map<Integer, Integer> ids = new HashMap<>();
            try {
                boolean rows = st.execute(sql);
                while (true) {
                    messages(st.getWarnings(), problems, out);
                    st.clearWarnings();
                    if (rows) {
                        try (ResultSet rs = st.getResultSet()) {
                            read(rs, check, problems, ids, out);
                        }
                    } else if (st.getUpdateCount() == -1) {
                        break;
                    }
                    rows = st.getMoreResults();
                }
                messages(c.getWarnings(), problems, out);
            } catch (SQLException e) {
                for (SQLException x = e; x != null; x = x.getNextException()) {
                    if (!corruption(x.getErrorCode())) {
                        throw x;
                    }
                    out.append(x.getMessage()).append('\n');
                    problems.add(new Problem("", x.getMessage()));
                }
            }
            ids.forEach((i, id) -> problems.set(i, new Problem(objects.computeIfAbsent(id, n -> objectName(c, n)),
                    problems.get(i).message())));
        }
        if (check == Check.IDENTITY) {
            identity(out.toString(), table(schema, table), problems);
        }
        return new CheckResult(sql, problems, out.toString());
    }

    /** Le righe di un controllo; {@code ids} lega un problema all'oggetto che il server indica col numero. */
    private static void read(ResultSet rs, Check check, List<Problem> problems, Map<Integer, Integer> ids, StringBuilder out)
            throws SQLException {
        ResultSetMetaData md = rs.getMetaData();
        Map<String, Integer> columns = new HashMap<>();
        for (int i = 1; i <= md.getColumnCount(); i++) {
            columns.put(md.getColumnLabel(i).toLowerCase(Locale.ROOT), i);
        }
        while (rs.next()) {
            StringBuilder line = new StringBuilder();
            for (int i = 1; i <= md.getColumnCount(); i++) {
                line.append(i == 1 ? "" : " | ").append(rs.getString(i));
            }
            out.append(line).append('\n');
            if (check == Check.CONSTRAINTS) {
                problems.add(new Problem(rs.getString(1), rs.getString(2) + ": " + rs.getString(3)));
            } else if (columns.containsKey("messagetext")) {
                problems.add(new Problem("", rs.getString(columns.get("messagetext"))));
                Integer column = columns.get("objectid");
                if (column == null) {
                    column = columns.get("id");
                }
                if (column != null && rs.getInt(column) > 0) {
                    ids.put(problems.size() - 1, rs.getInt(column));
                }
            }
        }
    }

    private static String objectName(Connection c, int id) {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT OBJECT_SCHEMA_NAME(" + id + ") + '.' + OBJECT_NAME(" + id + ")")) {
            return rs.next() && rs.getString(1) != null ? rs.getString(1) : String.valueOf(id);
        } catch (SQLException e) {
            // Con il catalogo rovinato il nome può non leggersi: resta il numero.
            return String.valueOf(id);
        }
    }

    private static void messages(SQLWarning warning, List<Problem> problems, StringBuilder out) {
        for (SQLWarning w = warning; w != null; w = w.getNextWarning()) {
            out.append(w.getMessage()).append('\n');
            if (corruption(w.getErrorCode())) {
                problems.add(new Problem("", w.getMessage()));
            }
        }
    }

    /** Un contatore rimasto sotto il massimo della colonna darà chiavi doppie. */
    static void identity(String output, String table, List<Problem> problems) {
        Matcher m = IDENTITY.matcher(output);
        if (m.find()) {
            try {
                if (new java.math.BigDecimal(m.group(1)).compareTo(new java.math.BigDecimal(m.group(2))) < 0) {
                    problems.add(new Problem(table, m.group()));
                }
            } catch (NumberFormatException e) {
                // Tabella vuota: il server scrive NULL, e non c'è niente da confrontare.
            }
        }
    }

    // ------------------------------------------------------------------ piano

    @Override
    public String planScript(MaintenancePlan plan) {
        var t = plan.thresholds();
        StringBuilder excluded = new StringBuilder();
        for (String pattern : plan.excluded()) {
            excluded.append(" AND s.name + N'.' + o.name NOT LIKE ").append(literal(pattern));
        }
        StringBuilder sql = new StringBuilder("SET QUOTED_IDENTIFIER ON;\nSET ANSI_NULLS ON;\nSET NOCOUNT ON;\n")
                .append("DECLARE @deadline datetime2 = ")
                .append(plan.minutes() == 0 ? "NULL" : "DATEADD(MINUTE, " + plan.minutes() + ", SYSDATETIME())")
                .append(";\nDECLARE @work TABLE (ord int IDENTITY(1, 1), step nvarchar(20), command nvarchar(max), ")
                .append("state nvarchar(10) DEFAULT N'left', error nvarchar(2048) NULL);\n");
        for (MaintenancePlan.Step step : plan.steps()) {
            String insert = "\nINSERT INTO @work (step, command)\n";
            switch (step) {
                // Un nome senza cartella finisce in quella dei backup del server.
                case BACKUP -> sql.append(insert)
                        .append("SELECT N'backup', N'BACKUP DATABASE ' + QUOTENAME(DB_NAME()) + N' TO DISK = N''' ")
                        .append("+ REPLACE(DB_NAME(), N'''', N'''''') + N'_' + REPLACE(REPLACE(REPLACE(CONVERT(")
                        .append("nvarchar(19), SYSDATETIME(), 126), N'-', N''), N':', N''), N'T', N'_') ")
                        .append("+ N'.bak'' WITH CHECKSUM';\n");
                case INDEXES -> sql.append(insert)
                        .append("SELECT N'indexes', CASE WHEN i.type = 0 THEN N'ALTER TABLE ' + QUOTENAME(s.name) + N'.' ")
                        .append("+ QUOTENAME(o.name) + N' REBUILD' ELSE N'ALTER INDEX ' + QUOTENAME(i.name) + N' ON ' ")
                        .append("+ QUOTENAME(s.name) + N'.' + QUOTENAME(o.name) + CASE WHEN ")
                        .append(columnstore("z.deleted")).append(" ELSE p.fragmentation END >= ")
                        .append(number(t.rebuildAt())).append(" THEN N' REBUILD' ELSE N' REORGANIZE' END END\n")
                        .append(indexQuery("LIMITED").substring(indexQuery("LIMITED").indexOf(" FROM sys.indexes")))
                        .append(" AND i.is_disabled = 0 AND ").append(columnstore("z.pages"))
                        .append(" ELSE p.pages END >= ").append(t.minPages())
                        .append(" AND COALESCE(u.user_seeks + u.user_scans + u.user_lookups, 0) >= ")
                        .append(t.minReads()).append(" AND ").append(columnstore("z.deleted"))
                        .append(" ELSE p.fragmentation END >= CASE WHEN i.type = 0 THEN ")
                        .append(number(t.rebuildAt())).append(" ELSE ")
                        .append(number(Math.min(t.reorganizeAt(), t.rebuildAt()))).append(" END").append(excluded)
                        .append("\nORDER BY s.name, o.name, i.index_id;\n");
                case STATISTICS -> sql.append(insert)
                        .append("SELECT N'statistics', N'UPDATE STATISTICS ' + QUOTENAME(s.name) + N'.' ")
                        .append("+ QUOTENAME(o.name) + N' ' + QUOTENAME(st.name)\n")
                        .append("FROM sys.stats st JOIN sys.objects o ON o.object_id = st.object_id AND o.type = 'U' ")
                        .append("AND o.is_ms_shipped = 0 JOIN sys.schemas s ON s.schema_id = o.schema_id\n")
                        .append("CROSS APPLY sys.dm_db_stats_properties(st.object_id, st.stats_id) p\n")
                        .append("WHERE p.modification_counter > 0 AND (p.modification_counter * 100 >= p.rows * ")
                        .append(plan.stalePercent()).append(" OR DATEDIFF(DAY, p.last_updated, SYSDATETIME()) >= ")
                        .append(plan.staleDays()).append(")").append(excluded)
                        .append("\nORDER BY s.name, o.name, st.name;\n");
                // CHECKDB guarda tutto il database: le esclusioni non lo riguardano.
                case CHECK -> sql.append(insert).append("VALUES (N'check', N'DBCC CHECKDB WITH NO_INFOMSGS');\n");
                case HISTORY -> sql.append(insert)
                        .append("SELECT N'history', N'EXEC msdb.dbo.' + v.name + N' @oldest_date = ''' ")
                        .append("+ CONVERT(nvarchar(19), DATEADD(DAY, -").append(plan.historyDays())
                        .append(", GETDATE()), 126) + N''''\n")
                        .append("FROM (VALUES (N'sp_delete_backuphistory'), (N'sp_purge_jobhistory')) v(name);\n");
            }
        }
        return sql.append("""

                DECLARE @ord int, @command nvarchar(max);
                WHILE 1 = 1
                BEGIN
                    SET @ord = NULL;
                    SELECT TOP (1) @ord = ord, @command = command FROM @work WHERE state = N'left' ORDER BY ord;
                    IF @ord IS NULL BREAK;
                    IF @deadline IS NOT NULL AND SYSDATETIME() >= @deadline BREAK;
                    BEGIN TRY
                        EXEC (@command);
                        UPDATE @work SET state = N'done' WHERE ord = @ord;
                    END TRY
                    BEGIN CATCH
                        UPDATE @work SET state = N'failed', error = ERROR_MESSAGE() WHERE ord = @ord;
                    END CATCH
                END
                SELECT step, state, command, error FROM @work ORDER BY ord;
                IF EXISTS (SELECT 1 FROM @work WHERE state = N'failed')
                    THROW 50000, 'Maintenance plan: some commands failed.', 1;
                """).toString();
    }

    private static String number(double value) {
        return java.math.BigDecimal.valueOf(value).toPlainString();
    }

    @Override
    public List<String> jobSql(String jobName, String database, String script) {
        return List.of("EXEC msdb.dbo.sp_add_job @job_name = " + literal(jobName) + ";",
                "EXEC msdb.dbo.sp_add_jobstep @job_name = " + literal(jobName) + ", @step_name = N'plan', "
                        + "@subsystem = N'TSQL', @database_name = " + literal(database) + ", @command = "
                        + literal(script) + ";",
                "EXEC msdb.dbo.sp_add_jobserver @job_name = " + literal(jobName) + ";");
    }
}
