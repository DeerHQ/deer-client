package deer.client.analysis.growth;

import deer.client.core.Explanation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * La crescita delle tabelle nel tempo, in un file SQLite locale nella
 * cartella dati ({@code growth.db}): per ogni connessione che l'ha chiesto,
 * una fotografia al giorno di righe stimate e spazio di ogni tabella. I
 * dati non lasciano mai il computer.
 */
public final class GrowthStore implements AutoCloseable {
    /** Il nome del file. */
    public static final String FILE_NAME = "growth.db";

    /**
     * Un punto della serie di una tabella.
     *
     * @param at quando
     * @param rows righe stimate, -1 se non si sanno
     * @param bytes byte, -1 se non si sanno
     */
    public record Point(Instant at, long rows, long bytes) {}

    /**
     * Quanto è cresciuta una tabella in un periodo. Righe e byte si guardano da
     * soli: una fotografia senza la stima di una misura non nasconde l'altra,
     * né le fotografie che la stima ce l'hanno.
     *
     * @param schema lo schema
     * @param table la tabella
     * @param firstRows righe alla prima fotografia del periodo che le sa, -1 se nessuna
     * @param lastRows righe all'ultima che le sa, -1 se nessuna
     * @param firstBytes byte alla prima che li sa, -1 se nessuna
     * @param lastBytes byte all'ultima che li sa, -1 se nessuna
     */
    public record Growth(String schema, String table, long firstRows, long lastRows, long firstBytes,
            long lastBytes) {
        /** Vero se nel periodo si sa almeno una volta quante righe ha. */
        public boolean rowsKnown() {
            return lastRows >= 0;
        }

        /** Vero se nel periodo si sa almeno una volta quanto è grande. */
        public boolean bytesKnown() {
            return lastBytes >= 0;
        }

        /** Righe in più (o in meno); 0 se non si sanno. */
        public long rowDelta() {
            return lastRows - firstRows;
        }

        /** Crescita percentuale delle righe; NaN se all'inizio era vuota. */
        public double rowPercent() {
            return firstRows <= 0 ? Double.NaN : 100.0 * (lastRows - firstRows) / firstRows;
        }

        /** Il nome con lo schema, se c'è. */
        public String label() {
            return schema.isEmpty() ? table : schema + "." + table;
        }
    }

    private final Connection connection;
    private final ZoneId zone;

    /** Apre (o crea) il file nella cartella data. */
    public GrowthStore(Path dataDir, ZoneId zone) throws SQLException {
        this.zone = zone;
        try {
            Files.createDirectories(dataDir);
        } catch (java.io.IOException e) {
            throw new GrowthException(Explanation.of(GrowthProblem.NO_DATA_FOLDER, Explanation.detail(e)), e);
        }
        connection = deer.client.core.perf.FxThreadGuard.wrap(
                DriverManager.getConnection("jdbc:sqlite:" + dataDir.resolve(FILE_NAME)));
        try (Statement st = connection.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS snapshot (profile_id TEXT NOT NULL, day TEXT NOT NULL, "
                    + "taken_at INTEGER NOT NULL, schema_name TEXT NOT NULL, table_name TEXT NOT NULL, "
                    + "row_count INTEGER NOT NULL, bytes INTEGER NOT NULL)");
            st.execute("CREATE INDEX IF NOT EXISTS snapshot_table ON snapshot (profile_id, schema_name, table_name, "
                    + "taken_at)");
            st.execute("CREATE INDEX IF NOT EXISTS snapshot_day ON snapshot (profile_id, day)");
            st.execute("CREATE TABLE IF NOT EXISTS space (profile_id TEXT NOT NULL, day TEXT NOT NULL, "
                    + "taken_at INTEGER NOT NULL, container TEXT NOT NULL, used INTEGER NOT NULL, "
                    + "PRIMARY KEY (profile_id, container, day))");
        }
    }

