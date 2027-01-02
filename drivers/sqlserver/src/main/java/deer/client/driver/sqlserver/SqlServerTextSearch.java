package deer.client.driver.sqlserver;

import static deer.client.driver.sqlserver.SqlServerSpecialIndexes.rows;

import deer.client.core.Explanation;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.search.TextSearch;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** La ricerca nel testo di SQL Server: cataloghi e indici {@code FULLTEXT}. */
final class SqlServerTextSearch implements TextSearch {
    private static final int SEARCH_LIMIT = 200;

    private final SqlServerPlugin plugin;

    SqlServerTextSearch(SqlServerPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public Optional<Explanation> unavailable(Connection connection) throws SQLException {
        List<List<String>> r = rows(connection, "SELECT CAST(SERVERPROPERTY('IsFullTextInstalled') AS int)");
        return !r.isEmpty() && "1".equals(r.getFirst().getFirst()) ? Optional.empty()
                : Optional.of(Explanation.of(SqlServerText.NO_FULL_TEXT));
    }

    private String sys(String database) {
        return database == null || database.isEmpty() ? "sys" : plugin.quoteIdentifier(database) + ".sys";
    }

    @Override
    public List<String> catalogs(Connection connection, String database) throws SQLException {
        return rows(connection, "SELECT name FROM " + sys(database) + ".fulltext_catalogs ORDER BY name").stream()
                .map(List::getFirst).toList();
    }

    @Override
    public List<MetaNode> tables(Connection connection, String database) throws SQLException {
        return rows(connection, "SELECT s.name, t.name FROM " + sys(database) + ".tables t JOIN " + sys(database)
                + ".schemas s ON s.schema_id = t.schema_id WHERE t.is_ms_shipped = 0 ORDER BY 1, 2").stream()
                .map(r -> table(database, r.get(0), r.get(1))).toList();
    }

    private static MetaNode table(String database, String schema, String name) {
        return new MetaNode(MetaKind.TABLE, name, database, schema, null, null, "", false);
    }

    @Override
    public List<Entry> indexes(Connection connection, String database) throws SQLException {
        return inside(connection, database, () -> {
            List<Entry> out = new ArrayList<>();
            String sql = "SELECT i.object_id, s.name, o.name, c.name, k.name, i.change_tracking_state_desc, "
                    + "CASE WHEN i.stoplist_id IS NULL THEN 'OFF' WHEN i.stoplist_id = 0 THEN 'SYSTEM' "
                    + "ELSE (SELECT l.name FROM sys.fulltext_stoplists l WHERE l.stoplist_id = i.stoplist_id) END "
                    + "FROM sys.fulltext_indexes i JOIN sys.objects o ON o.object_id = i.object_id "
                    + "JOIN sys.schemas s ON s.schema_id = o.schema_id "
                    + "JOIN sys.fulltext_catalogs c ON c.fulltext_catalog_id = i.fulltext_catalog_id "
                    + "JOIN sys.indexes k ON k.object_id = i.object_id AND k.index_id = i.unique_index_id "
                    + "ORDER BY 2, 3";
            for (List<String> r : rows(connection, sql)) {
                List<Column> columns = rows(connection, "SELECT c.name, f.language_id, t.name "
                        + "FROM sys.fulltext_index_columns f JOIN sys.columns c ON c.object_id = f.object_id "
                        + "AND c.column_id = f.column_id LEFT JOIN sys.columns t ON t.object_id = f.object_id "
                        + "AND t.column_id = f.type_column_id WHERE f.object_id = ? ORDER BY c.column_id", r.get(0))
                        .stream().map(c -> new Column(c.get(0), Integer.parseInt(c.get(1)),
                                c.get(2) == null ? "" : c.get(2))).toList();
                Index index = new Index(table(database, r.get(1), r.get(2)), r.get(3), r.get(4),
                        Tracking.valueOf(r.get(5)), r.get(6) == null ? "SYSTEM" : r.get(6), columns);
                out.add(new Entry(index, status(connection, r.get(0))));
            }
            return out;
        });
    }

    private Status status(Connection connection, String objectId) throws SQLException {
        String property = "CAST(OBJECTPROPERTYEX(i.object_id, 'TableFulltext%s') AS bigint)";
        List<String> r = rows(connection, "SELECT " + property.formatted("ItemCount") + ", "
                + property.formatted("PendingChanges") + ", " + property.formatted("FailCount") + ", "
                + property.formatted("PopulateStatus") + ", CONVERT(varchar(19), i.crawl_end_date, 120) "
                + "FROM sys.fulltext_indexes i WHERE i.object_id = ?", objectId).getFirst();
        return new Status(number(r.get(0)), number(r.get(1)), number(r.get(2)), number(r.get(3)) != 0,
                r.get(4) == null ? "" : r.get(4));
    }

    private static long number(String text) {
        return text == null ? 0 : Long.parseLong(text);
    }

    @Override
    public Choices choices(Connection connection, MetaNode table) throws SQLException {
        Optional<Explanation> missing = unavailable(connection);
        return inside(connection, table.catalog(), () -> {
            String object = plugin.quoteIdentifier(table.schema()) + "." + plugin.quoteIdentifier(table.name());
            List<String> keys = rows(connection, "SELECT i.name FROM sys.indexes i JOIN sys.index_columns ic "
                    + "ON ic.object_id = i.object_id AND ic.index_id = i.index_id AND ic.key_ordinal = 1 "
                    + "JOIN sys.columns c ON c.object_id = ic.object_id AND c.column_id = ic.column_id "
                    + "WHERE i.object_id = OBJECT_ID(?) AND i.is_unique = 1 AND i.has_filter = 0 "
                    + "AND i.is_disabled = 0 AND c.is_nullable = 0 AND NOT EXISTS (SELECT 1 FROM sys.index_columns x "
                    + "WHERE x.object_id = i.object_id AND x.index_id = i.index_id AND x.key_ordinal > 1) "
                    + "ORDER BY i.is_primary_key DESC, i.name", object).stream().map(List::getFirst).toList();
            List<Candidate> columns = new ArrayList<>();
            List<String> typeColumns = new ArrayList<>();
            for (List<String> r : rows(connection, "SELECT c.name, t.name FROM sys.columns c JOIN sys.types t "
                    + "ON t.user_type_id = c.system_type_id WHERE c.object_id = OBJECT_ID(?) ORDER BY c.column_id",
                    object)) {
                switch (r.get(1)) {
                    case "char", "varchar", "nchar", "nvarchar" -> {
                        columns.add(new Candidate(r.get(0), false));
                        typeColumns.add(r.get(0));
                    }
                    case "text", "ntext", "xml", "json" -> columns.add(new Candidate(r.get(0), false));
                    case "varbinary", "image" -> columns.add(new Candidate(r.get(0), true));
                    default -> { }
                }
            }
            List<Language> languages = rows(connection,
                    "SELECT lcid, name FROM sys.fulltext_languages ORDER BY name").stream()
                    .map(r -> new Language(Integer.parseInt(r.get(0)), r.get(1))).toList();
            Optional<Explanation> problem = missing.isPresent() ? missing
                    : keys.isEmpty() ? Optional.of(Explanation.of(SqlServerText.NO_TEXT_KEY))
                    : columns.isEmpty() ? Optional.of(Explanation.of(SqlServerText.NO_TEXT_COLUMN))
                    : Optional.empty();
            return new Choices(keys, columns, typeColumns, languages, catalogs(connection, table.catalog()), problem);
        });
    }

    private String column(Column c) {
        return plugin.quoteIdentifier(c.name())
                + (c.typeColumn().isEmpty() ? "" : " TYPE COLUMN " + plugin.quoteIdentifier(c.typeColumn()))
                + " LANGUAGE " + c.language();
    }

    private String on(MetaNode table) {
        return "FULLTEXT INDEX ON " + plugin.quoteIdentifier(table.schema()) + "."
                + plugin.quoteIdentifier(table.name());
    }

    private String stoplist(String name) {
        return name.equals("SYSTEM") || name.equals("OFF") ? name : plugin.quoteIdentifier(name);
    }

    @Override
    public String createSql(Index index) {
        return "CREATE " + on(index.table()) + "\n    ("
                + String.join(",\n     ", index.columns().stream().map(this::column).toList()) + ")\n    KEY INDEX "
                + plugin.quoteIdentifier(index.keyIndex()) + " ON " + plugin.quoteIdentifier(index.catalog())
                + "\n    WITH (CHANGE_TRACKING = " + index.tracking() + ", STOPLIST = " + stoplist(index.stoplist())
                + ");";
    }

    @Override
    public String alterSql(Index current, Index wanted) {
        List<Column> removed = current.columns().stream().filter(c -> !wanted.columns().contains(c)).toList();
        List<Column> added = wanted.columns().stream().filter(c -> !current.columns().contains(c)).toList();
        boolean changed = added.stream().anyMatch(a -> removed.stream().anyMatch(r -> r.name().equals(a.name())));
        // La chiave e il catalogo non si modificano, e una colonna non si cambia sul posto: si ricrea.
        if (changed || removed.size() == current.columns().size() || !current.keyIndex().equals(wanted.keyIndex())
                || !current.catalog().equals(wanted.catalog())) {
            return dropSql(current.table()) + "\n" + createSql(wanted);
        }
        String head = "ALTER " + on(current.table()) + " ";
        List<String> out = new ArrayList<>();
        if (!removed.isEmpty()) {
            out.add(head + "DROP ("
                    + String.join(", ", removed.stream().map(c -> plugin.quoteIdentifier(c.name())).toList()) + ");");
        }
        if (!added.isEmpty()) {
            out.add(head + "ADD (" + String.join(", ", added.stream().map(this::column).toList()) + ");");
        }
        if (current.tracking() != wanted.tracking()) {
            out.add(head + "SET CHANGE_TRACKING = " + wanted.tracking() + ";");
        }
        if (!current.stoplist().equals(wanted.stoplist())) {
            out.add(head + "SET STOPLIST = " + stoplist(wanted.stoplist()) + ";");
        }
        return String.join("\n", out);
    }

    @Override
    public String dropSql(MetaNode table) {
        return "DROP " + on(table) + ";";
    }

    @Override
    public String populateSql(MetaNode table, Population population) {
        return "ALTER " + on(table) + " START "
                + (population == Population.CHANGES ? "UPDATE" : population.name()) + " POPULATION;";
    }

    @Override
    public String createCatalogSql(String name) {
        return "CREATE FULLTEXT CATALOG " + plugin.quoteIdentifier(name) + ";";
    }

    @Override
    public String dropCatalogSql(String name) {
        return "DROP FULLTEXT CATALOG " + plugin.quoteIdentifier(name) + ";";
    }

    @Override
    public String inDatabase(String current, String database, String sql) {
        if (sql.isBlank() || database == null || database.isEmpty() || database.equalsIgnoreCase(current)) {
            return sql;
        }
        return String.join("\n", Arrays.stream(sql.split("(?<=;)\n"))
                .map(s -> "EXEC " + plugin.quoteIdentifier(database) + ".sys.sp_executesql "
                        + SqlServerPlugin.nLiteral(s) + ";")
                .toList());
    }

    /** Il DDL dell'indice di una tabella. */
    String ddl(Connection connection, MetaNode node) throws SQLException {
        for (Entry e : indexes(connection, node.catalog())) {
            MetaNode t = e.index().table();
            if (t.name().equals(node.name()) && t.schema().equals(node.schema())) {
                return createSql(e.index()) + "\n";
            }
        }
        return deer.client.db.DdlWriter.unavailable(node);
    }

    /** La condizione di {@code CONTAINS}: le virgolette sono tolte, così il testo resta testo. */
    static String condition(List<String> words, boolean phrase, boolean forms) {
        if (phrase) {
            return "\"" + String.join(" ", words) + "\"";
        }
        return String.join(" AND ", words.stream()
                .map(w -> forms ? "FORMSOF(INFLECTIONAL, \"" + w + "\")" : "\"" + w + "\"").toList());
    }

    static List<String> words(String text) {
        return Arrays.stream(text.replace('"', ' ').strip().split("\\s+")).filter(w -> !w.isEmpty()).toList();
    }

    @Override
    public Result search(Connection connection, Index index, String text, boolean phrase, boolean forms)
            throws SQLException {
        return inside(connection, index.table().catalog(), () -> {
            List<String> words = words(text);
            int language = index.columns().getFirst().language();
            String object = plugin.quoteIdentifier(index.table().schema()) + "."
                    + plugin.quoteIdentifier(index.table().name());
            String id = rows(connection, "SELECT CAST(OBJECT_ID(?) AS varchar(20))", object).getFirst().getFirst();
            List<Word> read = new ArrayList<>();
            for (String word : words) {
                boolean ignored = index.stoplist().equals("SYSTEM") && !rows(connection,
                        "SELECT 1 FROM sys.fulltext_system_stopwords WHERE language_id = ? AND stopword = ?",
                        Integer.toString(language), word).isEmpty()
                        || !index.stoplist().equals("SYSTEM") && !index.stoplist().equals("OFF") && !rows(connection,
                                "SELECT 1 FROM sys.fulltext_stopwords w JOIN sys.fulltext_stoplists l "
                                        + "ON l.stoplist_id = w.stoplist_id WHERE w.language_id = ? "
                                        + "AND w.stopword = ? AND l.name = ?",
                                Integer.toString(language), word, index.stoplist()).isEmpty();
                read.add(new Word(word, ignored));
            }
            List<String> headers = new ArrayList<>();
            List<List<String>> found = new ArrayList<>();
            List<String> expanded = new ArrayList<>();
            if (!words.isEmpty()) {
                String columns = String.join(", ", index.columns().stream()
                        .map(c -> plugin.quoteIdentifier(c.name())).toList());
                String sql = "SELECT TOP (" + SEARCH_LIMIT + ") * FROM " + object + " WHERE CONTAINS((" + columns
                        + "), ?, LANGUAGE " + language + ")";
                try (PreparedStatement ps = connection.prepareStatement(sql)) {
                    ps.setNString(1, condition(words, phrase, forms));
                    try (ResultSet rs = ps.executeQuery()) {
                        int width = rs.getMetaData().getColumnCount();
                        for (int i = 1; i <= width; i++) {
                            headers.add(rs.getMetaData().getColumnLabel(i));
                        }
                        while (rs.next()) {
                            List<String> row = new ArrayList<>(width);
                            for (int i = 1; i <= width; i++) {
                                String v = rs.getString(i);
                                row.add(v != null && v.length() > 200 ? v.substring(0, 200) + "…" : v);
                            }
                            found.add(row);
                        }
                    }
                }
                if (forms) {
                    try {
                        rows(connection, "SELECT DISTINCT display_term FROM sys.dm_fts_parser(?, " + language
                                + ", 0, 0)", condition(words, phrase, true))
                                .forEach(r -> expanded.add(r.getFirst()));
                    } catch (SQLException e) {
                        // Serve il ruolo sysadmin: senza, le forme cercate non si elencano.
                    }
                }
            }
            return new Result(headers, found, read, expanded, status(connection, id));
        });
    }

    @FunctionalInterface
    private interface Read<T> {
        T read() throws SQLException;
    }

    /** Legge nel database dato e rimette quello di prima. */
    private static <T> T inside(Connection connection, String database, Read<T> read) throws SQLException {
        String current = connection.getCatalog();
        boolean other = database != null && !database.isEmpty() && !database.equalsIgnoreCase(current);
        if (other) {
            connection.setCatalog(database);
        }
        try {
            return read.read();
        } finally {
            if (other) {
                connection.setCatalog(current);
            }
        }
    }
}
