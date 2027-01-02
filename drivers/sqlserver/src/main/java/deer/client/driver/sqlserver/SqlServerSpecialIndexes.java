package deer.client.driver.sqlserver;

import deer.client.core.Explanation;
import deer.client.db.MetaNode;
import deer.client.db.search.SpecialIndexes;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Indici XML, JSON e vettoriali, e raccolte di schemi XML. JSON e vettori ci sono dalla versione 17. */
final class SqlServerSpecialIndexes implements SpecialIndexes {
    private static final int JSON_VERSION = 17;

    private final SqlServerPlugin plugin;

    SqlServerSpecialIndexes(SqlServerPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Ciò che accompagna il {@code CREATE TABLE}.
     *
     * @param before le raccolte di schemi usate, create se mancano
     * @param after gli indici
     * @param names gli indici scritti qui
     */
    record Extra(String before, String after, Set<String> names) {}

    static Extra read(SqlServerPlugin plugin, Connection connection, MetaNode table, String sys, String object)
            throws SQLException {
        StringBuilder before = new StringBuilder();
        String used = "SELECT DISTINCT s.name, x.name FROM " + sys + ".columns c JOIN " + sys
                + ".xml_schema_collections x ON x.xml_collection_id = c.xml_collection_id JOIN " + sys
                + ".schemas s ON s.schema_id = x.schema_id WHERE c.object_id = OBJECT_ID(?) "
                + "AND c.xml_collection_id > 0 ORDER BY 1, 2";
        for (List<String> row : rows(connection, used, object)) {
            String create = createCollection(plugin, connection, table.catalog(), row.get(0), row.get(1));
            if (create != null) {
                before.append("IF NOT EXISTS (SELECT 1 FROM ").append(sys)
                        .append(".xml_schema_collections x JOIN ").append(sys)
                        .append(".schemas s ON s.schema_id = x.schema_id WHERE s.name = ")
                        .append(SqlServerPlugin.nLiteral(row.get(0))).append(" AND x.name = ")
                        .append(SqlServerPlugin.nLiteral(row.get(1))).append(")\n    EXEC(")
                        .append(SqlServerPlugin.nLiteral(create)).append(");\n");
            }
        }
        StringBuilder after = new StringBuilder();
        Set<String> names = new LinkedHashSet<>();
        String target = plugin.qualified(table);
        String xml = "SELECT x.name, c.name, p.name, x.secondary_type_desc FROM " + sys + ".xml_indexes x JOIN "
                + sys + ".index_columns ic ON ic.object_id = x.object_id AND ic.index_id = x.index_id JOIN " + sys
                + ".columns c ON c.object_id = ic.object_id AND c.column_id = ic.column_id LEFT JOIN " + sys
                + ".xml_indexes p ON p.object_id = x.object_id AND p.index_id = x.using_xml_index_id "
                + "WHERE x.object_id = OBJECT_ID(?) AND x.xml_index_type IN (0, 1) ORDER BY x.using_xml_index_id, "
                + "x.name";
        SqlServerSpecialIndexes self = new SqlServerSpecialIndexes(plugin);
        for (List<String> row : rows(connection, xml, object)) {
            Kind kind = row.get(2) == null ? Kind.XML_PRIMARY : Kind.valueOf("XML_" + row.get(3));
            after.append(self.createSql(table, kind, row.get(0), row.get(1), row.get(2))).append('\n');
            names.add(row.get(0));
        }
        SqlServerSelectiveXml.append(plugin, connection, table, sys, object, after, names);
        if (version(connection) >= JSON_VERSION) {
            String json = "SELECT i.name, c.name, p.path, i.optimize_for_array_search FROM " + sys
                    + ".json_indexes i JOIN " + sys + ".index_columns ic ON ic.object_id = i.object_id "
                    + "AND ic.index_id = i.index_id JOIN " + sys + ".columns c ON c.object_id = ic.object_id "
                    + "AND c.column_id = ic.column_id LEFT JOIN " + sys + ".json_index_paths p "
                    + "ON p.object_id = i.object_id AND p.index_id = i.index_id "
                    + "WHERE i.object_id = OBJECT_ID(?) ORDER BY i.name";
            Map<String, List<String>> paths = new LinkedHashMap<>();
            Map<String, List<String>> heads = new LinkedHashMap<>();
            for (List<String> row : optional(connection, json, object)) {
                heads.put(row.get(0), row);
                List<String> list = paths.computeIfAbsent(row.get(0), n -> new ArrayList<>());
                if (row.get(2) != null && !row.get(2).equals("$")) {
                    list.add(row.get(2));
                }
            }
            heads.forEach((name, row) -> {
                String sql = self.createSql(table, Kind.JSON, name, row.get(1), String.join(",", paths.get(name)));
                after.append("1".equals(row.get(3))
                        ? sql.substring(0, sql.length() - 1) + " WITH (OPTIMIZE_FOR_ARRAY_SEARCH = ON);" : sql)
                        .append('\n');
                names.add(name);
            });
            String vector = "SELECT i.name, c.name, i.distance_metric, i.vector_index_type FROM " + sys
                    + ".vector_indexes i JOIN " + sys + ".index_columns ic ON ic.object_id = i.object_id "
                    + "AND ic.index_id = i.index_id JOIN " + sys + ".columns c ON c.object_id = ic.object_id "
                    + "AND c.column_id = ic.column_id WHERE i.object_id = OBJECT_ID(?) ORDER BY i.name";
            for (List<String> row : optional(connection, vector, object)) {
                after.append("CREATE VECTOR INDEX ").append(plugin.quoteIdentifier(row.get(0))).append(" ON ")
                        .append(target).append(" (").append(plugin.quoteIdentifier(row.get(1)))
                        .append(") WITH (METRIC = ").append(plugin.stringLiteral(row.get(2).toLowerCase()))
                        .append(", TYPE = ").append(plugin.stringLiteral(row.get(3).toLowerCase())).append(");\n");
                names.add(row.get(0));
            }
        }
        return new Extra(before.toString(), after.toString(), names);
    }

    /** Il DDL di una raccolta di schemi, con in testa le colonne che la usano. */
    static String collectionDdl(SqlServerPlugin plugin, Connection connection, MetaNode node) throws SQLException {
        String create = createCollection(plugin, connection, node.catalog(), node.schema(), node.name());
        if (create == null) {
            return deer.client.db.DdlWriter.unavailable(node);
        }
        String sys = node.catalog() == null || node.catalog().isEmpty() ? "sys"
                : plugin.quoteIdentifier(node.catalog()) + ".sys";
        String sql = "SELECT s.name, o.name, c.name FROM " + sys + ".columns c JOIN " + sys
                + ".objects o ON o.object_id = c.object_id JOIN " + sys + ".schemas s ON s.schema_id = o.schema_id "
                + "JOIN " + sys + ".xml_schema_collections x ON x.xml_collection_id = c.xml_collection_id JOIN "
                + sys + ".schemas xs ON xs.schema_id = x.schema_id WHERE o.type = 'U' AND xs.name = ? "
                + "AND x.name = ? ORDER BY 1, 2, 3";
        StringBuilder out = new StringBuilder();
        for (List<String> row : rows(connection, sql, node.schema(), node.name())) {
            out.append("-- ").append(String.join(".", row).replaceAll("\\R", " ")).append('\n');
        }
        return out.append(create).append(";\n").toString();
    }

    /** Il testo di una raccolta; {@code null} senza il permesso di leggerlo. Vale nel database dato. */
    private static String createCollection(SqlServerPlugin plugin, Connection connection, String database,
            String schema, String name) throws SQLException {
        String current = connection.getCatalog();
        boolean other = database != null && !database.isEmpty() && !database.equalsIgnoreCase(current);
        if (other) {
            connection.setCatalog(database);
        }
        try {
            List<List<String>> text = rows(connection,
                    "SELECT CAST(xml_schema_namespace(?, ?) AS nvarchar(max))", schema, name);
            String xsd = text.isEmpty() ? null : text.getFirst().getFirst();
            return xsd == null ? null : "CREATE XML SCHEMA COLLECTION " + plugin.quoteIdentifier(schema) + "."
                    + plugin.quoteIdentifier(name) + " AS " + SqlServerPlugin.nLiteral(xsd);
        } finally {
            if (other) {
                connection.setCatalog(current);
            }
        }
    }

    @Override
    public List<Offer> offers(Connection connection, MetaNode table) throws SQLException {
        String sys = table.catalog() == null || table.catalog().isEmpty() ? "sys"
                : plugin.quoteIdentifier(table.catalog()) + ".sys";
        String object = (table.catalog() == null || table.catalog().isEmpty() ? ""
                : plugin.quoteIdentifier(table.catalog()) + ".") + plugin.quoteIdentifier(table.schema()) + "."
                + plugin.quoteIdentifier(table.name());
        Map<String, List<String>> byType = new LinkedHashMap<>();
        for (List<String> row : rows(connection, "SELECT c.name, t.name FROM " + sys + ".columns c JOIN " + sys
                + ".types t ON t.user_type_id = c.user_type_id WHERE c.object_id = OBJECT_ID(?) "
                + "ORDER BY c.column_id", object)) {
            byType.computeIfAbsent(row.get(1), t -> new ArrayList<>()).add(row.get(0));
        }
        List<String> primaries = rows(connection, "SELECT name FROM " + sys + ".xml_indexes "
                + "WHERE object_id = OBJECT_ID(?) AND xml_index_type = 0 ORDER BY name", object).stream()
                .map(List::getFirst).toList();
        boolean clusteredKey = !rows(connection, "SELECT name FROM " + sys + ".indexes "
                + "WHERE object_id = OBJECT_ID(?) AND is_primary_key = 1 AND type = 1", object).isEmpty();
        int version = version(connection);
        List<Offer> out = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            String type = switch (kind) {
                case JSON -> "json";
                case VECTOR -> "vector";
                default -> "xml";
            };
            List<String> columns = byType.getOrDefault(type, List.of());
            SqlServerText why = (kind == Kind.JSON || kind == Kind.VECTOR) && version < JSON_VERSION
                    ? SqlServerText.NEEDS_NEW_VERSION
                    : columns.isEmpty() ? SqlServerText.NO_SUCH_COLUMN
                    : !clusteredKey ? SqlServerText.NEEDS_CLUSTERED_KEY
                    : kind != Kind.XML_PRIMARY && type.equals("xml") && primaries.isEmpty()
                            ? SqlServerText.NEEDS_PRIMARY_XML : null;
            out.add(new Offer(kind, columns, primaries, Optional.ofNullable(why).map(Explanation::of)));
        }
        return out;
    }

