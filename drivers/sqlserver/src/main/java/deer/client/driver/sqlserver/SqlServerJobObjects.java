package deer.client.driver.sqlserver;

import static deer.client.db.jobs.JobFields.area;
import static deer.client.db.jobs.JobFields.check;
import static deer.client.db.jobs.JobFields.number;
import static deer.client.db.jobs.JobFields.on;
import static deer.client.db.jobs.JobFields.password;
import static deer.client.db.jobs.JobFields.required;
import static deer.client.db.jobs.JobFields.text;
import static deer.client.db.jobs.JobFields.value;

import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.ObjectForm;
import deer.client.db.jobs.JobObjectKind;
import deer.client.db.jobs.JobObjectText;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Operatori, avvisi e posta del server, con le procedure di {@code msdb}. */
final class SqlServerJobObjects {
    private SqlServerJobObjects() {}

    private static String q(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }

    private static List<AdminStatement> one(String sql) {
        return List.of(AdminStatement.of(sql));
    }

    static List<JobObjectKind> kinds() {
        return List.of(operators(), alerts(), accounts(), profiles());
    }

    private static JobObjectKind operators() {
        return new JobObjectKind("operator", JobObjectText.OPERATOR.text(),
                "SELECT name, CAST(enabled AS varchar(1)) AS enabled, email_address AS email "
                        + "FROM msdb.dbo.sysoperators ORDER BY name",
                List.of(text("name", JobObjectText.NAME), check("enabled", JobObjectText.ENABLED),
                        text("email", JobObjectText.EMAIL)),
                v -> one("EXEC msdb.dbo.sp_add_operator " + operator(v, required(v, "name", JobObjectText.NAME))),
                (row, v) -> {
                    String name = required(v, "name", JobObjectText.NAME);
                    String rename = name.equals(row.get("name")) ? "" : ", @new_name = " + q(name);
                    return one("EXEC msdb.dbo.sp_update_operator " + operator(v, row.get("name")) + rename);
                },
                row -> one("EXEC msdb.dbo.sp_delete_operator @name = " + q(row.get("name"))), List.of());
    }

    private static String operator(Map<String, String> v, String name) {
        return "@name = " + q(name) + ", @enabled = " + (on(v, "enabled") ? 1 : 0) + ", @email_address = "
                + q(value(v, "email"));
    }

    private static JobObjectKind alerts() {
        return new JobObjectKind("alert", JobObjectText.ALERT.text(),
                "SELECT a.name, CAST(a.enabled AS varchar(1)) AS enabled, a.message_id, a.severity, "
                        + "a.performance_condition AS condition, a.database_name AS [database], "
                        + "a.delay_between_responses AS delay, j.name AS job, "
                        + "(SELECT TOP (1) o.name FROM msdb.dbo.sysnotifications n "
                        + "JOIN msdb.dbo.sysoperators o ON o.id = n.operator_id WHERE n.alert_id = a.id "
                        + "ORDER BY o.name) AS [operator], a.occurrence_count, a.last_occurrence_date "
                        + "FROM msdb.dbo.sysalerts a LEFT JOIN msdb.dbo.sysjobs j ON j.job_id = a.job_id "
                        + "ORDER BY a.name",
                List.of(text("name", JobObjectText.NAME), check("enabled", JobObjectText.ENABLED),
                        text("message_id", JobObjectText.MESSAGE_ID), text("severity", JobObjectText.SEVERITY),
                        text("condition", JobObjectText.CONDITION), text("database", JobObjectText.DATABASE),
                        text("delay", JobObjectText.DELAY), text("job", JobObjectText.RUN_JOB),
                        text("operator", JobObjectText.NOTIFY)),
                v -> {
                    String name = required(v, "name", JobObjectText.NAME);
                    List<AdminStatement> out = new ArrayList<>(one("EXEC msdb.dbo.sp_add_alert " + alert(v, name)));
                    if (!value(v, "operator").isEmpty()) {
                        out.add(notification(name, value(v, "operator")));
                    }
                    return out;
                },
                (row, v) -> {
                    String old = row.get("name");
                    String name = required(v, "name", JobObjectText.NAME);
                    String rename = name.equals(old) ? "" : ", @new_name = " + q(name);
                    List<AdminStatement> out = new ArrayList<>(
                            one("EXEC msdb.dbo.sp_update_alert " + alert(v, old) + rename));
                    String before = value(row, "operator");
                    String after = value(v, "operator");
                    if (!before.equals(after)) {
                        if (!before.isEmpty()) {
                            out.add(AdminStatement.of("EXEC msdb.dbo.sp_delete_notification @alert_name = " + q(name)
                                    + ", @operator_name = " + q(before)));
                        }
                        if (!after.isEmpty()) {
                            out.add(notification(name, after));
                        }
                    }
                    return out;
                },
                row -> one("EXEC msdb.dbo.sp_delete_alert @name = " + q(row.get("name"))), List.of());
    }

