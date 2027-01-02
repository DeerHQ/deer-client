package deer.client.driver.sqlserver;

import static deer.client.db.catalog.CatalogSql.need;
import static deer.client.db.catalog.CatalogSql.one;

import deer.client.db.admin.AdminStatement;
import deer.client.db.catalog.CatalogSql;
import deer.client.db.catalog.ServerCatalogs;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Il catalogo SSISDB dei pacchetti di integrazione. I valori sensibili non si leggono mai. */
final class SqlServerPackageCatalog implements ServerCatalogs {

    @Override
    public String id() {
        return "packages";
    }

    @Override
    public boolean previews(String action) {
        return action.equals("deploy");
    }

    @Override
    public String previewSql(String action, Map<String, String> row, Map<String, String> form) {
        return SqlServerIspac.differences(need(form, "ispac"), row.get("name"), need(form, "project"));
    }

    @Override
    public List<Page> pages() {
        String projects = " FROM SSISDB.catalog.projects p JOIN SSISDB.catalog.folders f ON f.folder_id = p.folder_id";
        return List.of(
                new Page("folders", "SELECT name, description, created_by_name, created_time"
                        + " FROM SSISDB.catalog.folders ORDER BY name", List.of(),
                        List.of(new Action("newFolder", false, List.of(Field.text("name")),
                                (r, f) -> one("EXEC SSISDB.catalog.create_folder @folder_name = " + n(need(f, "name")))),
                                new Action("deploy", true, List.of(Field.text("project"),
                                        Field.of("ispac", FieldType.FILE)), (r, f) -> deploy(r.get("name"), f)),
                                new Action("newEnvironment", true, List.of(Field.text("name")),
                                        (r, f) -> one("EXEC SSISDB.catalog.create_environment @folder_name = "
                                                + n(r.get("name")) + ", @environment_name = " + n(need(f, "name")))),
                                new Action("drop", true, List.of(), (r, f) -> one(
                                        "EXEC SSISDB.catalog.delete_folder @folder_name = " + n(r.get("name")))))),
                new Page("projects", "SELECT f.name AS folder, p.name AS project, p.deployed_by_name,"
                        + " p.last_deployed_time, p.object_version_lsn AS version, p.project_id" + projects
                        + " ORDER BY 1, 2",
                        List.of(Detail.rows("versions", r -> "SELECT object_version_lsn AS version, created_by,"
                                + " created_time, restored_by, last_restored_time FROM SSISDB.catalog.object_versions"
                                + " WHERE object_type = 20 AND object_id = " + number(r.get("project_id"))
                                + " ORDER BY created_time DESC"),
                                Detail.rows("parameters", r -> "SELECT object_name, parameter_name, data_type,"
                                        + " required, sensitive, CASE WHEN sensitive = 1 THEN N'********' ELSE"
                                        + " CAST(design_default_value AS nvarchar(4000)) END AS design_value,"
                                        + " value_type, referenced_variable_name FROM SSISDB.catalog.object_parameters"
                                        + " WHERE project_id = " + number(r.get("project_id")) + " ORDER BY 1, 2"),
                                Detail.rows("references", r -> "SELECT reference_id, environment_folder_name,"
                                        + " environment_name FROM SSISDB.catalog.environment_references"
                                        + " WHERE project_id = " + number(r.get("project_id")))),
                        List.of(new Action("newReference", true, List.of(Field.text("environment"),
                                Field.text("environmentFolder")), SqlServerPackageCatalog::reference),
                                new Action("restoreVersion", true, List.of(Field.text("version")),
                                (r, f) -> one("EXEC SSISDB.catalog.restore_project @folder_name = "
                                        + n(r.get("folder")) + ", @project_name = " + n(r.get("project"))
                                        + ", @object_version_lsn = " + number(need(f, "version")))),
                                new Action("drop", true, List.of(), (r, f) -> one(
                                        "EXEC SSISDB.catalog.delete_project @folder_name = " + n(r.get("folder"))
                                                + ", @project_name = " + n(r.get("project")))))),
                new Page("packages", "SELECT f.name AS folder, p.name AS project, k.name AS package,"
                        + " k.version_major, k.version_minor" + projects
                        + " JOIN SSISDB.catalog.packages k ON k.project_id = p.project_id ORDER BY 1, 2, 3", List.of(),
                        List.of(new Action("execute", true, List.of(Field.text("reference"),
                                Field.of("values", FieldType.MULTILINE), Field.text("sensitiveName"),
                                Field.of("sensitiveValue", FieldType.PASSWORD)), SqlServerPackageCatalog::execute),
                                new Action("newJob", true, List.of(Field.text("name"), Field.text("reference")),
                                        SqlServerPackageCatalog::job))),
                new Page("environments", "SELECT f.name AS folder, e.name AS environment, e.environment_id"
                        + " FROM SSISDB.catalog.environments e JOIN SSISDB.catalog.folders f"
                        + " ON f.folder_id = e.folder_id ORDER BY 1, 2",
                        List.of(Detail.rows("variables", r -> "SELECT name, type, sensitive, CASE WHEN sensitive = 1"
                                + " THEN N'********' ELSE CAST(value AS nvarchar(4000)) END AS value"
                                + " FROM SSISDB.catalog.environment_variables WHERE environment_id = "
                                + number(r.get("environment_id")) + " ORDER BY name")),
                        List.of(new Action("newVariable", true, List.of(Field.text("name"),
                                Field.choice("type", "String", "Int32", "Int64", "Boolean", "DateTime", "Decimal",
                                        "Double"), Field.text("value"),
                                Field.of("sensitiveValue", FieldType.PASSWORD)), SqlServerPackageCatalog::variable),
                                new Action("drop", true, List.of(), (r, f) -> one(
                                "EXEC SSISDB.catalog.delete_environment @folder_name = " + n(r.get("folder"))
                                        + ", @environment_name = " + n(r.get("environment")))))),
                new Page("executions", "SELECT TOP 500 execution_id, folder_name, project_name, package_name,"
                        + " CASE status WHEN 1 THEN 'created' WHEN 2 THEN 'running' WHEN 3 THEN 'canceled'"
                        + " WHEN 4 THEN 'failed' WHEN 5 THEN 'pending' WHEN 6 THEN 'ended unexpectedly'"
                        + " WHEN 7 THEN 'succeeded' WHEN 8 THEN 'stopping' WHEN 9 THEN 'completed' END AS status,"
                        + " start_time, end_time, executed_as_name FROM SSISDB.catalog.executions"
                        + " ORDER BY execution_id DESC",
                        List.of(Detail.rows("messages", r -> "SELECT TOP 2000 message_time, event_name,"
                                + " message_source_name AS component, subcomponent_name, message"
                                + " FROM SSISDB.catalog.event_messages WHERE operation_id = "
                                + number(r.get("execution_id")) + " ORDER BY CASE WHEN event_name = 'OnError' THEN 0"
                                + " ELSE 1 END, message_time, event_message_id"),
                                Detail.rows("durations", r -> "SELECT e.executable_name, e.package_path,"
                                        + " s.execution_duration AS milliseconds, s.execution_result"
                                        + " FROM SSISDB.catalog.executable_statistics s"
                                        + " JOIN SSISDB.catalog.executables e ON e.executable_id = s.executable_id"
                                        + " AND e.execution_id = s.execution_id WHERE s.execution_id = "
                                        + number(r.get("execution_id")) + " ORDER BY s.execution_duration DESC")),
                        List.of(new Action("stop", true, List.of(), (r, f) -> one(
                                "EXEC SSISDB.catalog.stop_operation @operation_id = "
                                        + number(r.get("execution_id")))))));
    }