    @Override
    public String createSql(MetaNode table, Kind kind, String name, String column, String extra) {
        String head = plugin.quoteIdentifier(name) + " ON " + plugin.qualified(table) + " ("
                + plugin.quoteIdentifier(column) + ")";
        return switch (kind) {
            case XML_PRIMARY -> "CREATE PRIMARY XML INDEX " + head + ";";
            case XML_PATH, XML_VALUE, XML_PROPERTY -> "CREATE XML INDEX " + head + " USING XML INDEX "
                    + plugin.quoteIdentifier(extra) + " FOR " + kind.name().substring(4) + ";";
            case JSON -> {
                List<String> paths = java.util.Arrays.stream(extra.split(",")).map(String::strip)
                        .filter(p -> !p.isEmpty()).map(plugin::stringLiteral).toList();
                yield "CREATE JSON INDEX " + head
                        + (paths.isEmpty() ? "" : " FOR (" + String.join(", ", paths) + ")") + ";";
            }
            case VECTOR -> "CREATE VECTOR INDEX " + head + " WITH (METRIC = "
                    + plugin.stringLiteral(extra.isBlank() ? "cosine" : extra) + ");";
        };
    }

    private static int version(Connection connection) throws SQLException {
        return connection.getMetaData().getDatabaseMajorVersion();
    }

    /** Le viste delle funzioni in anteprima possono mancare: allora l'indice resta solo descritto. */
    private static List<List<String>> optional(Connection connection, String sql, String object) {
        try {
            return rows(connection, sql, object);
        } catch (SQLException e) {
            return List.of();
        }
    }

    static List<List<String>> rows(Connection connection, String sql, String... parameters) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                ps.setString(i + 1, parameters[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                int width = rs.getMetaData().getColumnCount();
                List<List<String>> out = new ArrayList<>();
                while (rs.next()) {
                    List<String> row = new ArrayList<>(width);
                    for (int i = 1; i <= width; i++) {
                        row.add(rs.getString(i));
                    }
                    out.add(row);
                }
                return out;
            }
        }
    }
}