    /** Vero se per la connessione c'è già una fotografia di quel giorno. */
    public synchronized boolean recordedOn(String profileId, LocalDate day) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT 1 FROM snapshot WHERE profile_id = ? AND day = ? LIMIT 1")) {
            ps.setString(1, profileId);
            ps.setString(2, day.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /**
     * Registra una fotografia, se quel giorno non ce n'è già una.
     *
     * @return vero se l'ha registrata
     */
    public synchronized boolean record(String profileId, Instant at, List<TableStat> stats) throws SQLException {
        LocalDate day = at.atZone(zone).toLocalDate();
        if (recordedOn(profileId, day)) {
            return false;
        }
        boolean auto = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try (PreparedStatement ps = connection.prepareStatement("INSERT INTO snapshot (profile_id, day, taken_at, "
                + "schema_name, table_name, row_count, bytes) VALUES (?, ?, ?, ?, ?, ?, ?)")) {
            for (TableStat s : stats) {
                ps.setString(1, profileId);
                ps.setString(2, day.toString());
                ps.setLong(3, at.toEpochMilli());
                ps.setString(4, s.schema());
                ps.setString(5, s.table());
                ps.setLong(6, s.rows());
                ps.setLong(7, s.bytes());
                ps.addBatch();
            }
            ps.executeBatch();
            connection.commit();
            return true;
        } catch (SQLException e) {
            connection.rollback();
            throw e;
        } finally {
            connection.setAutoCommit(auto);
        }
    }

    /** Registra lo spazio occupato di ogni contenitore, una volta al giorno. */
    public synchronized void recordSpace(String profileId, Instant at, Map<String, Long> used) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT OR IGNORE INTO space (profile_id, day, taken_at, container, used) VALUES (?, ?, ?, ?, ?)")) {
            for (Map.Entry<String, Long> e : used.entrySet()) {
                ps.setString(1, profileId);
                ps.setString(2, at.atZone(zone).toLocalDate().toString());
                ps.setLong(3, at.toEpochMilli());
                ps.setString(4, e.getKey());
                ps.setLong(5, e.getValue());
                ps.executeUpdate();
            }
        }
    }

    /** La storia di un contenitore, in ordine di tempo; le righe dei punti non si usano. */
    public synchronized List<Point> spaceSeries(String profileId, String container) throws SQLException {
        List<Point> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT taken_at, used FROM space WHERE profile_id = ? AND container = ? ORDER BY taken_at")) {
            ps.setString(1, profileId);
            ps.setString(2, container);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Point(Instant.ofEpochMilli(rs.getLong(1)), -1, rs.getLong(2)));
                }
            }
        }
        return out;
    }

    /** La serie di una tabella, in ordine di tempo. */
    public List<Point> series(String profileId, String schema, String table) throws SQLException {
        return series(profileId, schema, table, Instant.EPOCH);
    }

    /** La serie di una tabella da {@code since} in poi, in ordine di tempo. */
    public synchronized List<Point> series(String profileId, String schema, String table, Instant since)
            throws SQLException {
        List<Point> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT taken_at, row_count, bytes FROM snapshot "
                + "WHERE profile_id = ? AND schema_name = ? AND table_name = ? AND taken_at >= ? "
                + "ORDER BY taken_at")) {
            ps.setString(1, profileId);
            ps.setString(2, schema == null ? "" : schema);
            ps.setString(3, table);
            ps.setLong(4, since.toEpochMilli());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Point(Instant.ofEpochMilli(rs.getLong(1)), rs.getLong(2), rs.getLong(3)));
                }
            }
        }
        return out;
    }

    /** L'ultima fotografia della connessione: una riga per tabella. */
    public synchronized List<TableStat> latest(String profileId) throws SQLException {
        List<TableStat> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT schema_name, table_name, row_count, bytes "
                + "FROM snapshot WHERE profile_id = ? AND taken_at = (SELECT MAX(taken_at) FROM snapshot "
                + "WHERE profile_id = ?) ORDER BY row_count DESC, table_name")) {
            ps.setString(1, profileId);
            ps.setString(2, profileId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new TableStat(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getLong(4)));
                }
            }
        }
        return out;
    }

    /** Quante fotografie ci sono per la connessione. */
    public synchronized int snapshots(String profileId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT COUNT(DISTINCT taken_at) FROM snapshot WHERE profile_id = ?")) {
            ps.setString(1, profileId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    /**
     * Le tabelle cresciute di più nel periodo, in ordine di righe in più: solo
     * quelle di cui si sanno le righe.
     *
     * @param limit tabelle massime
     */
    public List<Growth> topGrowers(String profileId, Instant since, int limit) throws SQLException {
        return growth(profileId, since).stream().filter(Growth::rowsKnown).limit(limit).toList();
    }

    /**
     * Tutte le tabelle fotografate da {@code since} in poi, anche quelle di cui
     * non si sa niente: prima quelle con le righe, in ordine di righe in più,
     * poi quelle con la sola dimensione, in ordine di byte in più.
     */
    public synchronized List<Growth> growth(String profileId, Instant since) throws SQLException {
        // Per tabella: prime e ultime righe, primi e ultimi byte che si sanno.
        Map<List<String>, long[]> seen = new LinkedHashMap<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT schema_name, table_name, row_count, bytes "
                + "FROM snapshot WHERE profile_id = ? AND taken_at >= ? ORDER BY taken_at")) {
            ps.setString(1, profileId);
            ps.setLong(2, since.toEpochMilli());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long[] v = seen.computeIfAbsent(List.of(rs.getString(1), rs.getString(2)),
                            k -> new long[] {-1, -1, -1, -1});
                    known(v, 0, rs.getLong(3));
                    known(v, 2, rs.getLong(4));
                }
            }
        }
        List<Growth> out = new ArrayList<>();
        seen.forEach((name, v) -> out.add(new Growth(name.get(0), name.get(1), v[0], v[1], v[2], v[3])));
        out.sort(Comparator.comparing(Growth::rowsKnown).thenComparing(g -> g.rowsKnown() || g.bytesKnown())
                .thenComparingLong(Growth::rowDelta).thenComparingLong(g -> g.rowsKnown() ? 0
                        : g.lastBytes() - g.firstBytes()).reversed().thenComparing(Growth::label));
        return out;
    }

    private static void known(long[] v, int first, long value) {
        if (value >= 0) {
            v[first] = v[first] < 0 ? value : v[first];
            v[first + 1] = value;
        }
    }

    /** Cancella i dati di una connessione. */
    public synchronized int forget(String profileId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM space WHERE profile_id = ?")) {
            ps.setString(1, profileId);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM snapshot WHERE profile_id = ?")) {
            ps.setString(1, profileId);
            return ps.executeUpdate();
        }
    }

    @Override
    public synchronized void close() throws SQLException {
        connection.close();
    }
}
