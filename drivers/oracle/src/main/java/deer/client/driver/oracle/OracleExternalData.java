package deer.client.driver.oracle;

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

/** Directory, tabelle esterne e credenziali di Oracle. */
final class OracleExternalData implements ServerCatalogs {

    @Override
    public String id() {
        return "external";
    }

    @Override
    public String missingSql(String action) {
        String privilege = switch (action) {
            case "newExternalTable" -> "CREATE TABLE";
            case "newDirectory" -> "CREATE ANY DIRECTORY";
            case "newCredential" -> "CREATE CREDENTIAL";
            default -> "";
        };
        return privilege.isEmpty() ? "" : CatalogSql.missing(" FROM DUAL", privilege,
                "NOT EXISTS (SELECT 1 FROM SESSION_PRIVS WHERE PRIVILEGE = '" + privilege + "')");
    }

    @Override
    public String columnType(String kind) {
        return switch (kind) {
            case "INTEGER" -> "NUMBER(19)";
            case "DECIMAL" -> "NUMBER";
            case "DATE" -> "DATE";
            case "TIMESTAMP" -> "TIMESTAMP";
            default -> "VARCHAR2(4000)";
        };
    }

    @Override
    public List<Page> pages() {
        return List.of(
                new Page("externalTables", "SELECT OWNER, TABLE_NAME, TYPE_NAME, DEFAULT_DIRECTORY_NAME, REJECT_LIMIT, ACCESS_PARAMETERS"
                        + " FROM ALL_EXTERNAL_TABLES ORDER BY OWNER, TABLE_NAME",
                        List.of(Detail.rows("preview", r -> "SELECT * FROM " + name(r) + " FETCH FIRST 50 ROWS ONLY"),
                                Detail.rows("count", r -> "SELECT COUNT(*) AS N FROM " + name(r)),
                                Detail.readText("logFile", r -> file(r, "LOGFILE", ".log")),
                                Detail.readText("badFile", r -> file(r, "BADFILE", ".bad")),
                                Detail.readText("ddl", r -> "SELECT DBMS_METADATA.GET_DDL('TABLE', "
                                        + literal(r.get("TABLE_NAME")) + ", " + literal(r.get("OWNER"))
                                        + ") AS DDL FROM DUAL")),
                        List.of(new Action("newExternalTable", false,
                                List.of(Field.text("name"), Field.text("directory"), Field.text("file"),
                                        Field.text("delimiter", ","), Field.of("columns", FieldType.COLUMNS)),
                                (r, f) -> one(create(f))),
                                new Action("gatherStats", true, List.of(), (r, f) -> one(
                                        "BEGIN DBMS_STATS.GATHER_TABLE_STATS(" + literal(quoted(r.get("OWNER")))
                                                + ", " + literal(quoted(r.get("TABLE_NAME"))) + "); END;")),
                                new Action("dropTable", true, List.of(),
                                        (r, f) -> one("DROP TABLE " + name(r))))),
                new Page("formats", "SELECT OWNER, TABLE_NAME, TYPE_NAME AS ACCESS_DRIVER, ACCESS_PARAMETERS"
                        + " FROM ALL_EXTERNAL_TABLES ORDER BY OWNER, TABLE_NAME",
                        List.of(Detail.script("ddl", r -> "TYPE " + r.get("ACCESS_DRIVER") + "\nACCESS PARAMETERS (\n"
                                + r.get("ACCESS_PARAMETERS") + "\n)")), List.of()),
                new Page("directories", "SELECT DIRECTORY_NAME, DIRECTORY_PATH FROM ALL_DIRECTORIES ORDER BY 1",
                        List.of(Detail.script("ddl", r -> "CREATE OR REPLACE DIRECTORY "
                                + quoted(r.get("DIRECTORY_NAME")) + " AS " + literal(r.get("DIRECTORY_PATH")) + ";")),
                        List.of(new Action("newDirectory", false, List.of(Field.text("name"), Field.text("path")),
                                (r, f) -> one("CREATE DIRECTORY " + need(f, "name") + " AS "
                                        + literal(need(f, "path")))),
                                new Action("drop", true, List.of(), (r, f) -> one("DROP DIRECTORY "
                                        + quoted(r.get("DIRECTORY_NAME")))))),
                new Page("credentials", "SELECT OWNER, CREDENTIAL_NAME, USERNAME, ENABLED FROM ALL_CREDENTIALS"
                        + " ORDER BY 1, 2",
                        List.of(Detail.script("ddl", r -> "BEGIN DBMS_CREDENTIAL.CREATE_CREDENTIAL("
                                + literal(r.get("CREDENTIAL_NAME")) + ", " + literal(r.get("USERNAME"))
                                + ", '<password>'); END;")),
                        List.of(new Action("newCredential", false, List.of(Field.text("name"), Field.text("user"),
                                Field.of("password", FieldType.PASSWORD)),
                                (r, f) -> secret(p -> "BEGIN DBMS_CREDENTIAL.CREATE_CREDENTIAL("
                                        + literal(need(f, "name")) + ", " + literal(need(f, "user")) + ", " + p
                                        + "); END;", need(f, "password"))),
                                new Action("drop", true, List.of(), (r, f) -> one(
                                        "BEGIN DBMS_CREDENTIAL.DROP_CREDENTIAL(" + literal(r.get("OWNER") + "."
                                                + r.get("CREDENTIAL_NAME")) + "); END;")))));
    }

