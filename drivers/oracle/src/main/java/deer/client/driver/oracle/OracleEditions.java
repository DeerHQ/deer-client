package deer.client.driver.oracle;

import static deer.client.driver.oracle.OracleEditionText.*;

import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.InstanceAction.Field;
import deer.client.db.admin.ServerPanel;
import deer.client.db.admin.ServerView;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;

/** Le edizioni: albero, oggetti propri o ereditati, differenze di codice e comandi. */
final class OracleEditions {
    static final String PREFIX = "ora.edition.";

    private OracleEditions() {}

    static ServerPanel panel() {
        return new ServerPanel("editions", PANEL.text(), List.of(
                view("tree", TREE, "SELECT LPAD(' ', 2 * (LEVEL - 1)) || e.edition_name AS tree, e.edition_name AS "
                        + "name, e.parent_edition_name AS parent, e.usable, CASE WHEN e.edition_name = (SELECT "
                        + "property_value FROM database_properties WHERE property_name = 'DEFAULT_EDITION') THEN "
                        + "'YES' ELSE 'NO' END AS is_default FROM all_editions e START WITH e.parent_edition_name "
                        + "IS NULL CONNECT BY PRIOR e.edition_name = e.parent_edition_name"),
                view("current", CURRENT, "SELECT SYS_CONTEXT('USERENV', 'CURRENT_EDITION_NAME') AS current_edition "
                        + "FROM dual"),
                view("objects", OBJECTS, "SELECT object_name, object_type, edition_name AS defined_in, CASE WHEN "
                        + "edition_name = SYS_CONTEXT('USERENV', 'CURRENT_EDITION_NAME') THEN 'OWN' ELSE "
                        + "'INHERITED' END AS origin, status FROM all_objects WHERE edition_name IS NOT NULL AND "
                        + "owner = SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') ORDER BY object_name, object_type"),
                view("differences", DIFFERENCES, "SELECT a.owner, a.name, a.type, a.line, e.parent_edition_name AS "
                        + "parent_edition, b.text AS parent_text, a.edition_name AS edition, a.text AS edition_text "
                        + "FROM all_source_ae a JOIN all_editions e ON e.edition_name = a.edition_name "
                        + "JOIN all_source_ae b ON b.owner = a.owner AND b.name = a.name AND b.type = a.type "
                        + "AND b.line = a.line AND b.edition_name = e.parent_edition_name WHERE a.owner = "
                        + "SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') AND a.text <> b.text ORDER BY 2, 3, 7, 4")));
    }

    private static ServerView view(String id, OracleEditionText title, String sql) {
        return new ServerView(PREFIX + id, title.text(), sql, PERMISSION.text());
    }

