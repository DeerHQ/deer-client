package deer.client.driver.oracle;

import static deer.client.driver.oracle.OracleCatalogText.*;

import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ServerPanel;
import deer.client.db.admin.ServerView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Librerie, operatori, indextype, cluster, dimensioni, contesti e Java nel database. */
final class OracleCatalogObjects {
    static final String PREFIX = "ora.catalog.";

    private static final String SCHEMA = "SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA')";
    private static final String TYPES = "('LIBRARY', 'OPERATOR', 'INDEXTYPE', 'CLUSTER', 'DIMENSION', "
            + "'JAVA SOURCE', 'JAVA CLASS', 'JAVA RESOURCE')";

    private OracleCatalogObjects() {}

    static ServerPanel panel() {
        return new ServerPanel("catalog", PANEL.text(), List.of(
                view("library", LIBRARIES, "SELECT owner, library_name AS name, file_spec, dynamic, status "
                        + "FROM all_libraries WHERE owner = " + SCHEMA + " ORDER BY 2"),
                view("operator", OPERATORS, "SELECT owner, operator_name AS name, number_of_binds "
                        + "FROM all_operators WHERE owner = " + SCHEMA + " ORDER BY 2"),
                view("indextype", INDEXTYPES, "SELECT owner, indextype_name AS name, implementation_name, status "
                        + "FROM all_indextypes WHERE owner = " + SCHEMA + " ORDER BY 2"),
                view("cluster", CLUSTERS, "SELECT owner, cluster_name AS name, cluster_type, tablespace_name "
                        + "FROM all_clusters WHERE owner = " + SCHEMA + " ORDER BY 2"),
                view("dimension", DIMENSIONS, "SELECT owner, dimension_name AS name, compile_state, invalid "
                        + "FROM all_dimensions WHERE owner = " + SCHEMA + " ORDER BY 2"),
                view("context", CONTEXTS, "SELECT namespace AS name, schema AS owner, package, type "
                        + "FROM dba_context ORDER BY 1"),
                view("java", JAVA, "SELECT owner, object_name AS name, object_type, status FROM all_objects "
                        + "WHERE owner = " + SCHEMA + " AND object_type LIKE 'JAVA%' ORDER BY 3, 2"),
                view("errors", ERRORS, "SELECT name, type, line, position, text FROM all_errors WHERE owner = "
                        + SCHEMA + " AND type LIKE 'JAVA%' ORDER BY name, sequence"),
                view("dependencies", DEPENDENCIES, "SELECT referenced_type, referenced_name, type AS used_by_type, "
                        + "owner AS used_by_owner, name AS used_by FROM all_dependencies WHERE referenced_owner = "
                        + SCHEMA + " AND referenced_type IN " + TYPES + " ORDER BY 1, 2, 4, 5")));
    }

    private static ServerView view(String id, OracleCatalogText title, String sql) {
        return new ServerView(PREFIX + id, title.text(), sql, PERMISSION.text());
    }

    static List<InstanceAction> actions(String viewId, OraclePlugin plugin) {
        String kind = viewId.substring(PREFIX.length());
        List<InstanceAction> out = new ArrayList<>();
        switch (kind) {
            case "library", "operator", "indextype", "cluster", "dimension" -> {
                String type = kind.toUpperCase(java.util.Locale.ROOT);
                out.add(ddl(plugin, row -> type));
                out.add(grants(plugin));
                out.add(drop(row -> "DROP " + type + " " + name(plugin, row) + ";"));
            }
            case "context" -> out.add(drop(row -> "DROP CONTEXT " + plugin.quoteIdentifier(row.get("NAME")) + ";"));
            case "java" -> {
                out.add(java("compile", COMPILE, plugin, "COMPILE"));
                out.add(java("resolve", RESOLVE, plugin, "RESOLVE"));
                out.add(new InstanceAction("catalog.source", SOURCE.text(), SOURCE_NOTE.text(), true, List.of(), null,
                        null, (row, v) -> List.of(AdminStatement.of("SELECT text FROM all_source WHERE owner = "
                                + plugin.stringLiteral(row.get("OWNER")) + " AND name = "
                                + plugin.stringLiteral(row.get("NAME")) + " AND type = 'JAVA SOURCE' ORDER BY line;\n"
                                + "-- CREATE OR REPLACE AND COMPILE JAVA SOURCE NAMED " + name(plugin, row)
                                + " AS")), true));
                out.add(drop(row -> "DROP " + row.get("OBJECT_TYPE") + " " + name(plugin, row) + ";"));
            }
            default -> { }
        }
        return out;
    }

    private static String name(OraclePlugin plugin, Map<String, String> row) {
        return plugin.quoteIdentifier(row.get("OWNER")) + "." + plugin.quoteIdentifier(row.get("NAME"));
    }

    private static InstanceAction drop(Function<Map<String, String>, String> sql) {
        return new InstanceAction("catalog.drop", DROP.text(), DROP_NOTE.text(), true, List.of(), "NAME", null,
                (row, v) -> List.of(AdminStatement.of(sql.apply(row))));
    }

    private static InstanceAction java(String id, OracleCatalogText label, OraclePlugin plugin, String verb) {
        return new InstanceAction("catalog." + id, label.text(), COMPILE_NOTE.text(), true, List.of(), null, null,
                (row, v) -> List.of(AdminStatement.of("ALTER " + (row.get("OBJECT_TYPE").equals("JAVA SOURCE")
                        ? "JAVA SOURCE " : "JAVA CLASS ") + name(plugin, row) + " " + verb + ";")));
    }

    private static InstanceAction ddl(OraclePlugin plugin, Function<Map<String, String>, String> type) {
        return new InstanceAction("catalog.ddl", DDL.text(), DDL_NOTE.text(), true, List.of(), null, null,
                (row, v) -> List.of(AdminStatement.of("SELECT DBMS_METADATA.GET_DDL("
                        + plugin.stringLiteral(type.apply(row)) + ", " + plugin.stringLiteral(row.get("NAME")) + ", "
                        + plugin.stringLiteral(row.get("OWNER")) + ") FROM dual;")), true);
    }

    private static InstanceAction grants(OraclePlugin plugin) {
        return new InstanceAction("catalog.grants", PERMISSIONS.text(), PERMISSIONS_NOTE.text(), true, List.of(), null,
                null, (row, v) -> List.of(AdminStatement.of("SELECT grantee, privilege, grantable FROM all_tab_privs "
                        + "WHERE table_schema = " + plugin.stringLiteral(row.get("OWNER")) + " AND table_name = "
                        + plugin.stringLiteral(row.get("NAME")) + " ORDER BY 1, 2;")), true);
    }
}
