package deer.client.driver.sqlserver;

import static deer.client.db.admin.ToolText.*;

import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ServerProcedure;
import deer.client.db.admin.ServerProcedure.Kind;
import deer.client.db.admin.ServerProcedure.Step;
import deer.client.db.admin.ToolText;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Il log shipping sui due server: la configurazione in un passo e l'elenco dei log mancanti. */
final class SqlServerLogShippingPlans {
    private SqlServerLogShippingPlans() {}

    static List<ServerProcedure> plans(SqlServerPlugin plugin) {
        var roles = List.of(ROLE_PRIMARY.text(), ROLE_SECONDARY.text());
        var fields = new ArrayList<>(fields(DATABASE, SUBSCRIBER_DB, PRIMARY_SERVER_NAME, SECONDARY_SERVER_NAME,
                BACKUP_LOCAL, BACKUP_SHARE, COPY_FOLDER, RETENTION_HOURS, THRESHOLD_MINUTES, EVERY_MINUTES));
        fields.add(new InstanceAction.Field(MONITOR_OPT.text(), false, true));
        return List.of(
                new ServerProcedure("ls.plan", LS_PLAN.text(), LS_PLAN_NOTE.text(), roles, fields,
                        v -> setup(plugin, v)),
                new ServerProcedure("ls.missingplan", LS_MISSING_PLAN.text(), LS_MISSING_PLAN_NOTE.text(),
                        List.of(ROLE_SECONDARY.text(), ROLE_PRIMARY.text()), fields(SUBSCRIBER_DB),
                        v -> missing(v.get(0))));
    }

    private static List<InstanceAction.Field> fields(ToolText... labels) {
        return Arrays.stream(labels).map(l -> new InstanceAction.Field(l.text(), false)).toList();
    }

