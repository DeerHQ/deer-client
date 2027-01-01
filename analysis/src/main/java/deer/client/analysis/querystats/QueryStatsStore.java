package deer.client.analysis.querystats;

import deer.client.analysis.querystats.QueryTimeline.Counter;
import deer.client.analysis.querystats.QueryTimeline.Snapshot;
import deer.client.sql.SqlFlavor;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Le fotografie dei contatori delle query, in un file SQLite locale ({@code querystats.db}). I testi entrano solo
 * senza i valori ({@link LiteralMasker}).
 */
public final class QueryStatsStore implements AutoCloseable {
    public static final String FILE_NAME = "querystats.db";

    /** Una riga letta dal server, col testo com'è. */
    public record Read(String key, String sql, long calls, double totalMillis, long rows, String schema,
            String plan) {}

    private final Connection connection;

    public QueryStatsStore(Path dataDir) throws SQLException {
        try {
            Files.createDirectories(dataDir);
        } catch (IOException e) {
            throw new SQLException(e.getMessage(), e);
        }
        connection = deer.client.core.perf.FxThreadGuard.wrap(
                DriverManager.getConnection("jdbc:sqlite:" + dataDir.resolve(FILE_NAME)));
        try (Statement st = connection.createStatement()) {
            // Ciò che si cancella lascia davvero il file.
            st.execute("PRAGMA auto_vacuum = FULL");
            st.execute("PRAGMA secure_delete = ON");
            st.execute("CREATE TABLE IF NOT EXISTS query (profile_id TEXT NOT NULL, hash TEXT NOT NULL, "
                    + "sql TEXT NOT NULL, PRIMARY KEY (profile_id, hash))");
            st.execute("CREATE TABLE IF NOT EXISTS snapshot (id INTEGER PRIMARY KEY, profile_id TEXT NOT NULL, "
                    + "taken_at INTEGER NOT NULL, server_start INTEGER NOT NULL, truncated INTEGER NOT NULL)");
            st.execute("CREATE TABLE IF NOT EXISTS counter (snapshot_id INTEGER NOT NULL, server_key TEXT NOT NULL, "
                    + "plan TEXT NOT NULL, hash TEXT NOT NULL, calls INTEGER NOT NULL, millis REAL NOT NULL, "
                    + "row_count INTEGER NOT NULL)");
            st.execute("CREATE INDEX IF NOT EXISTS counter_snapshot ON counter (snapshot_id)");
            st.execute("CREATE INDEX IF NOT EXISTS snapshot_time ON snapshot (profile_id, taken_at)");
        }
    }

    /** L'identità di una query: il testo senza valori e lo schema. */
    public static String hash(String schema, String masked) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((schema + "\n" + masked).getBytes(StandardCharsets.UTF_8)), 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Registra una fotografia. */
    public synchronized void record(String profileId, Instant at, long serverStart, boolean truncated,
            List<Read> rows, SqlFlavor flavor) throws SQLException {
        Map<String, String> texts = new LinkedHashMap<>();
        Map<List<String>, Counter> counters = new LinkedHashMap<>();
        for (Read r : rows) {
            String masked = LiteralMasker.mask(r.sql(), flavor);
            String hash = hash(r.schema(), masked);
            texts.put(hash, masked);
            // Più cursori della stessa query e dello stesso piano si sommano.
            counters.merge(List.of(r.key() + "/" + hash, r.plan()),
                    new Counter(r.key() + "/" + hash, r.plan(), hash, r.calls(), r.totalMillis(), r.rows()),
                    (a, b) -> new Counter(a.key(), a.plan(), a.query(), a.calls() + b.calls(),
                            a.totalMillis() + b.totalMillis(), a.rows() + b.rows()));
        }
        connection.setAutoCommit(false);
        try {
            long id;
            try (PreparedStatement ps = connection.prepareStatement("INSERT INTO snapshot (profile_id, taken_at, "
                    + "server_start, truncated) VALUES (?, ?, ?, ?) RETURNING id")) {
                ps.setString(1, profileId);
                ps.setLong(2, at.toEpochMilli());
                ps.setLong(3, serverStart);
                ps.setInt(4, truncated ? 1 : 0);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    id = rs.getLong(1);
                }
            }
            try (PreparedStatement ps = connection.prepareStatement(
                    "INSERT OR IGNORE INTO query (profile_id, hash, sql) VALUES (?, ?, ?)")) {
                for (var e : texts.entrySet()) {
                    ps.setString(1, profileId);
                    ps.setString(2, e.getKey());
                    ps.setString(3, e.getValue());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            try (PreparedStatement ps = connection.prepareStatement("INSERT INTO counter VALUES (?, ?, ?, ?, ?, ?, ?)")) {
                for (Counter c : counters.values()) {
                    ps.setLong(1, id);
                    ps.setString(2, c.key());
                    ps.setString(3, c.plan());
                    ps.setString(4, c.query());
                    ps.setLong(5, c.calls());
                    ps.setDouble(6, c.totalMillis());
                    ps.setLong(7, c.rows());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            connection.commit();
        } catch (SQLException e) {
            connection.rollback();
            throw e;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    /** Toglie ciò che supera la durata o lo spazio massimi, dalle fotografie più vecchie. */
    public synchronized void prune(Instant now, int days, long maxBytes) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM snapshot WHERE taken_at < ?")) {
            ps.setLong(1, now.minus(Duration.ofDays(days)).toEpochMilli());
            ps.executeUpdate();
        }
        clean();
        while (size() > maxBytes && number("SELECT COUNT(*) FROM snapshot") > 0) {
            try (Statement st = connection.createStatement()) {
                st.executeUpdate("DELETE FROM snapshot WHERE id IN (SELECT id FROM snapshot ORDER BY taken_at "
                        + "LIMIT (SELECT MAX(1, COUNT(*) / 10) FROM snapshot))");
            }
            clean();
        }
    }

    private void clean() throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.executeUpdate("DELETE FROM counter WHERE snapshot_id NOT IN (SELECT id FROM snapshot)");
            st.executeUpdate("DELETE FROM query WHERE NOT EXISTS (SELECT 1 FROM counter c JOIN snapshot s "
                    + "ON s.id = c.snapshot_id WHERE s.profile_id = query.profile_id AND c.hash = query.hash)");
        }
    }

    /** Lo spazio occupato dal file. */
    public synchronized long size() throws SQLException {
        return number("PRAGMA page_count") * number("PRAGMA page_size");
    }

    private long number(String sql) throws SQLException {
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : 0;
        }
    }

