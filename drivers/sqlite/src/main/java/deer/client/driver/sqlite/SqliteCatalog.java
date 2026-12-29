package deer.client.driver.sqlite;

import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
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
import java.util.regex.Pattern;

/**
 * Colonne, chiavi primarie e chiavi esterne di tutte le tabelle di un file
 * SQLite con tre query, una per parte, sulle funzioni tabellari
 * {@code pragma_table_xinfo} e {@code pragma_foreign_key_list}.
 *
 * <p>Il driver xerial, una tabella alla volta, impiega circa 3 ms per tabella
 * (5.000 tabelle: 15 secondi). Qui il costo è quello delle query.
 * Il risultato è quello del driver: stessi tipi JDBC, dimensioni, cifre
 * decimali e nomi dei vincoli (le regole sono copiate da
 * {@code JDBC3DatabaseMetaData} di sqlite-jdbc 3.55). Sette differenze volute:
 * la dimensione di {@code DECIMAL(10,2)} è 10, non la somma 12, la chiave
 * primaria viene dal campo {@code pk} di SQLite, non da un'espressione regolare
 * sul {@code CREATE TABLE}, le colonne di due chiavi esterne senza nome verso la
 * stessa tabella non si mescolano, una chiave composta {@code REFERENCES t}
 * senza colonne le ha tutte, non la prima ripetuta, la tabella puntata ha il
 * nome del catalogo, non le maiuscole di chi ha scritto la chiave, e ogni nome
 * di vincolo sta sulla sua chiave anche se altre non ne hanno. Le chiavi che
 * valgono come {@code rowid} risultano automatiche anche senza {@code AUTOINCREMENT}.
 * {@code SqliteSchemaModelTest} confronta le due letture.
 */
final class SqliteCatalog {
    private static final Pattern TYPE_INTEGER = Pattern.compile("INT|BOOL");
    private static final Pattern TYPE_VARCHAR = Pattern.compile("CHAR|CLOB|TEXT|BLOB");
    private static final Pattern TYPE_FLOAT = Pattern.compile("REAL|FLOA|DOUB|DEC|NUM");
    private static final Set<String> RULES = Set.of("NO ACTION", "CASCADE", "RESTRICT", "SET NULL", "SET DEFAULT");
    // Un indice di origine «pk» indica una chiave separata dal rowid, anche con una sola colonna INTEGER.
    private static final String ROWID_ALIAS = "x.pk > 0 AND upper(x.type) = 'INTEGER'"
            + " AND NOT EXISTS (SELECT 1 FROM pragma_index_list(%s) WHERE origin = 'pk')";

    final Map<String, List<ColumnDef>> columns = new LinkedHashMap<>();
    final Map<String, List<String>> primaryKeys = new LinkedHashMap<>();
    final Map<String, List<ForeignKeyDef>> foreignKeys = new LinkedHashMap<>();

    private SqliteCatalog() {}

    /** Legge le tre parti per le tabelle date, e le colonne delle viste; le altre (quelle di sistema) si ignorano. */
    static SqliteCatalog read(Connection connection, List<MetaNode> objects, String schema) throws SQLException {
        return read(connection, objects, schema, true);
    }

    /** La ricerca nei dati usa soltanto le colonne delle tabelle. */
    static Map<String, List<ColumnDef>> readTableColumns(Connection connection, List<MetaNode> tables)
            throws SQLException {
        return read(connection, tables, null, false).columns;
    }

