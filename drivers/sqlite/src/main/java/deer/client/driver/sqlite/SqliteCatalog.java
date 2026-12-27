package deer.client.driver.sqlite;

import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Colonne, chiavi primarie e chiavi esterne di tutte le tabelle di un file
 * SQLite con tre query, una per parte, sulle funzioni tabellari
 * {@code pragma_table_xinfo} e {@code pragma_foreign_key_list}.
 *
 * <p>Il driver xerial, una tabella alla volta, impiega circa 3 ms per tabella
 * (5.000 tabelle: 15 secondi). Qui il costo è quello delle query.
 * Il risultato è quello del driver: stessi tipi JDBC, dimensioni, cifre
 * decimali, autoincremento e nomi dei vincoli (le regole sono copiate da
 * {@code JDBC3DatabaseMetaData} di sqlite-jdbc 3.55). Tre differenze volute:
 * la chiave primaria viene dal campo {@code pk} di SQLite, non da
 * un'espressione regolare sul {@code CREATE TABLE}, le colonne di due chiavi
 * esterne senza nome verso la stessa tabella non si mescolano, e una chiave
 * composta {@code REFERENCES t} senza colonne le ha tutte, non la prima ripetuta.
 * {@code SqliteSchemaModelTest} confronta le due letture.
 */
