package deer.client.driver.sqlserver;

import static deer.client.db.admin.WorkText.*;

import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ServerPanel;
import deer.client.db.admin.ServerView;
import deer.client.db.admin.UpgradeCheck;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Ciò che può smettere di funzionare con una versione nuova o sul servizio in cloud. */
final class SqlServerUpgrade {
    static final String PREFIX = "ms.upgrade.";
    static final String AZURE = "azure";
    static final List<String> TARGETS = List.of("2019", "2022", "2025", AZURE);

    private static final String SOURCE = "Microsoft Learn: Database Engine discontinued and deprecated features";

    /** Un uso nel codice: blocca o è deprecato; {@code cloud} se vale solo sul servizio. */
    record Code(String feature, String like, boolean blocks, boolean cloud, String fix) {}

    static final List<Code> CODE = List.of(
            new Code("SP_DBOPTION", "%sp[_]dboption%", true, false, "ALTER DATABASE SET"),
            new Code("OUTER JOIN =*", "%=* %", true, false, "RIGHT OUTER JOIN"),
            new Code("COMPUTE BY", "%COMPUTE BY %", true, false, "GROUP BY ROLLUP"),
            new Code("FASTFIRSTROW", "%FASTFIRSTROW%", true, false, "OPTION (FAST 1)"),
            new Code("SP_ADDLOGIN", "%sp[_]addlogin%", false, false, "CREATE LOGIN"),
            new Code("SP_ADDUSER", "%sp[_]adduser%", false, false, "CREATE USER"),
            new Code("SYSPROCESSES", "%sysprocesses%", false, false, "sys.dm_exec_sessions"),
            new Code("SET ROWCOUNT", "%SET ROWCOUNT %", false, false, "TOP"),
            new Code("DBCC DBREINDEX", "%DBREINDEX%", false, false, "ALTER INDEX REBUILD"),
            new Code("DBCC INDEXDEFRAG", "%INDEXDEFRAG%", false, false, "ALTER INDEX REORGANIZE"),
            new Code("XP_CMDSHELL", "%xp[_]cmdshell%", true, true, "-"),
            new Code("OPENQUERY", "%OPENQUERY%", true, true, "External tables"),
            new Code("OPENDATASOURCE", "%OPENDATASOURCE%", true, true, "External tables"),
            new Code("BULK INSERT", "%BULK INSERT %", false, true, "Azure Blob Storage"));

    private SqlServerUpgrade() {}

    static ServerPanel panel() {
        List<ServerView> views = new ArrayList<>();
        for (String target : TARGETS) {
            views.add(new ServerView(PREFIX + target,
                    UPGRADE_TARGET.text(target.equals(AZURE) ? "Azure SQL Database" : target),
                    String.join(" UNION ALL ", checks(PREFIX + target).stream().map(UpgradeCheck::sql).toList()),
                    PERMISSION.text()));
        }
        return new ServerPanel("upgrade", UPGRADE.text(), views);
    }

