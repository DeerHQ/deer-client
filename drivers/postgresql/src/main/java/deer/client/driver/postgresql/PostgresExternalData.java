package deer.client.driver.postgresql;

import static deer.client.db.catalog.CatalogSql.columns;
import static deer.client.db.catalog.CatalogSql.literal;
import static deer.client.db.catalog.CatalogSql.need;
import static deer.client.db.catalog.CatalogSql.one;
import static deer.client.db.catalog.CatalogSql.quoted;
import static deer.client.db.catalog.CatalogSql.secret;

import deer.client.db.catalog.CatalogSql;
import deer.client.db.catalog.ServerCatalogs;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Server remoti, associazioni degli utenti e tabelle esterne di PostgreSQL. */
final class PostgresExternalData implements ServerCatalogs {

    @Override
    public String id() {
        return "external";
    }

    @Override
    public String missingSql(String action) {
        return switch (action) {
            case "newServer" -> CatalogSql.missing("", "postgres_fdw", noExtension("postgres_fdw"));
            case "newFileServer" -> CatalogSql.missing("", "file_fdw", noExtension("file_fdw"));
            case "newFileTable" -> CatalogSql.missing("", "pg_read_server_files",
                    "NOT pg_has_role(current_user, 'pg_read_server_files', 'usage')");
            default -> "";
        };
    }

    private static String noExtension(String name) {
        return "NOT EXISTS (SELECT 1 FROM pg_extension WHERE extname = '" + name + "')";
    }

    @Override
    public String columnType(String kind) {
        return switch (kind) {
            case "INTEGER" -> "bigint";
            case "DECIMAL" -> "numeric";
            case "BOOLEAN" -> "boolean";
            case "DATE" -> "date";
            case "TIMESTAMP" -> "timestamp";
            default -> "text";
        };
    }

    @Override
    public List<Page> pages() {
        return List.of(
                new Page("requirements", "SELECT name, default_version, installed_version, comment"
                        + " FROM pg_available_extensions WHERE name IN ('postgres_fdw', 'file_fdw') ORDER BY name",
                        List.of(), List.of(new Action("installExtension", true, List.of(),
                                (r, f) -> one("CREATE EXTENSION IF NOT EXISTS " + quoted(r.get("name")))))),
                new Page("foreignServers", "SELECT s.srvname AS name, w.fdwname AS wrapper,"
                        + " array_to_string(s.srvoptions, ', ') AS options FROM pg_foreign_server s"
                        + " JOIN pg_foreign_data_wrapper w ON w.oid = s.srvfdw ORDER BY 1",
                        List.of(Detail.readText("ddl", r -> "SELECT format('CREATE SERVER %I FOREIGN DATA WRAPPER %I',"
                                + " s.srvname, w.fdwname) || coalesce(' OPTIONS (' || (SELECT string_agg(format('%I %L',"
                                + " option_name, option_value), ', ') FROM pg_options_to_table(s.srvoptions)) || ')', '')"
                                + " || ';' FROM pg_foreign_server s JOIN pg_foreign_data_wrapper w ON w.oid = s.srvfdw"
                                + " WHERE s.srvname = " + literal(r.get("name")))),
                        List.of(new Action("newServer", false, List.of(Field.text("name"), Field.text("host"),
                                Field.text("port", "5432"), Field.text("database")),
                                (r, f) -> one("CREATE SERVER " + quoted(need(f, "name"))
                                        + " FOREIGN DATA WRAPPER postgres_fdw OPTIONS (host " + literal(need(f, "host"))
                                        + ", port " + literal(need(f, "port")) + ", dbname "
                                        + literal(need(f, "database")) + ")")),
                                new Action("newFileServer", false, List.of(Field.text("name")),
                                        (r, f) -> one("CREATE SERVER " + quoted(need(f, "name"))
                                                + " FOREIGN DATA WRAPPER file_fdw")),
                                new Action("newMapping", true, List.of(Field.text("user"),
                                        Field.of("password", FieldType.PASSWORD)),
                                        (r, f) -> secret(p -> "CREATE USER MAPPING FOR CURRENT_USER SERVER "
                                                + quoted(r.get("name")) + " OPTIONS (user " + literal(need(f, "user"))
                                                + ", password " + p + ")", need(f, "password"))),
                                new Action("importSchema", true, List.of(Field.text("remoteSchema", "public"),
                                        Field.text("localSchema", "public")),
                                        (r, f) -> one("IMPORT FOREIGN SCHEMA " + quoted(need(f, "remoteSchema"))
                                                + " FROM SERVER " + quoted(r.get("name")) + " INTO "
                                                + quoted(need(f, "localSchema")))),
                                new Action("newFileTable", true, List.of(Field.text("name"), Field.text("file"),
                                        Field.text("delimiter", ","), Field.of("columns", FieldType.COLUMNS)),
                                        (r, f) -> one(fileTable(r.get("name"), f))),
                                new Action("drop", true, List.of(),
                                        (r, f) -> one("DROP SERVER " + quoted(r.get("name")))))),
                new Page("mappings", "SELECT srvname AS server, usename AS \"user\" FROM pg_user_mappings ORDER BY 1, 2",
                        List.of(Detail.script("ddl", r -> "CREATE USER MAPPING FOR " + quoted(r.get("user"))
                                + " SERVER " + quoted(r.get("server")) + " OPTIONS (user '<user>',"
                                + " password '<password>');")),
                        List.of(new Action("drop", true, List.of(), (r, f) -> one("DROP USER MAPPING FOR "
                                + quoted(r.get("user")) + " SERVER " + quoted(r.get("server")))))),
                new Page("externalTables", "SELECT n.nspname AS schema, c.relname AS name, s.srvname AS server,"
                        + " array_to_string(t.ftoptions, ', ') AS options FROM pg_foreign_table t"
                        + " JOIN pg_class c ON c.oid = t.ftrelid JOIN pg_namespace n ON n.oid = c.relnamespace"
                        + " JOIN pg_foreign_server s ON s.oid = t.ftserver ORDER BY 1, 2",
                        List.of(Detail.rows("preview", r -> "SELECT * FROM " + name(r) + " LIMIT 50"),
                                Detail.rows("count", r -> "SELECT count(*) AS n FROM " + name(r)),
                                Detail.readText("ddl", PostgresExternalData::tableDdl)),
                        List.of(new Action("gatherStats", true, List.of(), (r, f) -> one("ANALYZE " + name(r))),
                                new Action("dropTable", true, List.of(),
                                (r, f) -> one("DROP FOREIGN TABLE " + name(r))))));
    }

