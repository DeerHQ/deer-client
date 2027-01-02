package deer.client.driver.sqlserver;

import static deer.client.db.admin.ToolText.*;

import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ServerProcedure;
import deer.client.db.admin.ServerProcedure.Kind;
import deer.client.db.admin.ServerProcedure.Step;
import deer.client.db.admin.ToolText;
import java.util.ArrayList;
import java.util.List;

/** Il gruppo di disponibilità creato in un passo solo sui due server. */
final class SqlServerAvailabilityPlan {
    private SqlServerAvailabilityPlan() {}

    static ServerProcedure plan(SqlServerPlugin plugin) {
        return new ServerProcedure("ag.plan", AG_PLAN.text(), AG_PLAN_NOTE.text(),
                List.of(ROLE_PRIMARY.text(), ROLE_SECONDARY.text()),
                List.of(field(GROUP, false), field(DATABASE, false), field(PRIMARY, false),
                        field(PRIMARY_URL, false), field(REPLICA, false), field(REPLICA_URL, false),
                        field(CLUSTER_OPT, true), field(PORT_OPT, true), field(SEED_FOLDER_OPT, true)),
                v -> steps(plugin, v));
    }

    private static InstanceAction.Field field(ToolText label, boolean optional) {
        return new InstanceAction.Field(label.text(), false, optional);
    }