    /** Quando è stata fatta l'ultima fotografia della connessione. */
    public synchronized java.util.Optional<Instant> last(String profileId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT MAX(taken_at) FROM snapshot WHERE profile_id = ?")) {
            ps.setString(1, profileId);
            try (ResultSet rs = ps.executeQuery()) {
                long at = rs.next() ? rs.getLong(1) : 0;
                return at == 0 ? java.util.Optional.empty() : java.util.Optional.of(Instant.ofEpochMilli(at));
            }
        }
    }

    /** Le fotografie fra due istanti, in ordine di tempo. */
    public synchronized List<Snapshot> snapshots(String profileId, Instant from, Instant to) throws SQLException {
        Map<Long, Snapshot> out = new LinkedHashMap<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT s.id, s.taken_at, s.server_start, "
                + "s.truncated, c.server_key, c.plan, c.hash, c.calls, c.millis, c.row_count FROM snapshot s "
                + "LEFT JOIN counter c ON c.snapshot_id = s.id WHERE s.profile_id = ? AND s.taken_at BETWEEN ? "
                + "AND ? ORDER BY s.taken_at, s.id")) {
            ps.setString(1, profileId);
            ps.setLong(2, from.toEpochMilli());
            ps.setLong(3, to.toEpochMilli());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long id = rs.getLong(1);
                    Snapshot s = out.get(id);
                    if (s == null) {
                        s = new Snapshot(Instant.ofEpochMilli(rs.getLong(2)), rs.getLong(3), rs.getInt(4) != 0,
                                new ArrayList<>());
                        out.put(id, s);
                    }
                    if (rs.getString(5) != null) {
                        s.counters().add(new Counter(rs.getString(5), rs.getString(6), rs.getString(7),
                                rs.getLong(8), rs.getDouble(9), rs.getLong(10)));
                    }
                }
            }
        }
        return new ArrayList<>(out.values());
    }

    /** I testi salvati della connessione, per identità. */
    public synchronized Map<String, String> texts(String profileId) throws SQLException {
        Map<String, String> out = new LinkedHashMap<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT hash, sql FROM query WHERE profile_id = ?")) {
            ps.setString(1, profileId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.put(rs.getString(1), rs.getString(2));
                }
            }
        }
        return out;
    }

    /** Cancella tutto, di tutte le connessioni. */
    public synchronized void deleteAll() throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.executeUpdate("DELETE FROM counter");
            st.executeUpdate("DELETE FROM snapshot");
            st.executeUpdate("DELETE FROM query");
            st.execute("VACUUM");
        }
    }

    @Override
    public synchronized void close() throws SQLException {
        connection.close();
    }
}