    /** Il nome della chiave che SQLite assegna come rowid, se c'è. */
    static String rowidAlias(Connection connection, MetaNode table) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT x.name FROM pragma_table_xinfo(?1, ?2) x"
                + " WHERE " + ROWID_ALIAS.formatted("?1, ?2"))) {
            ps.setString(1, table.name());
            String schema = table.schema();
            ps.setString(2, schema == null || schema.isEmpty() ? null : schema);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private static SqliteCatalog read(Connection connection, List<MetaNode> objects, String schema,
            boolean includeKeys) throws SQLException {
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
                    + " x.pk, x.hidden, " + ROWID_ALIAS.formatted("m.name")
                    + " FROM sqlite_schema m JOIN pragma_table_xinfo(m.name) x"
                    + " WHERE m.type = 'table' ORDER BY m.name, x.cid")) {
                while (rs.next()) {
                    String table = wanted.get(rs.getString(1));
                    if (table == null) {
                        continue;
                    }
                    String sql = rs.getString(2);
                    String name = rs.getString(4);
                    int pkSeq = rs.getInt(8);
                    if (includeKeys) {
                        ddl.putIfAbsent(table, sql);
                        if (pkSeq > 0) {
                            pk.computeIfAbsent(table, k -> new TreeMap<>()).put(pkSeq, name);
                        }
                    }
                    c.columns.computeIfAbsent(table, k -> new ArrayList<>()).add(column(name, rs.getString(5),
                            rs.getString(6), rs.getString(7), rs.getBoolean(10), rs.getInt(3) + 1,
                            rs.getInt(9) > 1));
                }
            }
            if (includeKeys) {
                pk.forEach((t, m) -> c.primaryKeys.put(t, List.copyOf(m.values())));
                readForeignKeys(connection, null, wanted, ddl, c, schema);
            }
        }
        readViews(connection, views, c);
        return c;
    }

    private record CatalogIndex(String table, String name, boolean unique, String sql) {}

    private record IndexedColumn(String name, boolean plain) {}

    /** Le parti chiave di ogni indice, senza le colonne ausiliarie che SQLite aggiunge per trovare la riga. */
    static Map<String, List<IndexDef>> indexes(Connection connection, Set<String> tables) throws SQLException {
        Map<CatalogIndex, List<IndexedColumn>> parts = new LinkedHashMap<>();
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery("""
                SELECT m.name AS table_name, i.name AS index_name, i."unique", s.sql,
                       COALESCE(x.name, '?') AS column_name, x."desc" = 0 AND x.coll = 'BINARY' AS plain
                FROM main.sqlite_schema m
                CROSS JOIN pragma_index_list(m.name, 'main') i
                CROSS JOIN pragma_index_xinfo(i.name, 'main') x
                LEFT JOIN main.sqlite_schema s ON s.name = i.name AND s.type = 'index'
                WHERE m.type = 'table' AND x.key = 1
                ORDER BY m.name, i.name, x.seqno
                """)) {
            while (rs.next()) {
                String table = rs.getString("table_name");
                if (tables.contains(table)) {
                    CatalogIndex index = new CatalogIndex(table, rs.getString("index_name"), rs.getBoolean("unique"),
                            rs.getString("sql"));
                    parts.computeIfAbsent(index, k -> new ArrayList<>())
                            .add(new IndexedColumn(rs.getString("column_name"), rs.getBoolean("plain")));
                }
            }
        }
        Map<String, List<IndexDef>> indexes = new LinkedHashMap<>();
        parts.forEach((index, columns) -> {
            var detail = SqlitePlugin.indexDetail(index.sql(), columns.size(),
                    columns.stream().allMatch(IndexedColumn::plain));
            var definition = new IndexDef(index.name(), index.unique(),
                    columns.stream().map(IndexedColumn::name).toList(), detail, index.sql() == null);
            indexes.computeIfAbsent(index.table(), t -> new ArrayList<>()).add(definition);
        });
        return indexes;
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

    /** Una colonna come {@code getColumns} del driver, con {@link SqlitePlugin#driverColumn}. */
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
                    } else {
                        digits = 0;
                    }
                    size = w;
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

    /** Le chiavi esterne di una tabella sola, uguali a quelle di {@link #read}. */
    static List<ForeignKeyDef> foreignKeys(Connection connection, MetaNode table) throws SQLException {
        SqliteCatalog c = new SqliteCatalog();
        Map<String, String> tables = new HashMap<>();
        Map<String, String> ddl = new HashMap<>();
        Map<String, List<String>> pk = new HashMap<>();
        try (var ps = connection.prepareStatement("SELECT m.name, m.sql, x.name FROM sqlite_schema m"
                + " LEFT JOIN pragma_table_info(m.name) x ON x.pk > 0 WHERE m.type = 'table' AND (m.name = ?1"
                + " OR m.name COLLATE NOCASE IN (SELECT \"table\" FROM pragma_foreign_key_list(?1)))"
                + " ORDER BY m.name, x.pk")) {
            ps.setString(1, table.name());
            try (var rs = ps.executeQuery()) {
                while (rs.next()) {
                    tables.put(rs.getString(1), rs.getString(1));
                    ddl.put(rs.getString(1), rs.getString(2));
                    if (rs.getString(3) != null) {
                        pk.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(rs.getString(3));
                    }
                }
            }
        }
        c.primaryKeys.putAll(pk);
        readForeignKeys(connection, table.name(), tables, ddl, c, table.schema());
        return c.foreignKeys.getOrDefault(table.name(), List.of());
    }

    /** @param only la sola tabella di cui leggere le chiavi, o {@code null} per tutte */
    private static void readForeignKeys(Connection connection, String only, Map<String, String> wanted,
            Map<String, String> ddl, SqliteCatalog c, String schema) throws SQLException {
        record Part(int seq, String column, String refColumn) {}
        record Key(String table, int id, String name, String refTable, String onUpdate, String onDelete,
                List<Part> parts) {}
        Map<String, Key> keys = new LinkedHashMap<>();
        // In REFERENCES le maiuscole non contano: il nome è quello della tabella che c'è.
        Map<String, String> named = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        named.putAll(wanted);
        try (var ps = connection.prepareStatement("SELECT m.name, f.id, f.seq, f.\"table\", f.\"from\", f.\"to\","
                + " f.on_update, f.on_delete FROM sqlite_schema m JOIN pragma_foreign_key_list(m.name) f"
                + " WHERE m.type = 'table' AND (?1 IS NULL OR m.name = ?1) ORDER BY m.name, f.id, f.seq")) {
            ps.setString(1, only);
            ResultSet rs = ps.executeQuery();
            Map<String, List<String>> names = new HashMap<>();
            while (rs.next()) {
                String table = wanted.get(rs.getString(1));
                if (table == null) {
                    continue;
                }
                int id = rs.getInt(2);
                String refTable = named.getOrDefault(rs.getString(4), rs.getString(4));
                String refColumn = rs.getString(6);
                if (refColumn == null) {
                    // REFERENCES t senza colonne: la chiave primaria di t, una colonna per parte.
                    List<String> refPk = c.primaryKeys.getOrDefault(refTable, List.of());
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
                    // Senza la tabella, o senza la sua chiave, le colonne puntate non si sanno.
                    k.parts().stream().anyMatch(p -> p.refColumn() == null) ? List.of()
                            : k.parts().stream().map(Part::refColumn).toList(), k.onUpdate(), k.onDelete()));
        }
    }

    /**
     * I nomi delle chiavi esterne nell'ordine in cui SQLite le numera (l'ultima scritta ha {@code id} 0), uno per
     * chiave: vuoto per una senza nome, altrimenti quello di un'altra finirebbe al suo posto.
     */
    static List<String> constraintNames(String sql) {
        List<String> out = new ArrayList<>();
        if (sql != null) {
            List<Token> tokens = new SqlLexer(SqlFlavor.SQLITE).tokenize(sql).stream().filter(Token::significant)
                    .toList();
            String name = "";
            for (int i = 0; i < tokens.size(); i++) {
                if (tokens.get(i).text().equalsIgnoreCase("CONSTRAINT") && i + 2 < tokens.size()) {
                    // Il nome è di ciò che lo segue: CONSTRAINT x NOT NULL REFERENCES t non nomina la chiave.
                    String named = tokens.get(i + 2).text();
                    name = named.equalsIgnoreCase("FOREIGN") || named.equalsIgnoreCase("REFERENCES")
                            ? unquoted(tokens.get(i + 1).text()) : "";
                    i++;
                } else if (tokens.get(i).text().equalsIgnoreCase("REFERENCES")) {
                    out.add(name);
                    name = "";
                }
            }
        }
        Collections.reverse(out);
        return out;
    }

    private static String unquoted(String name) {
        char first = name.charAt(0);
        if (name.length() < 2 || "\"'`[".indexOf(first) < 0) {
            return name;
        }
        String inside = name.substring(1, name.length() - 1);
        return first == '[' ? inside : inside.replace("" + first + first, "" + first);
    }

    private static String rule(String s) {
        return s != null && RULES.contains(s) ? s : "NO ACTION";
    }
}