    private static String name(Map<String, String> r) {
        return quoted(r.get("schema")) + "." + quoted(r.get("name"));
    }

    private static String tableDdl(Map<String, String> r) {
        String options = "coalesce(' OPTIONS (' || (SELECT string_agg(format('%I %L', option_name, option_value), ', ')"
                + " FROM pg_options_to_table(t.ftoptions)) || ')', '')";
        return "SELECT format('CREATE FOREIGN TABLE %I.%I (', n.nspname, c.relname) || chr(10)"
                + " || (SELECT string_agg(format('  %I %s', a.attname, format_type(a.atttypid, a.atttypmod)),"
                + " ',' || chr(10) ORDER BY a.attnum) FROM pg_attribute a WHERE a.attrelid = c.oid AND a.attnum > 0"
                + " AND NOT a.attisdropped) || chr(10) || format(') SERVER %I', s.srvname) || " + options + " || ';'"
                + " FROM pg_foreign_table t JOIN pg_class c ON c.oid = t.ftrelid"
                + " JOIN pg_namespace n ON n.oid = c.relnamespace JOIN pg_foreign_server s ON s.oid = t.ftserver"
                + " WHERE n.nspname = " + literal(r.get("schema")) + " AND c.relname = " + literal(r.get("name"));
    }

    static String fileTable(String server, Map<String, String> f) {
        String list = columns(f.get("columns")).stream().map(c -> "  " + quoted(c[0]) + " " + c[1])
                .collect(Collectors.joining(",\n"));
        return "CREATE FOREIGN TABLE " + quoted(need(f, "name")) + " (\n" + list + "\n) SERVER " + quoted(server)
                + " OPTIONS (filename " + literal(need(f, "file")) + ", format 'csv', header 'true', delimiter "
                + literal(need(f, "delimiter")) + ", encoding 'UTF8')";
    }
}