    static List<UpgradeCheck> checks(String viewId) {
        if (!viewId.startsWith(PREFIX) || !TARGETS.contains(viewId.substring(PREFIX.length()))) {
            return List.of();
        }
        boolean cloud = viewId.endsWith(AZURE);
        List<UpgradeCheck> out = new ArrayList<>();
        for (Code c : CODE) {
            if (cloud || !c.cloud()) {
                out.add(module(c.blocks() ? "BLOCK" : "CHANGE", c.feature(), c.fix(),
                        "m.definition LIKE N'" + c.like() + "'",
                        "PATINDEX(N'" + c.like() + "', m.definition)"));
            }
        }
        add(out, "BLOCK", "COMPATIBILITY LEVEL", "NULL", "name", "'DATABASE'", "ALTER DATABASE SET COMPATIBILITY_LEVEL",
                "sys.databases WHERE database_id = DB_ID() AND compatibility_level < 100");
        add(out, "CHANGE", "LEGACY DATA TYPE", "OBJECT_SCHEMA_NAME(c.object_id)", "OBJECT_NAME(c.object_id)",
                "'COLUMN ' + c.name", "varchar(max) / varbinary(max)",
                "sys.columns c JOIN sys.tables t ON t.object_id = c.object_id "
                        + "WHERE c.system_type_id IN (34, 35, 99)");
        add(out, "CHANGE", "DEPRECATED PARAMETER", "NULL", "name", "'PARAMETER'", "sp_configure",
                "sys.configurations WHERE name IN ('priority boost', 'lightweight pooling') AND value_in_use <> 0");
        add(out, "NOT_CHECKED", "ENCRYPTED CODE", "OBJECT_SCHEMA_NAME(m.object_id)", "OBJECT_NAME(m.object_id)",
                "'MODULE'", "-", "sys.sql_modules m WHERE m.definition IS NULL");
        out.add(module("NOT_CHECKED", "DYNAMIC SQL", "-",
                "(m.definition LIKE N'%sp[_]executesql%' OR m.definition LIKE N'%EXEC (%' "
                        + "OR m.definition LIKE N'%EXEC(%')", "NULL"));
        if (cloud) {
            add(out, "BLOCK", "CLR ASSEMBLY", "NULL", "name", "'ASSEMBLY'", "T-SQL",
                    "sys.assemblies WHERE is_user_defined = 1");
            add(out, "BLOCK", "FILESTREAM", "NULL", "name", "'FILE'", "Azure Blob Storage",
                    "sys.database_files WHERE type = 2");
            add(out, "BLOCK", "LINKED SERVER", "NULL", "name", "'SERVER'", "External tables",
                    "sys.servers WHERE is_linked = 1");
            add(out, "NOT_CHECKED", "SQL AGENT JOBS", "NULL", "DB_NAME()", "'DATABASE'", "Elastic jobs",
                    "sys.databases WHERE database_id = DB_ID()");
        }
        return out;
    }

    private static UpgradeCheck module(String severity, String feature, String fix, String where, String position) {
        String line = position.equals("NULL") ? "NULL" : "CAST((DATALENGTH(LEFT(m.definition, " + position
                + ")) - DATALENGTH(REPLACE(LEFT(m.definition, " + position + "), NCHAR(10), N''))) / 2 + 1 AS varchar(20))";
        return new UpgradeCheck(feature, "SELECT " + head(severity) + " AS severity, OBJECT_SCHEMA_NAME(m.object_id) "
                + "AS owner, OBJECT_NAME(m.object_id) AS name, 'MODULE' AS type, " + line + " AS line, '" + feature
                + "' AS feature, '" + fix + "' AS replacement, '" + SOURCE
                + "' AS source FROM sys.sql_modules m WHERE " + where);
    }

    private static String head(String severity) {
        return "'" + severity + "'";
    }

    private static void add(List<UpgradeCheck> out, String severity, String feature, String owner, String name,
            String type, String fix, String from) {
        out.add(new UpgradeCheck(feature, "SELECT " + head(severity) + " AS severity, " + owner + " AS owner, " + name
                + " AS name, " + type + " AS type, NULL AS line, '" + feature + "' AS feature, '" + fix
                + "' AS replacement, '" + SOURCE + "' AS source FROM " + from));
    }

    static List<InstanceAction> actions(SqlServerPlugin plugin) {
        return List.of(new InstanceAction("app.source", OPEN_SOURCE.text(), APEX_NOTE.text(), true, List.of(), null,
                row -> row.get("LINE") == null || row.get("LINE").isEmpty() ? Optional.of(NO_LINE.text())
                        : Optional.empty(),
                (row, v) -> List.of(AdminStatement.of("SELECT definition FROM sys.sql_modules WHERE object_id = "
                        + "OBJECT_ID(" + plugin.stringLiteral(plugin.quoteIdentifier(row.get("OWNER")) + "."
                                + plugin.quoteIdentifier(row.get("NAME"))) + ")")), true));
    }
}
