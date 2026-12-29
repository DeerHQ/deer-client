package deer.client.simulation;

import deer.client.db.ColumnDef;
import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.TableInfo;
import deer.client.sql.StatementKind;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Il mondo simulato di una connessione: un database SQLite in memoria con le
 * tabelle che le query hanno nominato, create dallo schema vero e riempite
 * con le righe del modello. Le query ci girano davvero, così conteggi, join e
 * somme tornano tra una query e l'altra, e le modifiche restano. Ogni schema
 * del motore vero è un database collegato con lo stesso nome, così
 * {@code schema.tabella} si legge com'è scritto.
 *
 * <p>Non è sicuro tra thread: lo usa un thread solo, quello del motore.
 * Vive quanto la sessione dell'applicazione: non si scrive su disco.
 */
final class SimulatedWorld implements AutoCloseable {
    private static final Pattern SAFE_TYPE = Pattern.compile("[A-Za-z][A-Za-z0-9_ ]*(\\([0-9 ,]+\\))?");
    private static final Set<String> RESERVED_SCHEMAS = Set.of("main", "temp");

    private Connection connection;
    /** Le tabelle create dal modello, con il loro schema vero. */
    private final Map<TableKey, TableInfo> generated = new LinkedHashMap<>();
    /** Le tabelle che non si generano più: create dal modello o toccate dal DDL dell'utente. */
    private final Set<TableKey> known = new HashSet<>();
    private final Set<String> attached = new HashSet<>();
    /** Le tabelle generate di cui il catalogo ha dato la stima delle righe vere. */
    private final Map<TableKey, Stat> stats = new LinkedHashMap<>();

    /**
     * La scala di una tabella: il campione rappresenta {@code estimate} righe vere.
     *
     * @param catalogRows le righe lette dalle statistiche del catalogo quando la tabella è stata generata
     * @param estimate le righe vere stimate adesso, dopo le modifiche simulate
     */
    record Stat(long catalogRows, double estimate) {}

    SimulatedWorld() throws SQLException {
        open();
    }

    private void open() throws SQLException {
        connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        try (Statement st = connection.createStatement()) {
            st.execute("PRAGMA foreign_keys = ON");
        }
    }

    /** Vero se la tabella non va più generata. */
    synchronized boolean known(TableKey key) {
        return known.contains(key) || key.schema().isEmpty() && known.stream().anyMatch(k -> k.name().equals(
                key.name()));
    }

    /** Segna una tabella come del mondo: non si genera più. */
    synchronized void markKnown(TableKey key) {
        known.add(key);
    }

    /** Quante tabelle ha generato il modello. */
    synchronized int generatedCount() {
        return generated.size();
    }

    /** La tabella generata con questo schema e nome; senza schema, la prima con il nome. */
    synchronized Optional<TableKey> find(String schema, String name) {
        TableKey wanted = new TableKey(schema, name);
        if (generated.containsKey(wanted)) {
            return Optional.of(wanted);
        }
        if (schema == null || schema.isBlank()) {
            return generated.keySet().stream().filter(k -> k.name().equals(wanted.name())).findFirst();
        }
        return Optional.empty();
    }

