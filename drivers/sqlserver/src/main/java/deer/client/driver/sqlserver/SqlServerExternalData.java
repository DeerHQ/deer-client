package deer.client.driver.sqlserver;

import static deer.client.db.catalog.CatalogSql.bracketed;
import static deer.client.db.catalog.CatalogSql.columns;
import static deer.client.db.catalog.CatalogSql.literal;
import static deer.client.db.catalog.CatalogSql.need;
import static deer.client.db.catalog.CatalogSql.one;
import static deer.client.db.catalog.CatalogSql.secret;

import deer.client.db.catalog.CatalogSql;
import deer.client.db.catalog.ServerCatalogs;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Origini, formati, credenziali e tabelle esterne dei motori con T-SQL. */
final class SqlServerExternalData implements ServerCatalogs {

    @Override
    public String id() {
        return "external";
    }

    @Override
    public String missingSql(String action) {
        return switch (action) {
            case "newExternalTable" -> CatalogSql.missing("",
                    "PolyBase", "CAST(SERVERPROPERTY('IsPolyBaseInstalled') AS int) = 0",
                    "CREATE TABLE", denied("CREATE TABLE"));
            case "newSource" -> CatalogSql.missing("", "ALTER ANY EXTERNAL DATA SOURCE",
                    denied("ALTER ANY EXTERNAL DATA SOURCE"));
            case "newFormat" -> CatalogSql.missing("", "ALTER ANY EXTERNAL FILE FORMAT",
                    denied("ALTER ANY EXTERNAL FILE FORMAT"));
            case "newCredential" -> CatalogSql.missing("", "CONTROL", denied("CONTROL"));
            default -> "";
        };
    }

    private static String denied(String permission) {
        return "HAS_PERMS_BY_NAME(DB_NAME(), 'DATABASE', '" + permission + "') = 0";
    }

    @Override
    public String columnType(String kind) {
        return switch (kind) {
            case "INTEGER" -> "bigint";
            case "DECIMAL" -> "decimal(38, 10)";
            case "BOOLEAN" -> "bit";
            case "DATE" -> "date";
            case "TIMESTAMP" -> "datetime2";
            default -> "nvarchar(4000)";
        };
    }

    @Override
    public List<Page> pages() {
        return List.of(
                new Page("requirements", "SELECT CAST(SERVERPROPERTY('IsPolyBaseInstalled') AS int) AS polybase,"
                        + " CAST(SERVERPROPERTY('Edition') AS nvarchar(128)) AS edition,"
                        + " HAS_PERMS_BY_NAME(DB_NAME(), 'DATABASE', 'ALTER ANY EXTERNAL DATA SOURCE') AS dataSources,"
                        + " HAS_PERMS_BY_NAME(DB_NAME(), 'DATABASE', 'ALTER ANY EXTERNAL FILE FORMAT') AS fileFormats",
                        List.of(), List.of()),
                new Page("externalTables", "SELECT s.name AS [schema], t.name, d.name AS [source], f.name AS [format],"
                        + " t.location, t.reject_type, t.reject_value FROM sys.external_tables t"
                        + " JOIN sys.schemas s ON s.schema_id = t.schema_id"
                        + " JOIN sys.external_data_sources d ON d.data_source_id = t.data_source_id"
                        + " LEFT JOIN sys.external_file_formats f ON f.file_format_id = t.file_format_id ORDER BY 1, 2",
                        List.of(Detail.rows("preview", r -> "SELECT TOP 50 * FROM " + name(r)),
                                Detail.rows("count", r -> "SELECT COUNT_BIG(*) AS n FROM " + name(r)),
                                Detail.readText("ddl", SqlServerExternalData::tableDdl)),
                        List.of(new Action("newExternalTable", false, List.of(Field.text("name"), Field.text("source"),
                                Field.text("format"), Field.text("file"), Field.of("columns", FieldType.COLUMNS)),
                                (r, f) -> one(create(f))),
                                new Action("gatherStats", true, List.of(Field.text("column")),
                                        (r, f) -> one("CREATE STATISTICS "
                                                + bracketed("st_" + r.get("name") + "_" + need(f, "column")) + " ON "
                                                + name(r) + " (" + bracketed(need(f, "column")) + ") WITH FULLSCAN")),
                                new Action("dropTable", true, List.of(),
                                        (r, f) -> one("DROP EXTERNAL TABLE " + name(r))))),
                new Page("sources", "SELECT d.name, d.type_desc, d.location, c.name AS credential"
                        + " FROM sys.external_data_sources d LEFT JOIN sys.database_scoped_credentials c"
                        + " ON c.credential_id = d.credential_id ORDER BY 1",
                        List.of(Detail.script("ddl", r -> "CREATE EXTERNAL DATA SOURCE " + bracketed(r.get("name"))
                                + " WITH (LOCATION = " + literal(r.get("location")) + (r.get("credential").isEmpty()
                                        ? "" : ", CREDENTIAL = " + bracketed(r.get("credential"))) + ");")),
                        List.of(new Action("newSource", false, List.of(Field.text("name"), Field.text("location"),
                                Field.text("credential")), (r, f) -> one("CREATE EXTERNAL DATA SOURCE "
                                        + bracketed(need(f, "name")) + " WITH (LOCATION = "
                                        + literal(need(f, "location")) + (f.get("credential").isBlank() ? ""
                                                : ", CREDENTIAL = " + bracketed(f.get("credential").strip())) + ")")),
                                new Action("drop", true, List.of(), (r, f) -> one("DROP EXTERNAL DATA SOURCE "
                                        + bracketed(r.get("name")))))),
                new Page("formats", "SELECT name, format_type, field_terminator, string_delimiter, date_format,"
                        + " encoding FROM sys.external_file_formats ORDER BY 1",
                        List.of(Detail.script("ddl", SqlServerExternalData::formatDdl)),
                        List.of(new Action("newFormat", false, List.of(Field.text("name"),
                                Field.text("delimiter", ",")), (r, f) -> one("CREATE EXTERNAL FILE FORMAT "
                                        + bracketed(need(f, "name")) + " WITH (FORMAT_TYPE = DELIMITEDTEXT,"
                                        + " FORMAT_OPTIONS (FIELD_TERMINATOR = " + literal(need(f, "delimiter"))
                                        + ", STRING_DELIMITER = '\"', FIRST_ROW = 2, ENCODING = 'UTF8'))")),
                                new Action("drop", true, List.of(), (r, f) -> one("DROP EXTERNAL FILE FORMAT "
                                        + bracketed(r.get("name")))))),
                new Page("credentials", "SELECT name, credential_identity FROM sys.database_scoped_credentials"
                        + " ORDER BY 1",
                        List.of(Detail.script("ddl", r -> "CREATE DATABASE SCOPED CREDENTIAL "
                                + bracketed(r.get("name")) + " WITH IDENTITY = "
                                + literal(r.get("credential_identity")) + ", SECRET = '<secret>';")),
                        List.of(new Action("newCredential", false, List.of(Field.text("name"), Field.text("user"),
                                Field.of("password", FieldType.PASSWORD)),
                                (r, f) -> secret(p -> "CREATE DATABASE SCOPED CREDENTIAL " + bracketed(need(f, "name"))
                                        + " WITH IDENTITY = " + literal(need(f, "user")) + ", SECRET = " + p,
                                        need(f, "password"))),
                                new Action("drop", true, List.of(), (r, f) -> one("DROP DATABASE SCOPED CREDENTIAL "
                                        + bracketed(r.get("name")))))));
    }