    static List<Step> setup(SqlServerPlugin plugin, List<String> v) {
        String database = v.get(0);
        String copy = v.get(1);
        String primary = v.get(2);
        String secondary = v.get(3);
        String local = v.get(4);
        String share = v.get(5);
        String target = v.get(6);
        long retention = SqlServerAvailability.number(v.get(7)) * 60;
        long threshold = SqlServerAvailability.number(v.get(8));
        long every = SqlServerAvailability.number(v.get(9));
        String monitor = v.get(10).isBlank() ? ""
                : ", @monitor_server = " + n(v.get(10).strip()) + ", @monitor_server_security_mode = 1";
        String full = n(share + "\\" + database + "_init.bak");
        List<Step> steps = new ArrayList<>();
        for (int role = 0; role < 2; role++) {
            steps.add(check(role, STEP_AGENT, "SELECT status_desc FROM sys.dm_server_services "
                    + "WHERE servicename LIKE N'SQL Server Agent%' AND status_desc <> N'Running'"));
        }
        steps.add(check(0, STEP_RECOVERY, "SELECT recovery_model_desc FROM sys.databases WHERE name = "
                + n(database) + " AND recovery_model_desc <> 'FULL' UNION ALL SELECT N'?' WHERE DB_ID("
                + n(database) + ") IS NULL"));
        steps.add(check(0, STEP_FOLDER, SqlServerAvailabilityPlan.folder(local)));
        steps.add(check(0, STEP_FOLDER, SqlServerAvailabilityPlan.folder(share)));
        steps.add(check(1, STEP_FOLDER, SqlServerAvailabilityPlan.folder(share)));
        steps.add(check(1, STEP_FOLDER, SqlServerAvailabilityPlan.folder(target)));
        String primaryConfigured = "SELECT 1 FROM msdb.dbo.log_shipping_primary_databases WHERE primary_database = "
                + n(database);
        String secondaryConfigured = "SELECT 1 FROM msdb.dbo.log_shipping_secondary_databases "
                + "WHERE secondary_database = " + n(copy);
        steps.add(new Step(0, STEP_LS_PRIMARY.text(), Kind.RUN,
                "EXEC master.dbo.sp_add_log_shipping_primary_database @database = " + n(database)
                        + ", @backup_directory = " + n(local) + ", @backup_share = " + n(share)
                        + ", @backup_job_name = " + n("LSBackup_" + database) + ", @backup_retention_period = "
                        + retention + ", @backup_threshold = " + threshold + monitor + ";\n"
                        + SqlServerLogShipping.schedule("LSBackup_" + database, Long.toString(every)),
                primaryConfigured,
                "EXEC master.dbo.sp_delete_log_shipping_primary_database @database = " + n(database) + ";"));
        steps.add(new Step(0, STEP_LS_REGISTER.text(), Kind.RUN,
                "EXEC master.dbo.sp_add_log_shipping_primary_secondary @primary_database = " + n(database)
                        + ", @secondary_server = " + n(secondary) + ", @secondary_database = " + n(copy) + ";",
                "SELECT 1 FROM msdb.dbo.log_shipping_primary_secondaries WHERE secondary_database = " + n(copy),
                "EXEC master.dbo.sp_delete_log_shipping_primary_secondary @primary_database = " + n(database)
                        + ", @secondary_server = " + n(secondary) + ", @secondary_database = " + n(copy) + ";"));
        String exists = "SELECT 1 FROM sys.databases WHERE name = " + n(copy);
        steps.add(new Step(0, STEP_BACKUP_NOW.text(), Kind.RUN, "BACKUP DATABASE "
                + plugin.quoteIdentifier(database) + " TO DISK = " + full + " WITH INIT;", secondaryConfigured, ""));
        steps.add(new Step(1, STEP_RESTORE.text(), Kind.RUN, "RESTORE DATABASE " + plugin.quoteIdentifier(copy)
                + " FROM DISK = " + full + " WITH NORECOVERY;", exists,
                "DROP DATABASE " + plugin.quoteIdentifier(copy) + ";"));
        steps.add(new Step(1, STEP_LS_SECONDARY.text(), Kind.RUN,
                "DECLARE @copy uniqueidentifier, @restore uniqueidentifier;\n"
                        + "EXEC master.dbo.sp_add_log_shipping_secondary_primary @primary_server = " + n(primary)
                        + ", @primary_database = " + n(database) + ", @backup_source_directory = " + n(share)
                        + ", @backup_destination_directory = " + n(target) + ", @copy_job_name = "
                        + n("LSCopy_" + copy) + ", @restore_job_name = " + n("LSRestore_" + copy)
                        + monitor + ", @copy_job_id = @copy OUTPUT, @restore_job_id = @restore OUTPUT;\n"
                        + "EXEC master.dbo.sp_add_log_shipping_secondary_database @secondary_database = " + n(copy)
                        + ", @primary_server = " + n(primary) + ", @primary_database = " + n(database)
                        + ", @restore_mode = 0, @restore_threshold = " + threshold + ";\n"
                        + SqlServerLogShipping.schedule("LSCopy_" + copy, Long.toString(every)) + "\n"
                        + SqlServerLogShipping.schedule("LSRestore_" + copy, Long.toString(every)),
                secondaryConfigured,
                "EXEC master.dbo.sp_delete_log_shipping_secondary_database @secondary_database = " + n(copy) + ";"));
        steps.add(new Step(0, STEP_LS_START.text(), Kind.RUN,
                "EXEC msdb.dbo.sp_start_job @job_name = " + n("LSBackup_" + database) + ";", "", ""));
        for (String job : List.of("LSCopy_" + copy, "LSRestore_" + copy)) {
            steps.add(new Step(1, STEP_LS_START.text(), Kind.RUN,
                    "EXEC msdb.dbo.sp_start_job @job_name = " + n(job) + ";", "", ""));
        }
        return steps;
    }

    static List<Step> missing(String secondary) {
        return List.of(
                new Step(0, STEP_LAST_RESTORED.text(), Kind.READ, "SELECT RIGHT(last_restored_file, "
                        + "PATINDEX('%[\\/]%', REVERSE(last_restored_file) + '/') - 1) "
                        + "FROM msdb.dbo.log_shipping_monitor_secondary WHERE secondary_database = " + n(secondary),
                        "", ""),
                new Step(1, STEP_MISSING_LOGS.text(), Kind.READ, "SELECT b.physical_device_name, "
                        + "s.backup_finish_date FROM msdb.dbo.backupset s JOIN msdb.dbo.backupmediafamily b "
                        + "ON b.media_set_id = s.media_set_id JOIN msdb.dbo.backupset x "
                        + "ON x.database_name = s.database_name AND x.type = 'L' "
                        + "JOIN msdb.dbo.backupmediafamily y ON y.media_set_id = x.media_set_id "
                        + "WHERE s.type = 'L' AND y.physical_device_name LIKE N'%' + N'{last}' "
                        + "AND s.first_lsn >= x.last_lsn ORDER BY s.first_lsn", "", ""));
    }

    private static Step check(int role, ToolText title, String sql) {
        return new Step(role, title.text(), Kind.CHECK, sql, "", "");
    }

    private static String n(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }
}