    private static String name(Map<String, String> r) {
        return quoted(r.get("OWNER")) + "." + quoted(r.get("TABLE_NAME"));
    }

    private static String file(Map<String, String> r, String clause, String suffix) {
        String[] at = fileOf(r.getOrDefault("ACCESS_PARAMETERS", ""), clause,
                r.get("DEFAULT_DIRECTORY_NAME"), r.get("TABLE_NAME") + suffix);
        return "SELECT TO_CLOB(BFILENAME(" + literal(at[0]) + ", " + literal(at[1]) + ")) AS CONTENT FROM DUAL";
    }

    /** La directory e il nome di {@code LOGFILE} o {@code BADFILE}, se i parametri li dicono. */
    static String[] fileOf(String parameters, String clause, String directory, String name) {
        var m = java.util.regex.Pattern
                .compile("(?i)\\b" + clause + "\\s+(?:(\\w+|\"[^\"]+\")\\s*:\\s*)?'([^']+)'").matcher(parameters);
        if (!m.find()) {
            return new String[] {directory, name};
        }
        String dir = m.group(1) == null ? directory : m.group(1).startsWith("\"") ? m.group(1).replace("\"", "")
                : m.group(1).toUpperCase(java.util.Locale.ROOT);
        return new String[] {dir, m.group(2)};
    }

    /** La tabella su file delimitato, con registro e scarto che portano il suo nome. */
    static String create(Map<String, String> f) {
        String name = need(f, "name").toUpperCase(java.util.Locale.ROOT);
        String list = columns(f.get("columns")).stream().map(c -> "  " + quoted(c[0]) + " " + c[1])
                .collect(Collectors.joining(",\n"));
        String fields = columns(f.get("columns")).stream().map(c -> quoted(c[0])
                + (c[1].startsWith("DATE") ? " CHAR DATE_FORMAT DATE MASK \"YYYY-MM-DD\""
                        : c[1].startsWith("TIMESTAMP") ? " CHAR DATE_FORMAT TIMESTAMP MASK \"YYYY-MM-DD HH24:MI:SS\""
                                : " CHAR(4000)"))
                .collect(Collectors.joining(",\n      "));
        return "CREATE TABLE " + quoted(name) + " (\n" + list + "\n)\nORGANIZATION EXTERNAL (\n"
                + "  TYPE ORACLE_LOADER\n  DEFAULT DIRECTORY " + need(f, "directory") + "\n"
                + "  ACCESS PARAMETERS (\n    RECORDS DELIMITED BY NEWLINE CHARACTERSET AL32UTF8 SKIP 1\n"
                + "    LOGFILE " + literal(name + ".log") + " BADFILE " + literal(name + ".bad") + "\n"
                + "    FIELDS TERMINATED BY " + literal(need(f, "delimiter"))
                + " OPTIONALLY ENCLOSED BY '\"'\n    MISSING FIELD VALUES ARE NULL (\n      " + fields + "))\n"
                + "  LOCATION (" + literal(need(f, "file")) + ")\n) REJECT LIMIT UNLIMITED";
    }
}
