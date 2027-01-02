package deer.client.driver.sqlserver;

import deer.client.core.Explanation;
import deer.client.db.admin.FileStore;
import deer.client.db.admin.ToolText;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/** I file di una FileTable, letti e scritti con T-SQL. */
final class SqlServerFileStore implements FileStore {
    private final SqlServerPlugin plugin;

    SqlServerFileStore(SqlServerPlugin plugin) {
        this.plugin = plugin;
    }

    private String table(String schema, String table) {
        return plugin.quoteIdentifier(schema) + "." + plugin.quoteIdentifier(table);
    }

    @Override
    public Optional<Explanation> unavailable(Connection connection) throws SQLException {
        try (Statement s = connection.createStatement();
                ResultSet rs = s.executeQuery("SELECT CAST(SERVERPROPERTY('FilestreamEffectiveLevel') AS int), "
                        + "CAST(SERVERPROPERTY('EngineEdition') AS int), @@VERSION")) {
            rs.next();
            if (rs.getString(3).contains("Linux")) {
                return Optional.of(ToolText.FT_OFF_LINUX.text());
            }
            return rs.getInt(1) == 0 ? Optional.of(ToolText.FT_OFF_LEVEL.text()) : Optional.empty();
        }
    }

    @Override
    public List<Entry> list(Connection connection, String schema, String table) throws SQLException {
        String sql = "SELECT CAST(stream_id AS char(36)), file_stream.GetFileNamespacePath(), is_directory, "
                + "cached_file_size, creation_time, last_write_time FROM " + table(schema, table) + " ORDER BY 2";
        List<Entry> out = new ArrayList<>();
        try (Statement s = connection.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                out.add(new Entry(rs.getString(1), rs.getString(2), rs.getBoolean(3), rs.getLong(4),
                        rs.getString(5), rs.getString(6)));
            }
        }
        return out;
    }

    @Override
    public void upload(Connection connection, String schema, String table, Entry folder, Entry replace,
            String name, InputStream data, long length, Consumer<Statement> running) throws SQLException {
        String part = "CONVERT(varchar(20), CONVERT(bigint, SUBSTRING(CONVERT(binary(16), NEWID()), %d, %d)))";
        String child = part.formatted(1, 6) + " + '.' + " + part.formatted(7, 6) + " + '.' + "
                + part.formatted(13, 4) + " + '/'";
        String sql = replace != null ? "UPDATE " + table(schema, table) + " SET file_stream = ? WHERE stream_id = ?"
                : folder == null ? "INSERT INTO " + table(schema, table) + " (file_stream, name) VALUES (?, ?)"
                        : "INSERT INTO " + table(schema, table) + " (file_stream, name, path_locator) "
                                + "SELECT ?, ?, CAST(path_locator.ToString() + " + child + " AS hierarchyid) FROM "
                                + table(schema, table) + " WHERE stream_id = ?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            running.accept(ps);
            ps.setBinaryStream(1, data, length);
            ps.setString(2, replace != null ? replace.id() : name);
            if (replace == null && folder != null) {
                ps.setString(3, folder.id());
            }
            ps.executeUpdate();
        }
    }

    @Override
    public void download(Connection connection, String schema, String table, Entry file, OutputStream out,
            Consumer<Statement> running) throws SQLException, IOException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT file_stream FROM " + table(schema, table)
                + " WHERE stream_id = ?")) {
            running.accept(ps);
            ps.setString(1, file.id());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new IOException(file.path());
                }
                try (InputStream in = rs.getBinaryStream(1)) {
                    if (in != null) {
                        in.transferTo(out);
                    }
                }
            }
        }
    }

    @Override
    public void delete(Connection connection, String schema, String table, Entry entry) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM " + table(schema, table)
                + " WHERE stream_id = ?")) {
            ps.setString(1, entry.id());
            ps.executeUpdate();
        }
    }

    @Override
    public int openHandles(Connection connection, String schema, String table) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT COUNT(*) FROM "
                + "sys.dm_filestream_non_transacted_handles WHERE database_id = DB_ID() "
                + "AND object_id = OBJECT_ID(?)")) {
            ps.setString(1, table(schema, table));
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }
}