    /** Crea le tabelle e inserisce le righe, tutto o niente. */
    synchronized void add(Map<String, RowsValidator.Table> tables) throws SQLException {
        connection.setAutoCommit(false);
        try {
            try (Statement st = connection.createStatement()) {
                st.execute("PRAGMA defer_foreign_keys = ON");
            }
            for (RowsValidator.Table t : tables.values()) {
                create(t.info(), tables);
            }
            for (RowsValidator.Table t : tables.values()) {
                insert(t);
            }
            connection.commit();
        } catch (SQLException | RuntimeException e) {
            connection.rollback();
            for (RowsValidator.Table t : tables.values()) {
                TableKey k = TableKey.of(t.info());
                generated.remove(k);
                known.remove(k);
                stats.remove(k);
            }
            throw e;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    /** Crea una tabella vuota, per un {@code DROP} o un {@code TRUNCATE} su una tabella mai letta. */
    synchronized void addEmpty(TableInfo info) throws SQLException {
        connection.setAutoCommit(true);
        create(info, Map.of());
    }

    private void create(TableInfo info, Map<String, RowsValidator.Table> batch) throws SQLException {
        TableKey key = TableKey.of(info);
        String schema = TableKey.schemaOf(info);
        String db = attach(schema);
        StringBuilder ddl = new StringBuilder("CREATE TABLE ").append(db == null ? "" : quote(db) + ".")
                .append(quote(info.table().name())).append(" (");
        List<String> parts = new ArrayList<>();
        for (ColumnDef c : info.columns()) {
            parts.add(quote(c.name()) + " " + sqliteType(c) + (c.nullable() ? "" : " NOT NULL"));
        }
        if (!info.primaryKey().isEmpty()) {
            parts.add("PRIMARY KEY (" + String.join(", ", info.primaryKey().stream().map(SimulatedWorld::quote)
                    .toList()) + ")");
        }
        for (List<String> columns : uniqueColumns(info)) {
            parts.add("UNIQUE (" + String.join(", ", columns.stream().map(SimulatedWorld::quote).toList()) + ")");
        }
        for (ForeignKeyDef fk : info.foreignKeys()) {
            if (sameDatabaseParent(fk, schema, batch)) {
                parts.add("FOREIGN KEY (" + String.join(", ", fk.columns().stream().map(SimulatedWorld::quote)
                        .toList()) + ") REFERENCES " + quote(fk.refTable()) + " (" + String.join(", ", fk
                                .refColumns().stream().map(SimulatedWorld::quote).toList()) + ")" + action(
                                        "DELETE", fk.onDelete()) + action("UPDATE", fk.onUpdate()));
            }
        }
        ddl.append(String.join(", ", parts)).append(")");
        try (Statement st = connection.createStatement()) {
            st.execute(ddl.toString());
        }
        generated.put(key, info);
        known.add(key);
    }

    /** Vero se la tabella riferita è nello stesso database del mondo: SQLite non lega tabelle di database diversi. */
    private boolean sameDatabaseParent(ForeignKeyDef fk, String schema, Map<String, RowsValidator.Table> batch) {
        String refSchema = fk.refSchema() == null || fk.refSchema().isBlank() ? schema : fk.refSchema();
        if (!refSchema.equalsIgnoreCase(schema)) {
            return false;
        }
        TableKey parent = new TableKey(refSchema, fk.refTable());
        TableInfo info = generated.get(parent);
        if (info == null) {
            info = batch.values().stream().map(RowsValidator.Table::info).filter(i -> TableKey.of(i).equals(parent))
                    .findFirst().orElse(null);
        }
        return info != null && uniqueIn(info, fk.refColumns());
    }

    /**
     * Vero se le colonne sono una chiave della tabella del mondo. Senza, SQLite rifiuterebbe ogni scrittura con
     * «foreign key mismatch»: il riferimento resta controllato solo sulle righe del modello.
     */
    private static boolean uniqueIn(TableInfo info, List<String> columns) {
        Set<String> wanted = lower(columns);
        return !wanted.isEmpty() && (lower(info.primaryKey()).equals(wanted)
                || uniqueColumns(info).stream().anyMatch(u -> lower(u).equals(wanted)));
    }

    /**
     * Le colonne degli indici unici che valgono per tutta la tabella. Un indice con una condizione o su
     * un'espressione resta fuori: il mondo non lo sa riprodurre, e senza sarebbe più severo del database vero.
     */
    private static List<List<String>> uniqueColumns(TableInfo info) {
        Set<String> names = lower(info.columns().stream().map(ColumnDef::name).toList());
        return info.indexes().stream().filter(IndexDef::uniqueEverywhere).map(IndexDef::columns)
                .filter(c -> !c.isEmpty() && names.containsAll(lower(c))).distinct().toList();
    }

    private static Set<String> lower(List<String> names) {
        return names.stream().map(n -> n.toLowerCase(Locale.ROOT)).collect(java.util.stream.Collectors.toSet());
    }

    private static String action(String on, String rule) {
        String r = rule == null ? "" : rule.toUpperCase(Locale.ROOT).strip();
        return switch (r) {
            case "CASCADE", "SET NULL", "SET DEFAULT", "RESTRICT" -> " ON " + on + " " + r;
            default -> "";
        };
    }

    private void insert(RowsValidator.Table t) throws SQLException {
        String db = dbName(TableKey.schemaOf(t.info()));
        List<String> cols = t.info().columns().stream().map(c -> quote(c.name())).toList();
        String sql = "INSERT INTO " + (db == null ? "" : quote(db) + ".") + quote(t.info().table().name()) + " ("
                + String.join(", ", cols) + ") VALUES (" + String.join(", ", cols.stream().map(c -> "?").toList())
                + ")";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            for (List<Object> row : t.rows()) {
                for (int i = 0; i < row.size(); i++) {
                    Object v = row.get(i);
                    ps.setObject(i + 1, v instanceof Boolean b ? (b ? 1 : 0) : v);
                }
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /** Il database collegato per lo schema, creato se serve; {@code null} per il database principale. */
    private String attach(String schema) throws SQLException {
        String db = dbName(schema);
        if (db != null && attached.add(db.toLowerCase(Locale.ROOT))) {
            try (Statement st = connection.createStatement()) {
                st.execute("ATTACH DATABASE ':memory:' AS " + quote(db));
            }
        }
        return db;
    }

    private static String dbName(String schema) {
        return schema == null || schema.isBlank() || RESERVED_SCHEMAS.contains(schema.toLowerCase(Locale.ROOT))
                ? null : schema;
    }

    /** Il tipo dichiarato in SQLite: quello vero se si può scrivere così, altrimenti uno della stessa famiglia. */
    static String sqliteType(ColumnDef c) {
        if (SAFE_TYPE.matcher(c.typeName()).matches()) {
            return c.typeName();
        }
        return switch (c.jdbcType()) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.BIT, Types.BOOLEAN -> "INTEGER";
            case Types.REAL, Types.FLOAT, Types.DOUBLE, Types.NUMERIC, Types.DECIMAL -> "REAL";
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB -> "BLOB";
            default -> "TEXT";
        };
    }

    static String quote(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    /** I tipi e le tuple delle colonne, se la tabella è nel mondo. */
    synchronized Optional<RowsValidator.KeySet> keys(String schema, String table, List<String> columns) {
        Optional<TableKey> key = find(schema, table);
        if (key.isEmpty()) {
            return Optional.empty();
        }
        try {
            WorldRows rows = rows(key.get(), columns, Integer.MAX_VALUE);
            TableInfo info = generated.get(key.get());
            return Optional.of(RowsValidator.keySet(info, project(info, columns, rows.rows()), columns));
        } catch (SQLException e) {
            // La tabella è stata cambiata o tolta dall'utente: le sue chiavi non si controllano.
            return Optional.empty();
        }
    }

    /** Righe con i valori al posto delle colonne della tabella, per riusare {@link RowsValidator#keySet}. */
    private static List<List<Object>> project(TableInfo info, List<String> columns, List<List<Object>> rows) {
        List<List<Object>> out = new ArrayList<>(rows.size());
        for (List<Object> r : rows) {
            List<Object> full = new ArrayList<>();
            for (ColumnDef c : info.columns()) {
                int i = -1;
                for (int j = 0; j < columns.size(); j++) {
                    if (columns.get(j).equalsIgnoreCase(c.name())) {
                        i = j;
                    }
                }
                full.add(i < 0 ? null : r.get(i));
            }
            out.add(full);
        }
        return out;
    }

    /** Le righe di una tabella del mondo. */
    record WorldRows(List<String> columns, List<List<Object>> rows) {}

    /**
     * Le righe di una tabella del mondo, con alcune colonne o tutte.
     *
     * @param columns le colonne; vuote per tutte
     */
    synchronized WorldRows rows(TableKey key, List<String> columns, int limit) throws SQLException {
        TableInfo info = generated.get(key);
        String db = dbName(TableKey.schemaOf(info));
        String select = columns.isEmpty() ? "*" : String.join(", ", columns.stream().map(SimulatedWorld::quote)
                .toList());
        try (Statement st = connection.createStatement()) {
            st.setMaxRows(limit == Integer.MAX_VALUE ? 0 : limit);
            try (ResultSet rs = st.executeQuery("SELECT " + select + " FROM " + (db == null ? "" : quote(db) + ".")
                    + quote(info.table().name()))) {
                ResultSetMetaData md = rs.getMetaData();
                List<String> names = new ArrayList<>();
                for (int i = 1; i <= md.getColumnCount(); i++) {
                    names.add(md.getColumnLabel(i));
                }
                List<List<Object>> rows = new ArrayList<>();
                while (rs.next() && rows.size() < limit) {
                    List<Object> row = new ArrayList<>();
                    for (int i = 1; i <= names.size(); i++) {
                        row.add(rs.getObject(i));
                    }
                    rows.add(row);
                }
                return new WorldRows(names, rows);
            }
        }
    }

    /**
     * Esegue un'istruzione nel mondo.
     *
     * @param maxRows le righe massime lette di un risultato
     */
    synchronized ExecutionResult execute(String sql, StatementKind kind, int maxRows, List<String> warnings)
            throws SQLException {
        connection.setAutoCommit(true);
        long start = System.nanoTime();
        try (Statement st = connection.createStatement()) {
            if (st.execute(sql)) {
                try (ResultSet rs = st.getResultSet()) {
                    ResultSetMetaData md = rs.getMetaData();
                    List<ColumnInfo> columns = new ArrayList<>();
                    for (int i = 1; i <= md.getColumnCount(); i++) {
                        String type = md.getColumnTypeName(i);
                        columns.add(new ColumnInfo(md.getColumnLabel(i), type == null ? "" : type, md
                                .getColumnType(i)));
                    }
                    List<List<Object>> rows = new ArrayList<>();
                    boolean more = false;
                    while (rs.next()) {
                        if (rows.size() >= maxRows) {
                            more = true;
                            break;
                        }
                        List<Object> row = new ArrayList<>(columns.size());
                        for (int i = 1; i <= columns.size(); i++) {
                            row.add(rs.getObject(i));
                        }
                        rows.add(java.util.Collections.unmodifiableList(row));
                    }
                    return new ExecutionResult.Rows(sql, kind, Duration.ofNanos(System.nanoTime() - start),
                            warnings, columns, rows, more);
                }
            }
            // SQLite ripete dopo un DDL il conteggio della modifica precedente: per DDL nessun numero.
            long count = ddl(sql) ? -1 : st.getUpdateCount();
            // Le grammatiche elencano le sorgenti di CREATE TABLE AS SELECT, non la destinazione.
            // Dopo un DDL riuscito è il catalogo locale a sapere quali tabelle sono nate.
            if (kind == StatementKind.DDL) {
                try (ResultSet tables = st.executeQuery("PRAGMA table_list")) {
                    while (tables.next()) {
                        known.add(new TableKey(tables.getString("schema"), tables.getString("name")));
                    }
                }
            }
            return new ExecutionResult.Update(sql, kind, Duration.ofNanos(System.nanoTime() - start), warnings,
                    count);
        }
    }

    private static boolean ddl(String sql) {
        String s = sql.stripLeading().toUpperCase(java.util.Locale.ROOT);
        return s.startsWith("CREATE") || s.startsWith("DROP") || s.startsWith("ALTER");
    }

    /**
     * Dà a una tabella generata la stima delle righe vere. Senza righe nel
     * campione, o con una stima che non è maggiore di zero, non c'è scala.
     */
    synchronized void estimate(TableKey key, long catalogRows) {
        if (catalogRows <= 0 || !generated.containsKey(key)) {
            return;
        }
        try {
            if (sampleRows(key) > 0) {
                stats.put(key, new Stat(catalogRows, catalogRows));
            }
        } catch (SQLException e) {
            // La tabella non si legge: resta senza scala.
        }
    }

    /** La scala di una tabella, se il catalogo ha dato la stima. */
    synchronized Optional<Stat> stat(TableKey key) {
        return Optional.ofNullable(stats.get(key));
    }

    /** Vero se la tabella è stata generata dal modello. */
    synchronized boolean generated(TableKey key) {
        return generated.containsKey(key);
    }

    /** Le righe del campione di una tabella generata. */
    synchronized long sampleRows(TableKey key) throws SQLException {
        TableInfo info = generated.get(key);
        String db = dbName(TableKey.schemaOf(info));
        try (Statement st = connection.createStatement();
                ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + (db == null ? "" : quote(db) + ".")
                        + quote(info.table().name()))) {
            return rs.next() ? rs.getLong(1) : 0;
        }
    }

    /**
     * Quante righe vere vale una riga del campione: stima diviso righe del
     * campione. Vuoto senza stima; 1 se il campione è vuoto.
     */
    synchronized java.util.OptionalDouble factor(TableKey key) {
        Stat s = stats.get(key);
        if (s == null) {
            return java.util.OptionalDouble.empty();
        }
        try {
            long n = sampleRows(key);
            return java.util.OptionalDouble.of(n <= 0 ? 1 : s.estimate() / n);
        } catch (SQLException e) {
            stats.remove(key);
            return java.util.OptionalDouble.empty();
        }
    }

    /**
     * Le righe del campione delle tabelle con una stima, prima di una
     * modifica: servono a {@link #follow}. Una tabella che non si legge più
     * (tolta o rinominata dall'utente) perde la stima.
     */
    synchronized Map<TableKey, Long> sampleCounts() {
        Map<TableKey, Long> out = new LinkedHashMap<>();
        for (TableKey key : List.copyOf(stats.keySet())) {
            try {
                out.put(key, sampleRows(key));
            } catch (SQLException e) {
                stats.remove(key);
            }
        }
        return out;
    }

    /**
     * Dopo una modifica, la stima di ogni tabella segue il campione. Le
     * righe tolte tolgono la stessa parte della stima (anche quelle tolte a
     * cascata in un'altra tabella): tolto un quarto del campione, resta tre
     * quarti della stima. Le righe aggiunte contano una per una: chi scrive
     * un {@code INSERT} di una riga ne aggiunge una anche al database vero.
     *
     * @param before le righe del campione prima della modifica, da {@link #sampleCounts}
     */
    synchronized void follow(Map<TableKey, Long> before) {
        for (Map.Entry<TableKey, Long> e : before.entrySet()) {
            Stat s = stats.get(e.getKey());
            if (s == null) {
                continue;
            }
            long was = e.getValue();
            long now;
            try {
                now = sampleRows(e.getKey());
            } catch (SQLException x) {
                stats.remove(e.getKey());
                continue;
            }
            if (now < was) {
                stats.put(e.getKey(), new Stat(s.catalogRows(), s.estimate() * now / was));
            } else if (now > was) {
                stats.put(e.getKey(), new Stat(s.catalogRows(), s.estimate() + (now - was)));
            }
        }
    }

    /** Svuota il mondo: le tabelle si generano di nuovo alla prossima query. */
    synchronized void reset() throws SQLException {
        close();
        stats.clear();
        generated.clear();
        known.clear();
        attached.clear();
        open();
    }

    @Override
    public synchronized void close() throws SQLException {
        if (connection != null) {
            connection.close();
            connection = null;
        }
    }
}