    static List<Step> steps(SqlServerPlugin plugin, List<String> v) {
        String group = plugin.quoteIdentifier(v.get(0));
        String database = v.get(1);
        String db = plugin.quoteIdentifier(database);
        String cluster = v.get(6).isBlank() ? "" : SqlServerAvailability.oneOf(v.get(6), "WSFC", "EXTERNAL", "NONE");
        long port = v.get(7).isBlank() ? 5022 : SqlServerAvailability.number(v.get(7));
        String folder = v.get(8).strip();
        boolean backup = !folder.isEmpty();
        List<Step> steps = new ArrayList<>();
        steps.add(new Step(0, STEP_VERSION_READ.text(), Kind.READ,
                "SELECT CAST(SERVERPROPERTY('ProductMajorVersion') AS int) AS MAJOR", "", ""));
        for (int role = 0; role < 2; role++) {
            steps.add(check(role, STEP_HADR, "SELECT 'IsHadrEnabled = 0' WHERE "
                    + "ISNULL(CAST(SERVERPROPERTY('IsHadrEnabled') AS int), 0) <> 1"));
            steps.add(check(role, STEP_EDITION, "SELECT CAST(SERVERPROPERTY('Edition') AS nvarchar(128)) "
                    + "WHERE CAST(SERVERPROPERTY('Edition') AS nvarchar(128)) LIKE N'Express%' "
                    + "OR CAST(SERVERPROPERTY('Edition') AS nvarchar(128)) LIKE N'Web%'"));
            steps.add(check(role, STEP_PERMISSION, "SELECT SUSER_SNAME() WHERE "
                    + "ISNULL(HAS_PERMS_BY_NAME(NULL, NULL, 'ALTER ANY AVAILABILITY GROUP'), 0) <> 1"));
            steps.add(check(role, STEP_NAME, "SELECT @@SERVERNAME WHERE @@SERVERNAME <> "
                    + n(v.get(role == 0 ? 2 : 4))));
            if (cluster.isEmpty() || cluster.equals("WSFC")) {
                steps.add(check(role, STEP_CLUSTER, "SELECT 'cluster' WHERE NOT EXISTS "
                        + "(SELECT 1 FROM sys.dm_hadr_cluster)"));
            }
            if (backup) {
                steps.add(check(role, STEP_FOLDER, folder(folder)));
            }
        }
        steps.add(check(0, STEP_RECOVERY, "SELECT recovery_model_desc FROM sys.databases WHERE name = "
                + n(database) + " AND recovery_model_desc <> 'FULL' UNION ALL SELECT N'?' WHERE DB_ID("
                + n(database) + ") IS NULL"));
        steps.add(check(0, STEP_BACKUP, "SELECT 'backup' WHERE NOT EXISTS (SELECT 1 FROM msdb.dbo.backupset "
                + "WHERE database_name = " + n(database) + " AND type = 'D')"));
        steps.add(check(1, STEP_VERSION, "SELECT CAST(SERVERPROPERTY('ProductMajorVersion') AS int) WHERE "
                + "CAST(SERVERPROPERTY('ProductMajorVersion') AS int) < CAST('" + ServerProcedure.LAST + "' AS int)"));
        steps.add(check(1, STEP_FREE, "SELECT name FROM sys.databases WHERE name = " + n(database)
                + " AND replica_id IS NULL AND state_desc <> 'RESTORING'"));
        if (!backup) {
            steps.add(new Step(0, STEP_PATH_READ.text(), Kind.READ, "SELECT TOP 1 LEFT(physical_name, "
                    + "LEN(physical_name) - PATINDEX('%[\\/]%', REVERSE(physical_name))) FROM sys.master_files "
                    + "WHERE database_id = DB_ID(" + n(database) + ") AND type = 0", "", ""));
            steps.add(check(1, STEP_PATH, folder(ServerProcedure.LAST)));
        }
        for (int role = 0; role < 2; role++) {
            steps.add(new Step(role, STEP_ENDPOINT.text(), Kind.RUN,
                    "CREATE ENDPOINT [Hadr_endpoint] STATE = STARTED AS TCP (LISTENER_PORT = " + port
                            + ") FOR DATABASE_MIRRORING (ROLE = ALL, AUTHENTICATION = WINDOWS NEGOTIATE, "
                            + "ENCRYPTION = REQUIRED ALGORITHM AES);",
                    "SELECT 1 FROM sys.database_mirroring_endpoints", "DROP ENDPOINT [Hadr_endpoint];"));
        }
        String exists = "SELECT 1 FROM sys.availability_groups WHERE name = " + n(v.get(0));
        String joined = "SELECT 1 FROM sys.databases WHERE name = " + n(database) + " AND replica_id IS NOT NULL";
        String with = cluster.isEmpty() ? "" : " WITH (CLUSTER_TYPE = " + cluster + ")";
        String seeding = backup ? "MANUAL" : "AUTOMATIC";
        steps.add(new Step(0, STEP_CREATE.text(), Kind.RUN, "CREATE AVAILABILITY GROUP " + group + with
                + " FOR DATABASE " + db + " REPLICA ON " + replica(v.get(2), v.get(3), seeding) + ", "
                + replica(v.get(4), v.get(5), seeding) + ";", exists, "DROP AVAILABILITY GROUP " + group + ";"));
        steps.add(new Step(1, STEP_JOIN.text(), Kind.RUN, "ALTER AVAILABILITY GROUP " + group + " JOIN" + with
                + ";", exists, "DROP AVAILABILITY GROUP " + group + ";"));
        if (backup) {
            String full = n(folder + "\\" + database + "_ag.bak");
            String log = n(folder + "\\" + database + "_ag.trn");
            steps.add(new Step(0, STEP_BACKUP_NOW.text(), Kind.RUN, "BACKUP DATABASE " + db + " TO DISK = "
                    + full + " WITH COPY_ONLY, INIT;", joined, ""));
            steps.add(new Step(0, STEP_BACKUP_NOW.text(), Kind.RUN, "BACKUP LOG " + db + " TO DISK = " + log
                    + " WITH INIT;", joined, ""));
            steps.add(new Step(1, STEP_RESTORE.text(), Kind.RUN, "RESTORE DATABASE " + db + " FROM DISK = " + full
                    + " WITH NORECOVERY;", "SELECT 1 FROM sys.databases WHERE name = " + n(database),
                    "DROP DATABASE " + db + ";"));
            steps.add(new Step(1, STEP_RESTORE.text(), Kind.RUN, "RESTORE LOG " + db + " FROM DISK = " + log
                    + " WITH NORECOVERY;", joined, ""));
            steps.add(new Step(1, STEP_ADD_DB.text(), Kind.RUN, "ALTER DATABASE " + db
                    + " SET HADR AVAILABILITY GROUP = " + group + ";", joined, ""));
        } else {
            steps.add(new Step(1, STEP_ADD_DB.text(), Kind.RUN, "ALTER AVAILABILITY GROUP " + group
                    + " GRANT CREATE ANY DATABASE;", joined, ""));
        }
        return steps;
    }

    private static Step check(int role, ToolText title, String sql) {
        return new Step(role, title.text(), Kind.CHECK, sql, "", "");
    }

    static String folder(String path) {
        return "SELECT " + n(path) + " WHERE ISNULL((SELECT file_is_a_directory FROM sys.dm_os_file_exists("
                + n(path) + ")), 0) <> 1";
    }

    private static String replica(String server, String url, String seeding) {
        return n(server) + " WITH (ENDPOINT_URL = " + n(url) + ", AVAILABILITY_MODE = SYNCHRONOUS_COMMIT, "
                + "FAILOVER_MODE = MANUAL, SEEDING_MODE = " + seeding + ")";
    }

    private static String n(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }
}