final class SqliteCatalog {
    private static final Pattern TYPE_INTEGER = Pattern.compile("INT|BOOL");
    private static final Pattern TYPE_VARCHAR = Pattern.compile("CHAR|CLOB|TEXT|BLOB");
    private static final Pattern TYPE_FLOAT = Pattern.compile("REAL|FLOA|DOUB|DEC|NUM");
    /** Il nome di un vincolo {@code CONSTRAINT x FOREIGN KEY}, come lo cerca il driver. */
    private static final Pattern FK_NAMED = Pattern.compile(
            "CONSTRAINT\\s*\"?([A-Za-z_][A-Za-z\\d_]*)?\"?\\s*FOREIGN\\s+KEY\\s*\\((.*?)\\)",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Set<String> RULES = Set.of("NO ACTION", "CASCADE", "RESTRICT", "SET NULL", "SET DEFAULT");

    final Map<String, List<ColumnDef>> columns = new LinkedHashMap<>();
    final Map<String, List<String>> primaryKeys = new LinkedHashMap<>();
    final Map<String, List<ForeignKeyDef>> foreignKeys = new LinkedHashMap<>();

    private SqliteCatalog() {}

    /** Legge le tre parti per le tabelle date, e le colonne delle viste; le altre (quelle di sistema) si ignorano. */
    static SqliteCatalog read(Connection connection, List<MetaNode> objects, String schema) throws SQLException {
        SqliteCatalog c = new SqliteCatalog();
        Map<String, String> wanted = new HashMap<>();
        List<String> views = new ArrayList<>();
        for (MetaNode t : objects) {
            if (t.kind() == MetaKind.TABLE) {
                wanted.put(t.name(), t.name());
            } else {
                views.add(t.name());
            }
        }
        Map<String, String> ddl = new HashMap<>();
        Map<String, TreeMap<Integer, String>> pk = new HashMap<>();
        try (Statement st = connection.createStatement()) {
            try (var rs = st.executeQuery("SELECT m.name, m.sql, x.cid, x.name, x.type, x.\"notnull\", x.dflt_value,"
                    + " x.pk, x.hidden FROM sqlite_schema m JOIN pragma_table_xinfo(m.name) x"
                    + " WHERE m.type = 'table' ORDER BY m.name, x.cid")) {
                while (rs.next()) {
                    String table = wanted.get(rs.getString(1));
                    if (table == null) {
                        continue;
                    }
                    String sql = rs.getString(2);
                    ddl.putIfAbsent(table, sql);
                    String name = rs.getString(4);
                    int pkSeq = rs.getInt(8);
                    if (pkSeq > 0) {
                        pk.computeIfAbsent(table, k -> new TreeMap<>()).put(pkSeq, name);
                    }
                    boolean autoTable = sql != null && sql.toLowerCase(Locale.ROOT).contains("autoincrement");
                    c.columns.computeIfAbsent(table, k -> new ArrayList<>()).add(column(name, rs.getString(5),
                            rs.getString(6), rs.getString(7), pkSeq > 0 && autoTable, rs.getInt(3) + 1,
                            rs.getInt(9) > 1));
                }
            }
            pk.forEach((t, m) -> c.primaryKeys.put(t, List.copyOf(m.values())));
            readForeignKeys(st, wanted, ddl, c, schema);
        }
        readViews(connection, views, c);
        return c;
    }

    /**
     * Le colonne delle viste, una vista alla volta: per saperle SQLite compila la vista, e una sola che legge una
     * tabella tolta farebbe fallire la query di tutte. Di quella le colonne non si sanno.
     */
    private static void readViews(Connection connection, List<String> views, SqliteCatalog c) {
        for (String view : views) {
            List<ColumnDef> columns = new ArrayList<>();
            // Dopo un errore il driver non riusa l'istruzione preparata: ce n'è una per vista.
            try (var ps = connection.prepareStatement("SELECT cid, name, type, \"notnull\", dflt_value"
                    + " FROM pragma_table_xinfo(?) ORDER BY cid")) {
                ps.setString(1, view);
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        columns.add(column(rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), false,
                                rs.getInt(1) + 1, false));
                    }
                }
                c.columns.put(view, columns);
            } catch (SQLException e) {
                org.slf4j.LoggerFactory.getLogger(SqliteCatalog.class).debug("Colonne della vista {}: {}", view,
                        e.getMessage());
            }
        }
    }

    /** Una colonna come la descrive {@code getColumns} del driver. */
    static ColumnDef column(String name, String declared, String notNull, String dflt, boolean auto, int ordinal,
            boolean generated) {
        String type = declared == null ? "TEXT" : declared.toUpperCase(Locale.ROOT);
        int size = 2_000_000_000;
        int digits = 10;
        int jdbc;
        if (TYPE_INTEGER.matcher(type).find()) {
            jdbc = Types.INTEGER;
            digits = 0;
        } else if (TYPE_VARCHAR.matcher(type).find()) {
            jdbc = Types.VARCHAR;
            digits = 0;
        } else if (TYPE_FLOAT.matcher(type).find()) {
            jdbc = Types.FLOAT;
        } else {
            jdbc = Types.VARCHAR;
        }
        int open = type.indexOf('(');
        if (open > 0) {
            int close = type.indexOf(')', open);
            if (close > 0) {
                int comma = type.indexOf(',', open);
                String whole = comma > 0 ? type.substring(open + 1, comma) : type.substring(open + 1, close);
                String fraction = comma > 0 ? type.substring(comma + 1, close) : null;
                try {
                    int w = Integer.parseUnsignedInt(whole.trim());
                    if (fraction != null) {
                        digits = Integer.parseUnsignedInt(fraction.trim());
                        size = w + digits;
                    } else {
                        digits = 0;
                        size = w;
                    }
                } catch (NumberFormatException e) {
                    // Una dimensione che non è un numero si ignora, come fa il driver.
                }
            }
            type = type.substring(0, open).trim();
        }
        boolean nullable = notNull == null || "0".equals(notNull);
        return new ColumnDef(name, type, jdbc, size, digits, nullable, dflt == null ? null : dflt.strip(), auto, null,
                ordinal, generated);
    }

    private static void readForeignKeys(Statement st, Map<String, String> wanted, Map<String, String> ddl,
            SqliteCatalog c, String schema) throws SQLException {
        record Part(int seq, String column, String refColumn) {}
        record Key(String table, int id, String name, String refTable, String onUpdate, String onDelete,
                List<Part> parts) {}
        Map<String, Key> keys = new LinkedHashMap<>();
        try (var rs = st.executeQuery("SELECT m.name, f.id, f.seq, f.\"table\", f.\"from\", f.\"to\", f.on_update,"
                + " f.on_delete FROM sqlite_schema m JOIN pragma_foreign_key_list(m.name) f"
                + " WHERE m.type = 'table' ORDER BY m.name, f.id, f.seq")) {
            Map<String, List<String>> names = new HashMap<>();
            while (rs.next()) {
                String table = wanted.get(rs.getString(1));
                if (table == null) {
                    continue;
                }
                int id = rs.getInt(2);
                String refTable = rs.getString(4);
                String refColumn = rs.getString(6);
                if (refColumn == null) {
                    // REFERENCES t senza colonne: la chiave primaria di t, una colonna per parte.
                    List<String> refPk = c.primaryKeys.getOrDefault(wanted.getOrDefault(refTable, refTable),
                            List.of());
                    int seq = rs.getInt(3);
                    refColumn = refPk.isEmpty() ? null : refPk.get(seq < refPk.size() ? seq : 0);
                }
                Part part = new Part(rs.getInt(3) + 1, rs.getString(5), refColumn);
                String onUpdate = rule(rs.getString(7));
                String onDelete = rule(rs.getString(8));
                keys.computeIfAbsent(table + "\u0000" + id, k -> {
                    List<String> n = names.computeIfAbsent(table, t -> constraintNames(ddl.get(t)));
                    return new Key(table, id, id < n.size() ? n.get(id) : null, refTable, onUpdate, onDelete,
                            new ArrayList<>());
                }).parts().add(part);
            }
        }
        // Come il driver: le chiavi di una tabella per tabella puntata, poi nell'ordine di SQLite.
        List<Key> sorted = new ArrayList<>(keys.values());
        sorted.sort(Comparator.comparing(Key::table).thenComparing(Key::refTable).thenComparingInt(Key::id));
        for (Key k : sorted) {
            k.parts().sort(Comparator.comparingInt(Part::seq));
            c.foreignKeys.computeIfAbsent(k.table(), t -> new ArrayList<>()).add(new ForeignKeyDef(k.name(),
                    k.parts().stream().map(Part::column).toList(), schema, k.refTable(),
                    k.parts().stream().map(Part::refColumn).toList(), k.onUpdate(), k.onDelete()));
        }
    }

    /**
     * I nomi dei vincoli {@code CONSTRAINT x FOREIGN KEY} nell'ordine in cui
     * SQLite numera le chiavi esterne (l'ultima scritta ha {@code id} 0).
     */
    static List<String> constraintNames(String sql) {
        List<String> out = new ArrayList<>();
        if (sql != null) {
            Matcher m = FK_NAMED.matcher(sql);
            while (m.find()) {
                out.add(m.group(1));
            }
        }
        Collections.reverse(out);
        return out;
    }

    private static String rule(String s) {
        return s != null && RULES.contains(s) ? s : "NO ACTION";
    }
}