    static List<InstanceAction> actions(String viewId, OraclePlugin plugin) {
        if (!viewId.equals(PREFIX + "tree")) {
            return List.of();
        }
        BiFunction<Map<String, String>, String, String> name = (row, ignored) -> plugin.quoteIdentifier(row.get("NAME"));
        return List.of(
                action("create", CREATE, CREATE_NOTE, List.of(NAME), null, false, (row, v) -> "CREATE EDITION "
                        + plugin.quoteIdentifier(OracleRestore.value(v.get(0))) + " AS CHILD OF "
                        + name.apply(row, "") + ";"),
                action("default", DEFAULT, DEFAULT_NOTE, List.of(), "NAME", false,
                        (row, v) -> "ALTER DATABASE DEFAULT EDITION = " + name.apply(row, "") + ";"),
                action("grant", GRANT, GRANT_NOTE, List.of(USER), null, false, (row, v) -> "GRANT USE ON EDITION "
                        + name.apply(row, "") + " TO " + plugin.quoteIdentifier(OracleRestore.value(v.get(0))) + ";"),
                action("drop", DROP, DROP_NOTE, List.of(), "NAME", false,
                        (row, v) -> "DROP EDITION " + name.apply(row, "") + " CASCADE;"),
                new InstanceAction("edition.enable", ENABLE.text(), ENABLE_NOTE.text(), false,
                        List.of(new Field(USER.text(), false)), null, null,
                        (row, v) -> List.of(AdminStatement.of("ALTER USER "
                                + plugin.quoteIdentifier(OracleRestore.value(v.get(0))) + " ENABLE EDITIONS;"))),
                action("session", SESSION, SESSION_NOTE, List.of(), null, true,
                        (row, v) -> "ALTER SESSION SET EDITION = " + name.apply(row, "") + ";"),
                action("view", VIEW, TEMPLATE_NOTE, List.of(VIEW_NAME, TABLE, COLUMNS), null, true, (row, v) ->
                        "CREATE OR REPLACE EDITIONING VIEW " + plugin.quoteIdentifier(OracleRestore.value(v.get(0)))
                                + " AS\n  SELECT " + OracleRestore.value(v.get(2)) + " FROM "
                                + plugin.quoteIdentifier(OracleRestore.value(v.get(1))) + ";"),
                action("trigger", TRIGGER, TEMPLATE_NOTE, List.of(TRIGGER_NAME, TABLE), null, true, (row, v) ->
                        "CREATE OR REPLACE TRIGGER " + plugin.quoteIdentifier(OracleRestore.value(v.get(0)))
                                + "\n  BEFORE INSERT OR UPDATE ON "
                                + plugin.quoteIdentifier(OracleRestore.value(v.get(1)))
                                + "\n  FOR EACH ROW\n  FORWARD CROSSEDITION\n  DISABLE\nBEGIN\n  NULL;\nEND;\n/"),
                action("compare", COMPARE, COMPARE_NOTE, List.of(OTHER), null, true, (row, v) ->
                        compare(plugin.stringLiteral(row.get("NAME")),
                                plugin.stringLiteral(OracleRestore.value(v.get(0))))));
    }

    /** Le righe diverse fra il codice che le due edizioni vedono: ciascuna eredita dall'antenato più vicino. */
    static String compare(String first, String second) {
        String chain = "SELECT %d AS side, edition_name, LEVEL AS depth FROM all_editions START WITH edition_name = "
                + "%s CONNECT BY PRIOR parent_edition_name = edition_name";
        return "WITH chain AS (\n  " + chain.formatted(1, first) + "\n  UNION ALL\n  " + chain.formatted(2, second)
                + "\n), src AS (\n  SELECT c.side, s.name, s.type, s.line, s.text, DENSE_RANK() OVER (PARTITION BY "
                + "c.side, s.name, s.type ORDER BY c.depth) AS rk\n  FROM all_source_ae s JOIN chain c ON "
                + "c.edition_name = s.edition_name\n  WHERE s.owner = SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA')\n)\n"
                + "SELECT NVL(a.name, b.name) AS name, NVL(a.type, b.type) AS type, NVL(a.line, b.line) AS line,\n"
                + "       a.text AS first_text, b.text AS second_text\n"
                + "FROM (SELECT * FROM src WHERE side = 1 AND rk = 1) a\n"
                + "FULL OUTER JOIN (SELECT * FROM src WHERE side = 2 AND rk = 1) b\n"
                + "  ON a.name = b.name AND a.type = b.type AND a.line = b.line\n"
                + "WHERE DECODE(a.text, b.text, 0, 1) = 1\nORDER BY 1, 2, 3;";
    }

    /** Ciò che l'eliminazione di un'edizione perde: le versioni compilate in essa. */
    static Optional<String> lost(OraclePlugin plugin, Map<String, String> row) {
        return Optional.of("SELECT owner || '.' || object_name || ' (' || object_type || ')' FROM dba_objects_ae "
                + "WHERE edition_name = " + plugin.stringLiteral(row.get("NAME")) + " ORDER BY 1");
    }

    private static InstanceAction action(String id, OracleEditionText label, OracleEditionText note,
            List<OracleEditionText> fields, String typeToConfirm, boolean script,
            BiFunction<Map<String, String>, List<String>, String> sql) {
        return new InstanceAction("edition." + id, label.text(), note.text(), true,
                fields.stream().map(f -> new Field(f.text(), false)).toList(), typeToConfirm, null,
                (row, v) -> List.of(AdminStatement.of(sql.apply(row, v))), script);
    }
}