    private static AdminStatement notification(String alert, String operator) {
        return AdminStatement.of("EXEC msdb.dbo.sp_add_notification @alert_name = " + q(alert)
                + ", @operator_name = " + q(operator) + ", @notification_method = 1");
    }

    private static String alert(Map<String, String> v, String name) {
        String job = value(v, "job");
        return "@name = " + q(name) + ", @enabled = " + (on(v, "enabled") ? 1 : 0) + ", @message_id = "
                + number(v, "message_id", JobObjectText.MESSAGE_ID, 0) + ", @severity = "
                + number(v, "severity", JobObjectText.SEVERITY, 0) + ", @performance_condition = "
                + q(value(v, "condition")) + ", @database_name = " + q(value(v, "database"))
                + ", @delay_between_responses = " + number(v, "delay", JobObjectText.DELAY, 0)
                // Senza job si toglie il legame con l'identificativo nullo.
                + (job.isEmpty() ? ", @job_id = N'00000000-0000-0000-0000-000000000000'" : ", @job_name = " + q(job));
    }

    private static JobObjectKind accounts() {
        return new JobObjectKind("mail-account", JobObjectText.MAIL_ACCOUNT.text(),
                "SELECT a.name, a.email_address AS email, a.display_name, a.description, s.servername AS server, "
                        + "s.port, s.username, CAST(s.enable_ssl AS varchar(1)) AS ssl "
                        + "FROM msdb.dbo.sysmail_account a JOIN msdb.dbo.sysmail_server s "
                        + "ON s.account_id = a.account_id ORDER BY a.name",
                List.of(text("name", JobObjectText.NAME), text("email", JobObjectText.EMAIL),
                        text("display_name", JobObjectText.DISPLAY_NAME),
                        text("description", JobObjectText.DESCRIPTION), text("server", JobObjectText.SERVER),
                        text("port", JobObjectText.PORT), text("username", JobObjectText.USERNAME),
                        password("password", JobObjectText.PASSWORD), check("ssl", JobObjectText.SSL)),
                v -> List.of(account("EXEC msdb.dbo.sysmail_add_account_sp @account_name = "
                        + q(required(v, "name", JobObjectText.NAME)), v)),
                (row, v) -> {
                    String name = required(v, "name", JobObjectText.NAME);
                    // Il nome nuovo si dà insieme all'identificativo.
                    String head = name.equals(row.get("name"))
                            ? "EXEC msdb.dbo.sysmail_update_account_sp @account_name = " + q(name)
                            : "DECLARE @id int = (SELECT account_id FROM msdb.dbo.sysmail_account WHERE name = "
                                    + q(row.get("name")) + "); EXEC msdb.dbo.sysmail_update_account_sp "
                                    + "@account_id = @id, @account_name = " + q(name);
                    return List.of(account(head, v));
                },
                row -> one("EXEC msdb.dbo.sysmail_delete_account_sp @account_name = " + q(row.get("name"))),
                List.of());
    }

