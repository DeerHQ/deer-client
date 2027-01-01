package deer.client.history;

import deer.client.core.Explanation;
import deer.client.core.PrivateFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * La cronologia delle query eseguite, in {@code history.db}. Conserva il
 * testo delle query e l'esito, mai i dati restituiti. Il testo può contenere
 * dati e, se l'utente li scrive in un'istruzione, segreti: per questo il file
 * è leggibile solo dal proprietario e le voci vecchie si possono far scadere
 * con {@link #purgeOlderThan(int)}.
 */
public final class QueryHistory implements AutoCloseable {

    /** Una voce della cronologia. */
    public record Entry(long id, Instant executedAt, String connectionId, String connectionName, String sql,
            long durationMillis, boolean success, String message) {}

    /**
     * L'ultima esecuzione riuscita di un'istruzione, per la riga sopra
     * l'istruzione nell'editor.
     *
     * @param executedAt quando
     * @param durationMillis quanto è durata
     * @param rows le righe lette o modificate; -1 se non si sa
     */
    public record LastRun(Instant executedAt, long durationMillis, long rows) {}

    /** I file che SQLite tiene accanto al database: registro WAL, memoria condivisa e journal. */
    private static final List<String> SIDE_FILES = List.of("-wal", "-shm", "-journal");

    private final Connection connection;
    private final Path file;

    /**
     * Apre (o crea) la cronologia nella cartella dati. Il file e quelli che
     * SQLite gli tiene accanto sono leggibili solo dal proprietario
     * ({@code 0600} su POSIX, come i file JSON): {@code history.db} nasce già
     * così, prima che SQLite lo apra, e un file di una versione precedente
     * viene ristretto qui.
     */
    public QueryHistory(Path dataDir) throws SQLException {
        file = dataDir.resolve("history.db").toAbsolutePath();
        try {
            Files.createDirectories(dataDir);
            PrivateFiles.ensureFile(file);
        } catch (java.io.IOException e) {
            throw new HistoryException(Explanation.of(HistoryFault.CANNOT_CREATE, dataDir), e);
        }
        // Anche la storia è I/O: la guardia del thread JavaFX la vede, se accesa.
        connection = deer.client.core.perf.FxThreadGuard.wrap(DriverManager.getConnection("jdbc:sqlite:" + file));
        try (Statement st = connection.createStatement()) {
            st.execute("PRAGMA journal_mode = WAL");
            st.execute("""
                    CREATE TABLE IF NOT EXISTS history (
                      id INTEGER PRIMARY KEY AUTOINCREMENT,
                      executed_at INTEGER NOT NULL,
                      connection_id TEXT,
                      connection_name TEXT,
                      sql TEXT NOT NULL,
                      duration_ms INTEGER NOT NULL,
                      success INTEGER NOT NULL,
                      message TEXT
                    )""");
            st.execute("CREATE INDEX IF NOT EXISTS history_time ON history(executed_at DESC)");
            // Colonne aggiunte dopo: righe e impronta del testo, per l'ultima esecuzione di un'istruzione.
            java.util.Set<String> columns = new java.util.HashSet<>();
            try (ResultSet rs = st.executeQuery("PRAGMA table_info(history)")) {
                while (rs.next()) {
                    columns.add(rs.getString("name"));
                }
            }
            if (!columns.contains("rows_count")) {
                st.execute("ALTER TABLE history ADD COLUMN rows_count INTEGER");
            }
            if (!columns.contains("sql_hash")) {
                st.execute("ALTER TABLE history ADD COLUMN sql_hash TEXT");
            }
            st.execute("CREATE INDEX IF NOT EXISTS history_hash ON history(sql_hash, executed_at DESC)");
        }
        restrictSideFiles();
    }

    /**
     * SQLite crea i file accanto con i permessi del database, quindi già
     * ristretti; qui si correggono quelli rimasti da una versione precedente.
     */
    private void restrictSideFiles() throws SQLException {
        for (String suffix : SIDE_FILES) {
            try {
                PrivateFiles.restrictFile(file.resolveSibling(file.getFileName() + suffix));
            } catch (java.io.IOException e) {
                throw new HistoryException(Explanation.of(HistoryFault.CANNOT_PROTECT, file.getParent()), e);
            }
        }
    }

    /**
     * Cancella le voci più vecchie di {@code days} giorni e restituisce quante
     * erano. Con zero o meno non cancella nulla: la cronologia si tiene tutta.
     */
    public synchronized int purgeOlderThan(int days) throws SQLException {
        if (days <= 0) {
            return 0;
        }
        long limit = System.currentTimeMillis() - java.time.Duration.ofDays(days).toMillis();
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM history WHERE executed_at < ?")) {
            ps.setLong(1, limit);
            return ps.executeUpdate();
        }
    }

    /** Aggiunge una voce con una data scelta: serve alle prove della scadenza. */
    synchronized void addAt(Instant when, String sql) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("INSERT INTO history (executed_at, sql, "
                + "duration_ms, success) VALUES (?, ?, 0, 1)")) {
            ps.setLong(1, when.toEpochMilli());
            ps.setString(2, sql);
            ps.executeUpdate();
        }
    }

    public synchronized void add(String connectionId, String connectionName, String sql, long durationMillis,
            boolean success, String message) throws SQLException {
        add(connectionId, connectionName, sql, durationMillis, success, message, -1);
    }

    /**
     * Aggiunge un'esecuzione con le righe lette o modificate.
     *
     * @param rows le righe, -1 se non si sa
     */
    public synchronized void add(String connectionId, String connectionName, String sql, long durationMillis,
            boolean success, String message, long rows) throws SQLException {
        // Le password di CREATE USER, ALTER ROLE, IDENTIFIED BY… non arrivano su disco, nemmeno
        // nell'impronta né nel messaggio del server, che può ripetere l'istruzione.
        sql = SecretStatements.mask(sql);
        message = SecretStatements.mask(message);
        try (PreparedStatement ps = connection.prepareStatement("INSERT INTO history (executed_at, connection_id, "
                + "connection_name, sql, duration_ms, success, message, rows_count, sql_hash) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            ps.setLong(1, System.currentTimeMillis());
            ps.setString(2, connectionId);
            ps.setString(3, connectionName);
            ps.setString(4, sql);
            ps.setLong(5, durationMillis);
            ps.setInt(6, success ? 1 : 0);
            ps.setString(7, message == null ? null : message.substring(0, Math.min(message.length(), 2000)));
            ps.setLong(8, rows);
            ps.setString(9, hash(sql));
            ps.executeUpdate();
        }
    }

    /**
     * Rimette una voce esportata, con la sua data. Una voce uguale già presente non si ripete; le
     * password si mascherano come per le esecuzioni.
     */
    public synchronized void restore(Entry entry) throws SQLException {
        String sql = SecretStatements.mask(entry.sql());
        String message = SecretStatements.mask(entry.message());
        try (PreparedStatement same = connection.prepareStatement(
                "SELECT 1 FROM history WHERE executed_at = ? AND sql = ?")) {
            same.setLong(1, entry.executedAt().toEpochMilli());
            same.setString(2, sql);
            try (var found = same.executeQuery()) {
                if (found.next()) {
                    return;
                }
            }
        }
        try (PreparedStatement ps = connection.prepareStatement("INSERT INTO history (executed_at, connection_id, "
                + "connection_name, sql, duration_ms, success, message, rows_count, sql_hash) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, -1, ?)")) {
            ps.setLong(1, entry.executedAt().toEpochMilli());
            ps.setString(2, entry.connectionId());
            ps.setString(3, entry.connectionName());
            ps.setString(4, sql);
            ps.setLong(5, entry.durationMillis());
            ps.setInt(6, entry.success() ? 1 : 0);
            ps.setString(7, message);
            ps.setString(8, hash(sql));
            ps.executeUpdate();
        }
    }

    /**
     * L'impronta di un'istruzione: SHA-256 del testo con gli spazi ridotti a
     * uno e senza il punto e virgola finale, così la stessa istruzione scritta
     * su più righe ha la stessa impronta. Gli spazi nei valori e nei nomi tra
     * virgolette e l'a capo che chiude un commento di riga contano.
     *
     * @param sql il testo
     * @return l'impronta in esadecimale
     */
    public static String hash(String sql) {
        String normal = sql == null ? "" : normalize(sql.strip());
        while (normal.endsWith(";")) {
            normal = normal.substring(0, normal.length() - 1).stripTrailing();
        }
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(normal.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Riduce a uno gli spazi che non contano. Il motore non si conosce: dove il
     * significato del testo che segue è dubbio, lo si lascia com'è. Al più due
     * scritture della stessa istruzione risultano diverse, mai il contrario.
     */
    private static String normalize(String sql) {
        StringBuilder out = new StringBuilder(sql.length());
        int n = sql.length();
        int i = 0;
        while (i < n) {
            if (isSpace(sql.charAt(i))) {
                while (i < n && isSpace(sql.charAt(i))) {
                    i++;
                }
                if (!out.isEmpty() && out.charAt(out.length() - 1) != '\n') {
                    out.append(' ');
                }
                continue;
            }
            if (sql.startsWith("--", i) && (i + 2 == n || isSpace(sql.charAt(i + 2)))) {
                int end = i;
                while (end < n && sql.charAt(end) != '\n' && sql.charAt(end) != '\r') {
                    end++;
                }
                out.append(sql.substring(i, end).stripTrailing());
                if (end < n) {
                    out.append('\n');
                    end++;
                }
                i = end;
                continue;
            }
            int end = verbatimEnd(sql, i);
            out.append(sql, i, end);
            i = end;
        }
        return out.toString();
    }

    /**
     * Fin dove il testo si copia com'è a partire da {@code i}: un valore o un
     * nome tra virgolette, un commento a blocco, un solo carattere se non
     * comincia niente di tutto questo, o tutto il resto se è dubbio.
     */
    private static int verbatimEnd(String sql, int i) {
        int n = sql.length();
        char c = sql.charAt(i);
        // «#», «//» e «--» senza spazio sono commenti solo per alcuni motori.
        if (c == '#' || sql.startsWith("//", i) || sql.startsWith("--", i)) {
            return n;
        }
        if (sql.startsWith("/*", i)) {
            int close = sql.indexOf("*/", i + 2);
            int nested = sql.indexOf("/*", i + 2);
            return close < 0 || nested >= 0 && nested < close ? n : close + 2;
        }
        if (c == '\'' || c == '"' || c == '`' || c == '[') {
            // q'[...]' ha delimitatori suoi.
            if (c == '\'' && i > 0 && (sql.charAt(i - 1) == 'q' || sql.charAt(i - 1) == 'Q')) {
                return n;
            }
            int close = sql.indexOf(c == '[' ? ']' : c, i + 1);
            if (close < 0) {
                return n;
            }
            String inner = sql.substring(i + 1, close);
            // Con «\» non si sa dove finisce; tra parentesi quadre può esserci un array, non un nome,
            // e «]]» può essere una parentesi dentro il nome.
            boolean doubtful = c == '['
                    ? sql.startsWith("]]", close) || inner.contains("'") || inner.contains("\"") || inner.contains("`") || inner.contains("--")
                            || inner.contains("/*")
                    : inner.indexOf('\\') >= 0;
            return doubtful ? n : close + 1;
        }
        if (c == '$' && (i == 0 || !isWord(sql.charAt(i - 1)) && sql.charAt(i - 1) != '$')) {
            int j = i + 1;
            while (j < n && isWord(sql.charAt(j))) {
                j++;
            }
            if (j < n && sql.charAt(j) == '$' && (j == i + 1 || !Character.isDigit(sql.charAt(i + 1)))) {
                String tag = sql.substring(i, j + 1);
                int close = sql.indexOf(tag, j + 1);
                return close < 0 ? n : close + tag.length();
            }
        }
        return i + 1;
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c >= '\t' && c <= '\r';
    }

    private static boolean isWord(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /**
     * L'ultima esecuzione riuscita della stessa istruzione, per impronta.
     *
     * @param connectionId la connessione, o {@code null} per qualunque
     * @param sql il testo dell'istruzione
     * @return l'esecuzione, vuota se non c'è
     */
    public synchronized java.util.Optional<LastRun> lastRun(String connectionId, String sql) throws SQLException {
        String query = "SELECT executed_at, duration_ms, rows_count, sql FROM history WHERE sql_hash = ? "
                + "AND success = 1" + (connectionId == null ? "" : " AND connection_id = ?")
                + " ORDER BY executed_at DESC, id DESC";
        String hash = hash(sql);
        try (PreparedStatement ps = connection.prepareStatement(query)) {
            ps.setString(1, hash);
            if (connectionId != null) {
                ps.setString(2, connectionId);
            }
            try (ResultSet rs = ps.executeQuery()) {
                // Le voci di prima hanno un'impronta che non distingueva gli spazi: si ricontrolla il testo.
                do {
                    if (!rs.next()) {
                        return java.util.Optional.empty();
                    }
                } while (!hash.equals(hash(rs.getString(4))));
                long rows = rs.getLong(3);
                if (rs.wasNull()) {
                    rows = -1;
                }
                return java.util.Optional.of(new LastRun(Instant.ofEpochMilli(rs.getLong(1)), rs.getLong(2), rows));
            }
        }
    }

    /** Le voci più recenti; il filtro cerca nel testo della query, senza distinguere maiuscole. */
    public synchronized List<Entry> recent(int limit, String filter) throws SQLException {
        return recent(limit, filter, Integer.MAX_VALUE);
    }

    /**
     * Come {@link #recent(int, String)}, con al massimo {@code maxSql} caratteri di ogni query: un'istruzione può
     * averne milioni, e un elenco ne mostra l'inizio. Il testo intero lo dà {@link #sql(long)}.
     */
    public synchronized List<Entry> recent(int limit, String filter, int maxSql) throws SQLException {
        String wanted = filter == null ? "" : filter;
        if (wanted.codePoints().anyMatch(c -> c >= 128)) {
            return recentUnicode(limit, wanted, maxSql);
        }
        try (PreparedStatement ps = connection.prepareStatement(recentSql("substr(sql, 1, ?)") + " LIMIT ?")) {
            ps.setInt(1, maxSql);
            ps.setString(2, "%" + likeLiteral(wanted) + "%");
            ps.setInt(3, limit);
            List<Entry> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(entry(rs, rs.getString(5)));
                }
            }
            return out;
        }
    }

    /**
     * Il {@code LIKE} di SQLite ignora le maiuscole solo nelle lettere ASCII: qui trova i testi che
     * possono andare bene, con un carattere qualunque al posto di ogni altra lettera, e il confronto lo fa Java.
     */
    private List<Entry> recentUnicode(int limit, String filter, int maxSql) throws SQLException {
        StringBuilder like = new StringBuilder("%");
        filter.codePoints().forEach(c -> like.append(c < 128 ? likeLiteral(Character.toString(c)) : "_"));
        Pattern same = Pattern.compile(filter, Pattern.LITERAL | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        try (PreparedStatement ps = connection.prepareStatement(recentSql("sql"))) {
            ps.setString(1, like.append('%').toString());
            List<Entry> out = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (out.size() < limit && rs.next()) {
                    String sql = rs.getString(5);
                    if (same.matcher(sql).find()) {
                        out.add(entry(rs, sql.substring(0, Math.min(sql.length(), maxSql))));
                    }
                }
            }
            return out;
        }
    }

    private static String recentSql(String text) {
        return "SELECT id, executed_at, connection_id, connection_name, " + text + ", duration_ms, success, message "
                + "FROM history WHERE sql LIKE ? ESCAPE '\\' ORDER BY executed_at DESC, id DESC";
    }

    private static String likeLiteral(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static Entry entry(ResultSet rs, String sql) throws SQLException {
        return new Entry(rs.getLong(1), Instant.ofEpochMilli(rs.getLong(2)), rs.getString(3), rs.getString(4), sql,
                rs.getLong(6), rs.getInt(7) == 1, rs.getString(8));
    }

    /** Il testo intero di una voce, vuoto se non c'è più. */
    public synchronized java.util.Optional<String> sql(long id) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT sql FROM history WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? java.util.Optional.of(rs.getString(1)) : java.util.Optional.empty();
            }
        }
    }

    public synchronized void clear() throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.execute("DELETE FROM history");
        }
    }

    @Override
    public synchronized void close() throws SQLException {
        connection.close();
    }
}
