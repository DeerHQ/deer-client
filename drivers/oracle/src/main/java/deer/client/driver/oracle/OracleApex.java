package deer.client.driver.oracle;

import static deer.client.db.admin.WorkText.*;

import deer.client.db.MetaKind;
import deer.client.db.admin.AdminStatement;
import deer.client.db.ObjectFolder;
import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ServerPanel;
import deer.client.db.admin.ServerView;
import deer.client.db.admin.WorkText;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/** Applicazioni APEX e servizi REST di ORDS: si leggono dalle loro viste. */
final class OracleApex {
    static final String PREFIX = "ora.apex.";

    private OracleApex() {}

    private static final String PRESENT = "SELECT 1 FROM all_objects WHERE object_name IN "
            + "('APEX_APPLICATIONS', 'USER_ORDS_MODULES') AND object_type IN ('SYNONYM', 'VIEW') AND ROWNUM = 1";

    /** Il ramo del navigator: c'è solo se APEX c'è. */
    static List<ObjectFolder> folders() {
        String apex = "SELECT 1 FROM all_objects WHERE object_name = 'APEX_APPLICATIONS' "
                + "AND object_type IN ('SYNONYM', 'VIEW') AND ROWNUM = 1";
        return List.of(
                new ObjectFolder(MetaKind.OTHER, APEX_WORKSPACES.text(),
                        "SELECT workspace, workspace_id FROM apex_workspaces ORDER BY 1", apex),
                new ObjectFolder(MetaKind.OTHER, APEX_APPLICATIONS.text(),
                        "SELECT application_id || ' · ' || application_name, workspace FROM apex_applications "
                                + "ORDER BY application_id", apex),
                new ObjectFolder(MetaKind.OTHER, APEX_PAGES.text(),
                        "SELECT application_id || ':' || page_id || ' · ' || page_name, workspace "
                                + "FROM apex_application_pages ORDER BY application_id, page_id", apex));
    }

    static ServerPanel panel() {
        return new ServerPanel("apex", APEX.text(), List.of(
                view("workspaces", WORKSPACES, "SELECT workspace, workspace_id FROM apex_workspaces ORDER BY 1"),
                view("applications", APPLICATIONS, "SELECT application_id, application_name, workspace, owner "
                        + "FROM apex_applications ORDER BY 3, 1"),
                view("pages", PAGES, "SELECT application_id, page_id, page_name, workspace "
                        + "FROM apex_application_pages ORDER BY 1, 2"),
                view("schemas", REST_SCHEMAS, "SELECT parsing_schema, type, pattern, status FROM user_ords_schemas"),
                view("modules", MODULES, "SELECT name, uri_prefix, status, items_per_page FROM user_ords_modules "
                        + "ORDER BY 1"),
                view("templates", TEMPLATES, "SELECT m.name AS module, t.uri_template, t.priority, t.etag_type, "
                        + "t.comments FROM user_ords_modules m JOIN user_ords_templates t ON t.module_id = m.id "
                        + "ORDER BY 1, 2"),
                view("handlers", HANDLERS, "SELECT m.name AS module, m.uri_prefix, t.uri_template, h.method, h.source_type, "
                        + "h.source FROM user_ords_modules m JOIN user_ords_templates t ON t.module_id = m.id "
                        + "JOIN user_ords_handlers h ON h.template_id = t.id ORDER BY 1, 2, 3"),
                view("roles", REST_ROLES, "SELECT name FROM user_ords_roles ORDER BY 1")))
                .onlyWith(PRESENT, null);
    }

    private static ServerView view(String id, WorkText title, String sql) {
        return new ServerView(PREFIX + id, title.text(), sql, APEX_PERMISSION.text());
    }

    /** La query che cerca un testo nell'SQL di pagine, processi, servizi e codice dello schema. */
    static String search(String literal) {
        String match = " LIKE '%' || UPPER(" + literal + ") || '%'";
        return "SELECT 'REGION' AS kind, TO_CHAR(application_id) AS app, TO_CHAR(page_id) AS page, region_name AS name, "
                + "region_source AS code FROM apex_application_page_regions WHERE UPPER(region_source)" + match
                + "\nUNION ALL\nSELECT 'PROCESS', TO_CHAR(application_id), TO_CHAR(page_id), process_name, "
                + "process_source FROM apex_application_page_proc WHERE UPPER(process_source)" + match
                + "\nUNION ALL\nSELECT 'REST', m.name, t.uri_template, h.method, h.source FROM user_ords_modules m "
                + "JOIN user_ords_templates t ON t.module_id = m.id JOIN user_ords_handlers h "
                + "ON h.template_id = t.id WHERE UPPER(h.source)" + match
                + "\nUNION ALL\nSELECT type, NULL, TO_CHAR(line), name, TO_CLOB(text) FROM user_source "
                + "WHERE UPPER(text)" + match;
    }