    /** La password passa per forza nell'istruzione: nel testo mostrato c'è il segnaposto. */
    static AdminStatement account(String head, Map<String, String> v) {
        String sql = head + ", @email_address = " + q(required(v, "email", JobObjectText.EMAIL))
                + ", @display_name = " + q(value(v, "display_name")) + ", @description = "
                + q(value(v, "description")) + ", @mailserver_name = "
                + q(required(v, "server", JobObjectText.SERVER)) + ", @port = "
                + number(v, "port", JobObjectText.PORT, 25) + ", @enable_ssl = " + (on(v, "ssl") ? 1 : 0)
                + (value(v, "username").isEmpty() ? "" : ", @username = " + q(value(v, "username")));
        String secret = v.getOrDefault("password", "");
        if (secret.isEmpty()) {
            return AdminStatement.of(sql);
        }
        String escaped = secret.replace("'", "''");
        return new AdminStatement(sql + ", @password = N'" + escaped + "'",
                sql + ", @password = N'" + AdminStatement.MASK + "'", List.of(escaped, secret));
    }

    private static JobObjectKind profiles() {
        return new JobObjectKind("mail-profile", JobObjectText.MAIL_PROFILE.text(),
                "SELECT p.name, p.description, (SELECT TOP (1) a.name FROM msdb.dbo.sysmail_profileaccount pa "
                        + "JOIN msdb.dbo.sysmail_account a ON a.account_id = pa.account_id "
                        + "WHERE pa.profile_id = p.profile_id ORDER BY pa.sequence_number) AS account "
                        + "FROM msdb.dbo.sysmail_profile p ORDER BY p.name",
                List.of(text("name", JobObjectText.NAME), text("description", JobObjectText.DESCRIPTION),
                        text("account", JobObjectText.ACCOUNT)),
                v -> {
                    String name = required(v, "name", JobObjectText.NAME);
                    List<AdminStatement> out = new ArrayList<>(one("EXEC msdb.dbo.sysmail_add_profile_sp "
                            + "@profile_name = " + q(name) + ", @description = " + q(value(v, "description"))));
                    if (!value(v, "account").isEmpty()) {
                        out.add(link(name, value(v, "account")));
                    }
                    return out;
                },
                (row, v) -> {
                    String name = required(v, "name", JobObjectText.NAME);
                    List<AdminStatement> out = new ArrayList<>(one("DECLARE @id int = (SELECT profile_id FROM "
                            + "msdb.dbo.sysmail_profile WHERE name = " + q(row.get("name")) + "); "
                            + "EXEC msdb.dbo.sysmail_update_profile_sp @profile_id = @id, @profile_name = " + q(name)
                            + ", @description = " + q(value(v, "description"))));
                    String before = value(row, "account");
                    String after = value(v, "account");
                    if (!before.equals(after)) {
                        if (!before.isEmpty()) {
                            out.add(AdminStatement.of("EXEC msdb.dbo.sysmail_delete_profileaccount_sp "
                                    + "@profile_name = " + q(name) + ", @account_name = " + q(before)));
                        }
                        if (!after.isEmpty()) {
                            out.add(link(name, after));
                        }
                    }
                    return out;
                },
                row -> one("EXEC msdb.dbo.sysmail_delete_profile_sp @profile_name = " + q(row.get("name"))),
                List.of(new JobObjectKind.Action(JobObjectText.TEST_MESSAGE.text(), row -> testMessage(row.get("name")))));
    }

    private static AdminStatement link(String profile, String account) {
        return AdminStatement.of("EXEC msdb.dbo.sysmail_add_profileaccount_sp @profile_name = " + q(profile)
                + ", @account_name = " + q(account) + ", @sequence_number = 1");
    }

    /** Parte solo dalla conferma dell'anteprima, dove il destinatario si legge. */
    static ObjectForm testMessage(String profile) {
        return new ObjectForm(JobObjectText.TEST_MESSAGE.text(),
                List.of(text("recipients", JobObjectText.RECIPIENTS), text("subject", JobObjectText.SUBJECT),
                        area("body", JobObjectText.BODY)),
                v -> one("EXEC msdb.dbo.sp_send_dbmail @profile_name = " + q(profile) + ", @recipients = "
                        + q(required(v, "recipients", JobObjectText.RECIPIENTS)) + ", @subject = "
                        + q(value(v, "subject")) + ", @body = " + q(value(v, "body"))));
    }
}