    private static String n(String text) {
        return "N" + CatalogSql.literal(text);
    }

    private static long number(String text) {
        return Long.parseLong(text.strip());
    }

    /** Il contenuto del file sta nell'istruzione eseguita ma non in quella mostrata. */
    private static List<AdminStatement> deploy(String folder, Map<String, String> f) {
        String hex = need(f, "ispac");
        String head = "DECLARE @project varbinary(max) = ";
        String tail = ";\nEXEC SSISDB.catalog.deploy_project @folder_name = " + n(folder) + ", @project_name = "
                + n(need(f, "project")) + ", @project_stream = @project";
        return List.of(new AdminStatement(head + "0x" + hex + tail, head + "0x…" + tail, List.of(hex)));
    }

    static List<AdminStatement> execute(Map<String, String> r, Map<String, String> f) {
        String reference = f.get("reference").isBlank() ? "" : ", @reference_id = " + number(f.get("reference"));
        StringBuilder sql = new StringBuilder("DECLARE @id bigint;\nEXEC SSISDB.catalog.create_execution"
                + " @folder_name = " + n(r.get("folder")) + ", @project_name = " + n(r.get("project"))
                + ", @package_name = " + n(r.get("package")) + reference + ", @execution_id = @id OUTPUT;");
        for (String line : f.get("values").split("\\R")) {
            if (line.isBlank()) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                throw new IllegalArgumentException(line);
            }
            sql.append(parameter(line.substring(0, eq).strip(), n(line.substring(eq + 1))));
        }
        String end = "\nEXEC SSISDB.catalog.start_execution @id";
        String name = f.get("sensitiveName").strip();
        if (name.isEmpty()) {
            return one(sql + end);
        }
        return CatalogSql.secret(value -> sql + parameter(name, "N" + value) + end, need(f, "sensitiveValue"));
    }

    private static String parameter(String name, String value) {
        return "\nEXEC SSISDB.catalog.set_execution_parameter_value @id, @object_type = 30, @parameter_name = "
                + n(name) + ", @parameter_value = " + value + ";";
    }

    /** Una variabile di ambiente; con il valore sensibile il testo mostrato lo tace. */
    static List<AdminStatement> variable(Map<String, String> r, Map<String, String> f) {
        String type = f.get("type");
        String cast = switch (type) {
            case "Int32" -> "int";
            case "Int64" -> "bigint";
            case "Boolean" -> "bit";
            case "DateTime" -> "datetime";
            case "Decimal" -> "decimal(38, 18)";
            case "Double" -> "float";
            default -> "";
        };
        boolean sensitive = !f.get("sensitiveValue").isEmpty();
        String head = "EXEC SSISDB.catalog.create_environment_variable @folder_name = " + n(r.get("folder"))
                + ", @environment_name = " + n(r.get("environment")) + ", @variable_name = " + n(need(f, "name"))
                + ", @data_type = " + n(type) + ", @sensitive = " + (sensitive ? 1 : 0) + ", @value = @value";
        java.util.function.UnaryOperator<String> sql = literal -> "DECLARE @value "
                + (cast.isEmpty() ? "nvarchar(4000)" : cast) + " = " + literal + ";\n" + head;
        return sensitive ? CatalogSql.secret(v -> sql.apply("N" + v), f.get("sensitiveValue"))
                : one(sql.apply(n(f.get("value"))));
    }

    static List<AdminStatement> reference(Map<String, String> r, Map<String, String> f) {
        String folder = f.get("environmentFolder").strip();
        String other = folder.isEmpty() || folder.equals(r.get("folder")) ? ", @reference_type = 'R'"
                : ", @reference_type = 'A', @environment_folder_name = " + n(folder);
        return one("DECLARE @id bigint;\nEXEC SSISDB.catalog.create_environment_reference @folder_name = "
                + n(r.get("folder")) + ", @project_name = " + n(r.get("project")) + ", @environment_name = "
                + n(need(f, "environment")) + other + ", @reference_id = @id OUTPUT");
    }

    static List<AdminStatement> job(Map<String, String> r, Map<String, String> f) {
        String path = "\\SSISDB\\" + r.get("folder") + "\\" + r.get("project") + "\\" + r.get("package");
        String reference = f.get("reference").isBlank() ? "" : " /ENVREFERENCE " + number(f.get("reference"));
        String name = n(need(f, "name"));
        List<String> sql = new ArrayList<>();
        sql.add("EXEC msdb.dbo.sp_add_job @job_name = " + name);
        sql.add("DECLARE @command nvarchar(max) = " + n("/ISSERVER \"\\\"" + path + "\\\"\" /SERVER \"\\\"")
                + " + @@SERVERNAME + " + n("\\\"\"" + reference) + ";\nEXEC msdb.dbo.sp_add_jobstep @job_name = " + name
                + ", @step_name = N'SSIS', @subsystem = N'SSIS', @command = @command");
        sql.add("EXEC msdb.dbo.sp_add_jobserver @job_name = " + name);
        return AdminStatement.of(sql);
    }
}