    static List<InstanceAction> actions(String viewId, OraclePlugin plugin) {
        List<InstanceAction> out = new ArrayList<>();
        switch (viewId.substring(PREFIX.length())) {
            case "applications" -> {
                out.add(script("search", SEARCH_CODE, false, List.of(new InstanceAction.Field(TEXT.text(), false)),
                        (r, v) -> one(search(plugin.stringLiteral(v.get(0))))));
                out.add(script("export", EXPORT_ONE, true, List.of(), (r, v) -> one(export(r, false))));
                out.add(script("split", EXPORT_SPLIT, true, List.of(), (r, v) -> one(export(r, true))));
                out.add(extra("app.save.export", SAVE_ONE, (r, v) -> one(export(r, false))));
                out.add(extra("app.save.split", SAVE_SPLIT, (r, v) -> one(export(r, true))));
            }
            case "pages" -> out.add(script("page", PAGE_CODE, true, List.of(), (r, v) -> {
                String where = " WHERE application_id = " + OracleResources.number(r.get("APPLICATION_ID"))
                        + " AND page_id = " + OracleResources.number(r.get("PAGE_ID"));
                return one("SELECT region_name, region_source FROM apex_application_page_regions" + where
                        + "\nUNION ALL\nSELECT process_name, process_source FROM apex_application_page_proc"
                        + where);
            }));
            case "modules" -> {
                out.add(script("module", REST_SCRIPT, true, List.of(), (r, v) -> one(
                        "SELECT ORDS_EXPORT.EXPORT_MODULE(p_module_name => " + plugin.stringLiteral(r.get("NAME"))
                                + ") FROM dual")));
                out.add(extra("app.save.module", SAVE_SCRIPT, (r, v) -> one("SELECT "
                        + plugin.stringLiteral(r.get("NAME") + ".sql")
                        + " AS name, ORDS_EXPORT.EXPORT_MODULE(p_module_name => "
                        + plugin.stringLiteral(r.get("NAME")) + ") AS contents FROM dual")));
                out.add(change("publish", PUBLISH, List.of(), (r, v) -> rest("PUBLISH_MODULE(p_module_name => "
                        + plugin.stringLiteral(r.get("NAME")) + ", p_status => 'PUBLISHED')")));
                out.add(change("unpublish", UNPUBLISH, List.of(), (r, v) -> rest("PUBLISH_MODULE(p_module_name => "
                        + plugin.stringLiteral(r.get("NAME")) + ", p_status => 'NOT_PUBLISHED')")));
                out.add(change("drop", DELETE, List.of(), (r, v) -> rest("DELETE_MODULE(p_module_name => "
                        + plugin.stringLiteral(r.get("NAME")) + ")")));
            }
            case "handlers" -> {
                // Non è un'istruzione: il testo è l'indirizzo relativo, la finestra di prova lo completa.
                out.add(extra("app.rest", TRY_REST, (r, v) -> one(r.get("METHOD") + " "
                        + path(r.get("URI_PREFIX"), r.get("URI_TEMPLATE")))));
                out.add(change("handler", CHANGE_HANDLER,
                    List.of(new InstanceAction.Field(TEXT.text(), false)), (r, v) -> rest(
                            "DEFINE_HANDLER(p_module_name => " + plugin.stringLiteral(r.get("MODULE"))
                                    + ", p_pattern => " + plugin.stringLiteral(r.get("URI_TEMPLATE"))
                                    + ", p_method => " + plugin.stringLiteral(r.get("METHOD"))
                                    + ", p_source_type => " + plugin.stringLiteral(r.get("SOURCE_TYPE"))
                                    + ", p_source => " + plugin.stringLiteral(v.get(0)) + ")")));
            }
            default -> { }
        }
        return out;
    }

    static String path(String prefix, String template) {
        String base = prefix == null ? "" : prefix.replaceAll("^/+|/+$", "");
        return (base.isEmpty() ? "" : base + "/") + (template == null ? "" : template.replaceAll("^/+", ""));
    }

    private static InstanceAction extra(String id, WorkText label,
            BiFunction<Map<String, String>, List<String>, List<AdminStatement>> statements) {
        return new InstanceAction(id, label.text(), APEX_NOTE.text(), true, List.of(), null, null, statements, true);
    }

    private static String export(Map<String, String> r, boolean split) {
        return "SELECT name, contents FROM TABLE(APEX_EXPORT.GET_APPLICATION(p_application_id => "
                + OracleResources.number(r.get("APPLICATION_ID")) + ", p_split => " + (split ? "TRUE" : "FALSE")
                + ", p_with_date => FALSE))";
    }

    private static List<AdminStatement> one(String sql) {
        return List.of(AdminStatement.of(sql));
    }

    private static List<AdminStatement> rest(String call) {
        return one("BEGIN\n  ORDS." + call + ";\n  COMMIT;\nEND;");
    }

    private static InstanceAction script(String id, WorkText label, boolean row, List<InstanceAction.Field> fields,
            BiFunction<Map<String, String>, List<String>, List<AdminStatement>> statements) {
        return new InstanceAction("apex." + id, label.text(), APEX_NOTE.text(), row, fields, null, null, statements,
                true);
    }

    private static InstanceAction change(String id, WorkText label, List<InstanceAction.Field> fields,
            BiFunction<Map<String, String>, List<String>, List<AdminStatement>> statements) {
        return new InstanceAction("apex." + id, label.text(), SERVICE_NOTE.text(), true, fields, null, null,
                statements);
    }
}
