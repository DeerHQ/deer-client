package deer.client.driver.oracle;

import deer.client.db.InvalidObject;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Lo stato di validità del catalogo di Oracle e la ricompilazione. */
final class OracleValidity {
    private static final String WHERE = """
            WHERE o.status = 'INVALID'
              AND o.object_type IN ('VIEW', 'MATERIALIZED VIEW', 'PROCEDURE', 'FUNCTION', 'PACKAGE', 'PACKAGE BODY',
                                    'TRIGGER', 'TYPE', 'TYPE BODY', 'SYNONYM')
              AND o.owner <> 'PUBLIC'
              AND (o.owner = ? OR ? IS NULL
                   AND o.owner IN (SELECT username FROM all_users WHERE oracle_maintained = 'N'))
            """;
    private static final String OBJECTS = "SELECT o.owner, o.object_name, o.object_type FROM all_objects o "
            + WHERE + "ORDER BY o.owner, o.object_name";
    private static final String USES = "SELECT d.owner, d.name, d.referenced_owner, d.referenced_name "
            + "FROM all_dependencies d JOIN all_objects o ON o.owner = d.owner AND o.object_name = d.name "
            + "AND o.object_type = d.type " + WHERE;

    private OracleValidity() {}

    static List<InvalidObject> read(Connection connection, String schema) throws SQLException {
        Map<String, MetaNode> found = new LinkedHashMap<>();
        try (var statement = connection.prepareStatement(OBJECTS)) {
            statement.setString(1, schema);
            statement.setString(2, schema);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    // Specifica e corpo sono un oggetto solo.
                    MetaKind kind = MetaKind.valueOf(rows.getString(3).replace(" BODY", "").replace(' ', '_'));
                    MetaNode node = new MetaNode(kind, rows.getString(2), null, rows.getString(1), null, null, "",
                            true);
                    found.put(kind + " " + node.qualifiedName(), node);
                }
            }
        }
        if (found.isEmpty()) {
            return List.of();
        }
        Map<String, List<String>> uses = new LinkedHashMap<>();
        try (var statement = connection.prepareStatement(USES)) {
            statement.setString(1, schema);
            statement.setString(2, schema);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    String from = rows.getString(1) + "." + rows.getString(2);
                    String to = rows.getString(3) + "." + rows.getString(4);
                    if (!from.equals(to)) {
                        uses.computeIfAbsent(from, k -> new ArrayList<>()).add(to);
                    }
                }
            }
        }
        return found.values().stream()
                .map(n -> new InvalidObject(n, uses.getOrDefault(n.qualifiedName(), List.of()))).toList();
    }

    static List<String> recompile(MetaNode node) {
        String type = InvalidObject.KINDS.contains(node.kind()) ? node.kind().name().replace('_', ' ') : null;
        if (type == null) {
            return List.of();
        }
        String name = (node.schema() == null || node.schema().isEmpty() ? "" : quoted(node.schema()) + ".")
                + quoted(node.name());
        return List.of("ALTER " + type + " " + name + " COMPILE");
    }

    private static String quoted(String name) {
        return '"' + name.replace("\"", "\"\"") + '"';
    }
}