    private static String name(Map<String, String> r) {
        return bracketed(r.get("schema")) + "." + bracketed(r.get("name"));
    }

    private static String formatDdl(Map<String, String> r) {
        StringBuilder options = new StringBuilder();
        option(options, "FIELD_TERMINATOR", r.get("field_terminator"));
        option(options, "STRING_DELIMITER", r.get("string_delimiter"));
        option(options, "DATE_FORMAT", r.get("date_format"));
        option(options, "ENCODING", r.get("encoding"));
        return "CREATE EXTERNAL FILE FORMAT " + bracketed(r.get("name")) + " WITH (FORMAT_TYPE = "
                + r.get("format_type") + (options.isEmpty() ? "" : ", FORMAT_OPTIONS (" + options + ")") + ");";
    }

    private static void option(StringBuilder out, String name, String value) {
        if (value != null && !value.isEmpty()) {
            out.append(out.isEmpty() ? "" : ", ").append(name).append(" = ").append(literal(value));
        }
    }

    private static String tableDdl(Map<String, String> r) {
        String list = "STUFF((SELECT ',' + CHAR(10) + '  ' + QUOTENAME(c.name) + ' ' + y.name + CASE"
                + " WHEN y.name IN ('varchar','char','varbinary') THEN '(' + CASE c.max_length WHEN -1 THEN 'max'"
                + " ELSE CAST(c.max_length AS varchar) END + ')' WHEN y.name IN ('nvarchar','nchar') THEN '('"
                + " + CASE c.max_length WHEN -1 THEN 'max' ELSE CAST(c.max_length / 2 AS varchar) END + ')'"
                + " WHEN y.name IN ('decimal','numeric') THEN '(' + CAST(c.precision AS varchar) + ','"
                + " + CAST(c.scale AS varchar) + ')' ELSE '' END FROM sys.columns c JOIN sys.types y"
                + " ON y.user_type_id = c.user_type_id WHERE c.object_id = t.object_id ORDER BY c.column_id"
                + " FOR XML PATH(''), TYPE).value('.', 'nvarchar(max)'), 1, 2, '')";
        return "SELECT 'CREATE EXTERNAL TABLE ' + QUOTENAME(s.name) + '.' + QUOTENAME(t.name) + ' (' + CHAR(10) + "
                + list + " + CHAR(10) + ') WITH (DATA_SOURCE = ' + QUOTENAME(d.name)"
                + " + ISNULL(', LOCATION = ''' + REPLACE(t.location, '''', '''''') + '''', '')"
                + " + ISNULL(', FILE_FORMAT = ' + QUOTENAME(f.name), '') + ');' FROM sys.external_tables t"
                + " JOIN sys.schemas s ON s.schema_id = t.schema_id"
                + " JOIN sys.external_data_sources d ON d.data_source_id = t.data_source_id"
                + " LEFT JOIN sys.external_file_formats f ON f.file_format_id = t.file_format_id WHERE t.object_id ="
                + " OBJECT_ID(" + literal(name(r)) + ")";
    }

    static String create(Map<String, String> f) {
        String list = columns(f.get("columns")).stream().map(c -> "  " + bracketed(c[0]) + " " + c[1])
                .collect(Collectors.joining(",\n"));
        return "CREATE EXTERNAL TABLE " + bracketed(need(f, "name")) + " (\n" + list + "\n) WITH (DATA_SOURCE = "
                + bracketed(need(f, "source")) + ", LOCATION = " + literal(need(f, "file")) + ", FILE_FORMAT = "
                + bracketed(need(f, "format")) + ", REJECT_TYPE = VALUE, REJECT_VALUE = 0)";
    }
}
