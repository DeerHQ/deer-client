package deer.client.driver.sqlserver;

import static deer.client.driver.sqlserver.SqlServerSpecialIndexes.rows;

import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Gli indici XML selettivi, ricreati dai percorsi e dagli spazi dei nomi del catalogo. */
final class SqlServerSelectiveXml {

    private SqlServerSelectiveXml() {
    }

    /** Un percorso del catalogo, con ciò che l'utente aveva scritto: i valori dedotti dal server si tacciono. */
    record Path(String name, String path, boolean sqlType, boolean node, String type, String maxLength,
            boolean singleton) {
    }

    /** Aggiunge i primari e poi i secondari, che ne hanno bisogno, e ne segna i nomi. */
    static void append(SqlServerPlugin plugin, Connection connection, MetaNode table, String sys, String object,
            StringBuilder after, Set<String> names) throws SQLException {
        String indexes = "SELECT x.name, c.name, x.index_id, p.name, sp.name FROM " + sys + ".xml_indexes x JOIN "
                + sys + ".index_columns ic ON ic.object_id = x.object_id AND ic.index_id = x.index_id JOIN " + sys
                + ".columns c ON c.object_id = ic.object_id AND c.column_id = ic.column_id LEFT JOIN " + sys
                + ".xml_indexes p ON p.object_id = x.object_id AND p.index_id = x.using_xml_index_id LEFT JOIN " + sys
                + ".selective_xml_index_paths sp ON sp.object_id = x.object_id AND sp.index_id = x.using_xml_index_id "
                + "AND sp.path_id = x.path_id WHERE x.object_id = OBJECT_ID(?) AND x.xml_index_type IN (2, 3) "
                + "ORDER BY x.xml_index_type, x.name";
        for (List<String> row : rows(connection, indexes, object)) {
            String head = plugin.quoteIdentifier(row.get(0)) + " ON " + plugin.qualified(table) + " ("
                    + plugin.quoteIdentifier(row.get(1)) + ")";
            if (row.get(3) != null) {
                after.append("CREATE XML INDEX ").append(head).append(" USING XML INDEX ")
                        .append(plugin.quoteIdentifier(row.get(3))).append(" FOR (")
                        .append(plugin.quoteIdentifier(row.get(4))).append(");\n");
            } else {
                String sql = primary(plugin, connection, sys, object, row.get(2), head);
                if (sql == null) {
                    continue;
                }
                after.append(sql).append('\n');
            }
            names.add(row.get(0));
        }
    }

    private static String primary(SqlServerPlugin plugin, Connection connection, String sys, String object,
            String index, String head) throws SQLException {
        String where = " WHERE object_id = OBJECT_ID(?) AND index_id = ?";
        String paths = "SELECT sp.name, sp.path, sp.path_type, sp.is_node, CASE WHEN sp.path_type = 0 THEN "
                + "CASE WHEN sp.is_xquery_type_inferred = 1 THEN NULL ELSE sp.xquery_type_description END ELSE "
                + "t.name + CASE WHEN t.name IN ('nvarchar', 'nchar') THEN '(' + CASE WHEN sp.max_length = -1 THEN "
                + "'max' ELSE CAST(sp.max_length / 2 AS varchar) END + ')' WHEN t.name IN ('varchar', 'char', "
                + "'varbinary', 'binary') THEN '(' + CASE WHEN sp.max_length = -1 THEN 'max' ELSE "
                + "CAST(sp.max_length AS varchar) END + ')' WHEN t.name IN ('decimal', 'numeric') THEN '(' + "
                + "CAST(sp.precision AS varchar) + ', ' + CAST(sp.scale AS varchar) + ')' ELSE '' END END, "
                + "CASE WHEN sp.is_xquery_max_length_inferred = 1 THEN NULL ELSE sp.xquery_max_length END, "
                + "sp.is_singleton FROM " + sys + ".selective_xml_index_paths sp LEFT JOIN " + sys
                + ".types t ON t.user_type_id = sp.user_type_id" + where + " ORDER BY sp.path_id";
        List<Path> read = new ArrayList<>();
        for (List<String> r : rows(connection, paths, object, index)) {
            read.add(new Path(r.get(0), r.get(1), "1".equals(r.get(2)), "1".equals(r.get(3)), r.get(4), r.get(5),
                    "1".equals(r.get(6))));
        }
        if (read.isEmpty()) {
            return null;
        }
        List<String> namespaces = new ArrayList<>();
        for (List<String> r : rows(connection, "SELECT is_default_uri, uri, prefix FROM " + sys
                + ".selective_xml_index_namespaces" + where + " ORDER BY is_default_uri DESC, prefix", object, index)) {
            namespaces.add("1".equals(r.get(0)) ? "DEFAULT " + plugin.stringLiteral(r.get(1))
                    : plugin.stringLiteral(r.get(1)) + " AS " + plugin.quoteIdentifier(r.get(2)));
        }
        return create(plugin, head, namespaces, read);
    }

    static String create(SqlServerPlugin plugin, String head, List<String> namespaces, List<Path> paths) {
        List<String> clauses = new ArrayList<>();
        for (Path p : paths) {
            StringBuilder out = new StringBuilder(plugin.quoteIdentifier(p.name())).append(" = ")
                    .append(plugin.stringLiteral(p.path()));
            if (p.sqlType()) {
                out.append(" AS SQL ").append(p.type());
            } else if (p.node()) {
                out.append(" AS XQUERY 'node()'");
            } else if (p.type() != null) {
                out.append(" AS XQUERY ").append(plugin.stringLiteral(p.type()));
                if (p.maxLength() != null) {
                    out.append(" MAXLENGTH(").append(p.maxLength()).append(')');
                }
            }
            if (p.singleton()) {
                out.append(" SINGLETON");
            }
            clauses.add(out.toString());
        }
        return "CREATE SELECTIVE XML INDEX " + head
                + (namespaces.isEmpty() ? "" : "\nWITH XMLNAMESPACES (" + String.join(", ", namespaces) + ")")
                + "\nFOR (" + String.join(",\n    ", clauses) + ");";
    }
}
