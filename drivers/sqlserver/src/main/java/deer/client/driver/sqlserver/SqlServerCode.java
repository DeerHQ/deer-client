package deer.client.driver.sqlserver;

import static deer.client.db.admin.ToolKit.change;
import static deer.client.db.admin.ToolKit.query;
import static deer.client.db.admin.ToolKit.view;
import static deer.client.db.admin.ToolText.*;

import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ToolArea;
import java.util.List;
import java.util.Map;

/** Codice esterno nel server: assembly .NET, linguaggi e librerie. Nessuna azione allenta la sicurezza da sé. */
final class SqlServerCode {
    private SqlServerCode() {}

    static ToolArea area() {
        return new ToolArea("code", CODE.text(), List.of(
                view("code.assemblies", CODE_ASSEMBLIES, CODE_HELP, "SELECT a.name AS ASSEMBLY_NAME, "
                        + "a.permission_set_desc AS PERMISSION_SET, a.clr_name AS CLR_NAME, a.create_date AS CREATED, "
                        + "CASE WHEN a.clr_name LIKE '%publickeytoken=null%' THEN 'NO' ELSE 'YES' END AS STRONG_NAME, "
                        + "CASE WHEN EXISTS (SELECT 1 FROM sys.assembly_files f JOIN sys.trusted_assemblies t "
                        + "ON t.hash = HASHBYTES('SHA2_512', f.content) WHERE f.assembly_id = a.assembly_id) "
                        + "THEN 'YES' ELSE 'NO' END AS IN_TRUSTED_LIST FROM sys.assemblies a "
                        + "WHERE a.is_user_defined = 1 ORDER BY 1"),
                view("code.languages", CODE_LANGUAGES, CODE_HELP, "SELECT language AS LANGUAGE_NAME, "
                        + "(SELECT CAST(value_in_use AS int) FROM sys.configurations "
                        + "WHERE name = 'external scripts enabled') AS SCRIPTS_ENABLED FROM sys.external_languages"),
                view("code.libraries", CODE_LIBRARIES, CODE_HELP, "SELECT name AS LIBRARY_NAME, language AS LANGUAGE_NAME, "
                        + "scope_desc AS SCOPE FROM sys.external_libraries ORDER BY 1")));
    }

    static List<InstanceAction> actions(String viewId, SqlServerPlugin plugin) {
        return switch (viewId) {
            case "code.assemblies" -> List.of(
                    query("code.uses", CODE_USES, true, (r, v) -> "SELECT OBJECT_SCHEMA_NAME(m.object_id) AS schema_name, "
                            + "OBJECT_NAME(m.object_id) AS object_name, m.assembly_class, m.assembly_method "
                            + "FROM sys.assembly_modules m WHERE m.assembly_id = " + assemblyId(r) + "\n"
                            + "UNION ALL SELECT 'assembly', a.name, NULL, NULL FROM sys.assembly_references x "
                            + "JOIN sys.assemblies a ON a.assembly_id = x.assembly_id WHERE x.referenced_assembly_id = "
                            + assemblyId(r) + ";"),
                    change("code.function", CODE_FUNCTION, CODE_FUNCTION_NOTE, true, null, (r, v) -> List.of(
                            "CREATE FUNCTION " + plugin.quoteIdentifier(v.get(0)) + "." + plugin.quoteIdentifier(v.get(1))
                                    + " (" + v.get(2) + ") RETURNS " + v.get(3) + " AS EXTERNAL NAME "
                                    + plugin.quoteIdentifier(r.get("ASSEMBLY_NAME")) + "."
                                    + plugin.quoteIdentifier(v.get(4)) + "." + plugin.quoteIdentifier(v.get(5)) + ";"),
                            SCHEMA, CODE_NAME, CODE_PARAMETERS_OPT, CODE_RETURNS, CODE_CLASS, CODE_METHOD),
                    change("code.procedure", CODE_PROCEDURE, CODE_FUNCTION_NOTE, true, null, (r, v) -> List.of(
                            "CREATE PROCEDURE " + plugin.quoteIdentifier(v.get(0)) + "."
                                    + plugin.quoteIdentifier(v.get(1)) + " " + v.get(2) + " AS EXTERNAL NAME "
                                    + plugin.quoteIdentifier(r.get("ASSEMBLY_NAME")) + "."
                                    + plugin.quoteIdentifier(v.get(3)) + "." + plugin.quoteIdentifier(v.get(4)) + ";"),
                            SCHEMA, CODE_NAME, CODE_PARAMETERS_OPT, CODE_CLASS, CODE_METHOD),
                    change("code.drop", OBJECT_DROP, CODE_DROP_NOTE, true, "ASSEMBLY_NAME", (r, v) -> List.of(
                            "DROP ASSEMBLY " + plugin.quoteIdentifier(r.get("ASSEMBLY_NAME")) + ";")));
            case "code.languages" -> List.of(
                    query("code.test", CODE_TEST, true, (r, v) -> "EXEC sp_execute_external_script @language = N'"
                            + r.get("LANGUAGE_NAME").replace("'", "''") + "', @script = N'"
                            + (r.get("LANGUAGE_NAME").equalsIgnoreCase("python") ? "print(1)" : "print(\"ok\")") + "';"),
                    query("code.packages", CODE_PACKAGES, true, (r, v) -> packages(r.get("LANGUAGE_NAME"))),
                    change("code.enable", CODE_ENABLE, CODE_ENABLE_NOTE, false, null, (r, v) -> List.of(
                            "EXEC sp_configure 'external scripts enabled', 1; RECONFIGURE WITH OVERRIDE;")));
            default -> List.of();
        };
    }

    /** Le librerie con la versione, chieste al linguaggio: si apre nell'editor, non si scarica niente. */
    static String packages(String language) {
        String script = language.equalsIgnoreCase("python")
                ? "import pkg_resources, pandas\nOutputDataSet = pandas.DataFrame([(d.project_name, d.version) "
                        + "for d in pkg_resources.working_set])"
                : "OutputDataSet <- as.data.frame(installed.packages()[, c(''Package'', ''Version'')])";
        return "EXEC sp_execute_external_script @language = N'" + language.replace("'", "''") + "', @script = N'"
                + script + "'\nWITH RESULT SETS ((name nvarchar(200), version nvarchar(100)));";
    }

    private static String assemblyId(Map<String, String> row) {
        return "(SELECT assembly_id FROM sys.assemblies WHERE name = N'"
                + row.get("ASSEMBLY_NAME").replace("'", "''") + "')";
    }
}
