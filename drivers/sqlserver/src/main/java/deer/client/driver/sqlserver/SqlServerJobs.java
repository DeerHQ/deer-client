package deer.client.driver.sqlserver;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.admin.AdminStatement;
import deer.client.db.jobs.JobRun;
import deer.client.db.jobs.JobSchedule;
import deer.client.db.jobs.JobSpec;
import deer.client.db.jobs.JobStep;
import deer.client.db.jobs.JobText;
import deer.client.db.jobs.Schedules;
import deer.client.db.jobs.ServerJob;
import deer.client.db.jobs.ServerJobs;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** I job di SQL Server Agent, letti da {@code msdb} e cambiati con le sue procedure. */
final class SqlServerJobs implements ServerJobs {

    private static final List<String> PROGRAMS = List.of("CmdExec", "PowerShell", "SSIS", "ActiveScripting");

    private static String unicode(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }

    // ------------------------------------------------------------------ lettura

    @Override
    public List<Explanation> notices(Connection c) throws SQLException {
        List<Explanation> out = new ArrayList<>();
        if ("4".equals(first(c, "SELECT CAST(SERVERPROPERTY('EngineEdition') AS varchar(10))"))) {
            out.add(JobText.NO_AGENT.text());
            return out;
        }
        // Senza il permesso sullo stato del server un servizio fermo e uno invisibile sono uguali.
        if ("1".equals(first(c, "SELECT HAS_PERMS_BY_NAME(NULL, NULL, 'VIEW SERVER STATE')"))
                && "0".equals(first(c, "SELECT COUNT(*) FROM sys.dm_exec_sessions WHERE program_name LIKE 'SQLAgent%'"))) {
            out.add(JobText.SERVICE_STOPPED.text());
        }
        if (!"1".equals(first(c, "SELECT CASE WHEN IS_SRVROLEMEMBER('sysadmin') = 1 THEN 1 "
                + "WHEN IS_ROLEMEMBER('SQLAgentReaderRole') = 1 THEN 1 ELSE 0 END"))) {
            out.add(JobText.OWN_ONLY.text());
        }
        return out;
    }

    @Override
    public List<ServerJob> list(Connection c) throws SQLException {
        ZoneId zone = zone(c);
        boolean stopped = notices(c).stream().anyMatch(n -> n.code() == JobText.SERVICE_STOPPED);
        String sql = "SELECT j.name, COALESCE(SUSER_SNAME(j.owner_sid), ''), COALESCE(c.name, ''), j.enabled, "
                + "(SELECT COUNT(*) FROM msdb.dbo.sysjobsteps s WHERE s.job_id = j.job_id), "
                + "(SELECT COUNT(*) FROM msdb.dbo.sysjobschedules js JOIN msdb.dbo.sysschedules s "
                + "ON s.schedule_id = js.schedule_id WHERE js.job_id = j.job_id AND s.enabled = 1), "
                + "(SELECT COUNT(*) FROM msdb.dbo.sysjobservers v WHERE v.job_id = j.job_id), "
                + "a.start_execution_date, a.stop_execution_date, a.next_scheduled_run_date, "
                + "h.run_status, h.run_date, h.run_time, h.run_duration, "
                + "(SELECT COUNT(*) FROM msdb.dbo.sysjobhistory f WHERE f.job_id = j.job_id AND f.step_id = 0 "
                + "AND f.run_status = 0 AND f.instance_id > COALESCE((SELECT MAX(o.instance_id) "
                + "FROM msdb.dbo.sysjobhistory o WHERE o.job_id = j.job_id AND o.step_id = 0 "
                + "AND o.run_status = 1), 0)) "
                + "FROM msdb.dbo.sysjobs j LEFT JOIN msdb.dbo.syscategories c ON c.category_id = j.category_id "
                + "LEFT JOIN msdb.dbo.sysjobactivity a ON a.job_id = j.job_id "
                + "AND a.session_id = (SELECT MAX(session_id) FROM msdb.dbo.sysjobactivity) "
                + "OUTER APPLY (SELECT TOP 1 run_status, run_date, run_time, run_duration "
                + "FROM msdb.dbo.sysjobhistory x WHERE x.job_id = j.job_id AND x.step_id = 0 "
                + "ORDER BY x.instance_id DESC) h ORDER BY j.name";
        List<ServerJob> out = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                boolean enabled = rs.getInt(4) == 1;
                List<Explanation> why = new ArrayList<>();
                if (!enabled) {
                    why.add(JobText.DISABLED.text());
                }
                if (stopped) {
                    why.add(JobText.SERVICE_STOPPED.text());
                }
                if (rs.getInt(5) == 0) {
                    why.add(JobText.NO_STEPS.text());
                }
                if (rs.getInt(6) == 0) {
                    why.add(JobText.NO_SCHEDULE.text());
                }
                if (rs.getInt(7) == 0) {
                    why.add(JobText.NO_SERVER.text());
                }
                boolean running = rs.getTimestamp(8) != null && rs.getTimestamp(9) == null;
                Timestamp next = rs.getTimestamp(10);
                int status = rs.getInt(11);
                ServerJob.Outcome outcome = rs.wasNull() ? ServerJob.Outcome.NONE : outcome(status);
                int date = rs.getInt(12);
                out.add(new ServerJob(rs.getString(1), rs.getString(2), rs.getString(3), enabled, running, outcome,
                        date == 0 ? null : moment(date, rs.getInt(13), zone),
                        date == 0 ? null : duration(rs.getInt(14)),
                        next == null || !enabled ? null : next.toLocalDateTime().atZone(zone),
                        rs.getInt(15), why));
            }
        }
        return out;
    }

    @Override
    public List<JobRun> history(Connection c, ServerJob job) throws SQLException {
        ZoneId zone = zone(c);
        Map<Integer, String> logs = new LinkedHashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT s.step_id, l.log FROM msdb.dbo.sysjobstepslogs l "
                + "JOIN msdb.dbo.sysjobsteps s ON s.step_uid = l.step_uid "
                + "JOIN msdb.dbo.sysjobs j ON j.job_id = s.job_id WHERE j.name = ? ORDER BY l.date_created DESC")) {
            ps.setString(1, job.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    logs.putIfAbsent(rs.getInt(1), rs.getString(2));
                }
            }
        } catch (SQLException e) {
            // Il registro dei passi chiede permessi in più: la storia si legge anche senza.
            logs.clear();
        }
        List<JobRun> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT TOP (500) h.step_id, h.step_name, h.run_date, "
                + "h.run_time, h.run_duration, h.run_status, h.message, h.server FROM msdb.dbo.sysjobhistory h "
                + "JOIN msdb.dbo.sysjobs j ON j.job_id = h.job_id WHERE j.name = ? ORDER BY h.instance_id DESC")) {
            ps.setString(1, job.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int step = rs.getInt(1);
                    String log = logs.remove(step);
                    out.add(new JobRun(step, rs.getString(2), moment(rs.getInt(3), rs.getInt(4), zone),
                            duration(rs.getInt(5)), outcome(rs.getInt(6)), rs.getString(7), log == null ? "" : log,
                            rs.getString(8)));
                }
            }
        }
        return out;
    }

    @Override
    public Options options(Connection c) throws SQLException {
        return new Options(column(c, "SELECT subsystem FROM msdb.dbo.syssubsystems ORDER BY subsystem_id"), PROGRAMS,
                column(c, "SELECT name FROM msdb.dbo.syscategories WHERE category_class = 1 ORDER BY name"),
                column(c, "SELECT name FROM sys.server_principals WHERE type IN ('S', 'U') AND is_disabled = 0 "
                        + "ORDER BY name"),
                column(c, "SELECT name FROM msdb.dbo.sysproxies ORDER BY name"), schedules(c),
                List.of(JobSchedule.Kind.ONCE, JobSchedule.Kind.DAILY, JobSchedule.Kind.WEEKLY,
                        JobSchedule.Kind.MONTHLY, JobSchedule.Kind.MONTHLY_RELATIVE,
                        JobSchedule.Kind.SERVICE_START, JobSchedule.Kind.IDLE),
                true, false);
    }

    private List<JobSchedule> schedules(Connection c) throws SQLException {
        Map<String, List<String>> users = new LinkedHashMap<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT js.schedule_id, j.name "
                + "FROM msdb.dbo.sysjobschedules js JOIN msdb.dbo.sysjobs j ON j.job_id = js.job_id ORDER BY j.name")) {
            while (rs.next()) {
                users.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(rs.getString(2));
            }
        }
        List<JobSchedule> out = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT schedule_id, name, enabled, "
                + "freq_type, freq_interval, freq_subday_type, freq_subday_interval, freq_relative_interval, "
                + "freq_recurrence_factor, active_start_date, active_start_time, active_end_date, active_end_time "
                + "FROM msdb.dbo.sysschedules ORDER BY name, schedule_id")) {
            while (rs.next()) {
                JobSchedule.Kind kind = switch (rs.getInt(4)) {
                    case 1 -> JobSchedule.Kind.ONCE;
                    case 4 -> JobSchedule.Kind.DAILY;
                    case 8 -> JobSchedule.Kind.WEEKLY;
                    case 16 -> JobSchedule.Kind.MONTHLY;
                    case 32 -> JobSchedule.Kind.MONTHLY_RELATIVE;
                    case 64 -> JobSchedule.Kind.SERVICE_START;
                    default -> JobSchedule.Kind.IDLE;
                };
                int interval = rs.getInt(5);
                Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
                if (kind == JobSchedule.Kind.WEEKLY) {
                    for (DayOfWeek d : DayOfWeek.values()) {
                        if ((interval & 1 << d.getValue() % 7) != 0) {
                            days.add(d);
                        }
                    }
                }
                int seconds = switch (rs.getInt(6)) {
                    case 2 -> rs.getInt(7);
                    case 4 -> rs.getInt(7) * 60;
                    case 8 -> rs.getInt(7) * 3600;
                    default -> 0;
                };
                String id = rs.getString(1);
                out.add(new JobSchedule(id, rs.getString(2), rs.getInt(3) == 1, kind,
                        kind == JobSchedule.Kind.DAILY ? interval : rs.getInt(9), days,
                        kind == JobSchedule.Kind.MONTHLY || kind == JobSchedule.Kind.MONTHLY_RELATIVE ? interval : 0,
                        rs.getInt(8), date(rs.getInt(10)), time(rs.getInt(11)), date(rs.getInt(12)),
                        time(rs.getInt(13)), seconds, "", users.getOrDefault(id, List.of())));
            }
        }
        return out;
    }

    @Override
    public JobSpec read(Connection c, ServerJob job) throws SQLException {
        String description;
        int start;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COALESCE(description, ''), start_step_id FROM msdb.dbo.sysjobs WHERE name = ?")) {
            ps.setString(1, job.name());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new SQLException(job.name());
                }
                description = rs.getString(1);
                start = rs.getInt(2);
            }
        }
        List<JobStep> steps = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT s.step_name, s.subsystem, s.command, "
                + "s.database_name, p.name, s.on_success_action, s.on_success_step_id, s.on_fail_action, "
                + "s.on_fail_step_id, s.retry_attempts, s.retry_interval, s.output_file_name "
                + "FROM msdb.dbo.sysjobsteps s JOIN msdb.dbo.sysjobs j ON j.job_id = s.job_id "
                + "LEFT JOIN msdb.dbo.sysproxies p ON p.proxy_id = s.proxy_id WHERE j.name = ? ORDER BY s.step_id")) {
            ps.setString(1, job.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    steps.add(new JobStep(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                            rs.getString(5), flow(rs.getInt(6), rs.getInt(7)), flow(rs.getInt(8), rs.getInt(9)),
                            rs.getInt(10), rs.getInt(11), rs.getString(12)));
                }
            }
        }
        List<JobSchedule> mine = schedules(c).stream().filter(s -> s.jobs().contains(job.name())).toList();
        return new JobSpec(job.name(), job.owner(), job.category(), description, job.enabled(), start, steps, mine);
    }

    @Override
    public String script(Connection c, ServerJob job) throws SQLException {
        JobSpec spec = read(c, job);
        // Senza identificatori le pianificazioni si ricreano anche su un altro server.
        List<JobSchedule> fresh = spec.schedules().stream().map(s -> new JobSchedule("", s.name(), s.enabled(),
                s.kind(), s.every(), s.days(), s.dayOfMonth(), s.ordinal(), s.startDate(), s.startTime(),
                s.endDate(), s.endTime(), s.repeatSeconds(), s.calendar(), List.of())).toList();
        return save(null, new JobSpec(spec.name(), spec.owner(), spec.category(), spec.description(), spec.enabled(),
                spec.startStep(), spec.steps(), fresh)).getFirst().sql() + "\n";
    }

    @Override
    public List<ZonedDateTime> nextRuns(Connection c, JobSchedule schedule, int count) throws SQLException {
        return Schedules.next(schedule, ZonedDateTime.now(zone(c)), count);
    }

    // ------------------------------------------------------------------ comandi

    @Override
    public List<AdminStatement> setEnabled(ServerJob job, boolean enabled) {
        return one("EXEC msdb.dbo.sp_update_job @job_name = " + unicode(job.name()) + ", @enabled = "
                + (enabled ? 1 : 0) + ";");
    }

    @Override
    public List<AdminStatement> start(ServerJob job, String step) {
        return one("EXEC msdb.dbo.sp_start_job @job_name = " + unicode(job.name())
                + (step == null || step.isBlank() ? "" : ", @step_name = " + unicode(step)) + ";");
    }

    @Override
    public List<AdminStatement> stop(ServerJob job, boolean force) {
        return one("EXEC msdb.dbo.sp_stop_job @job_name = " + unicode(job.name()) + ";");
    }

    @Override
    public List<AdminStatement> delete(ServerJob job) {
        return one("EXEC msdb.dbo.sp_delete_job @job_name = " + unicode(job.name())
                + ", @delete_unused_schedule = 1;");
    }

    private static List<AdminStatement> one(String sql) {
        return List.of(AdminStatement.of(sql));
    }

    /** Un'istruzione sola in una transazione: un job a metà non deve restare. */
    @Override
    public List<AdminStatement> save(JobSpec current, JobSpec wanted) {
        check(wanted);
        String job = "@job_name = " + unicode(wanted.name());
        StringBuilder sb = new StringBuilder("SET XACT_ABORT ON;\nBEGIN TRANSACTION;\n");
        String category = wanted.category().isBlank() ? "" : ", @category_name = " + unicode(wanted.category());
        if (!category.isEmpty()) {
            sb.append("IF NOT EXISTS (SELECT 1 FROM msdb.dbo.syscategories WHERE category_class = 1 AND name = ")
                    .append(unicode(wanted.category()))
                    .append(")\n    EXEC msdb.dbo.sp_add_category @class = N'JOB', @type = N'LOCAL', @name = ")
                    .append(unicode(wanted.category())).append(";\n");
        }
        String attributes = ", @enabled = " + (wanted.enabled() ? 1 : 0) + ", @description = "
                + unicode(wanted.description()) + category
                + (wanted.owner().isBlank() ? "" : ", @owner_login_name = " + unicode(wanted.owner()));
        if (current == null) {
            sb.append("EXEC msdb.dbo.sp_add_job ").append(job).append(attributes).append(";\n");
        } else {
            sb.append("EXEC msdb.dbo.sp_update_job @job_name = ").append(unicode(current.name()))
                    .append(", @new_name = ").append(unicode(wanted.name())).append(attributes).append(";\n");
        }
        boolean steps = current == null || !current.steps().equals(wanted.steps());
        if (steps) {
            if (current != null) {
                sb.append("EXEC msdb.dbo.sp_delete_jobstep ").append(job).append(", @step_id = 0;\n");
            }
            for (int i = 0; i < wanted.steps().size(); i++) {
                appendStep(sb, job, i + 1, wanted.steps().get(i));
            }
            // Il flusso va dopo: un salto a un passo non ancora creato verrebbe rifiutato.
            for (int i = 0; i < wanted.steps().size(); i++) {
                JobStep s = wanted.steps().get(i);
                sb.append("EXEC msdb.dbo.sp_update_jobstep ").append(job).append(", @step_id = ").append(i + 1)
                        .append(", @on_success_action = ").append(code(s.onSuccess().action()))
                        .append(", @on_success_step_id = ").append(s.onSuccess().step())
                        .append(", @on_fail_action = ").append(code(s.onFailure().action()))
                        .append(", @on_fail_step_id = ").append(s.onFailure().step()).append(";\n");
            }
        }
        sb.append("EXEC msdb.dbo.sp_update_job ").append(job).append(", @start_step_id = ")
                .append(Math.min(wanted.startStep(), wanted.steps().size())).append(";\n");
        appendSchedules(sb, job, current, wanted);
        if (current == null) {
            sb.append("EXEC msdb.dbo.sp_add_jobserver ").append(job).append(", @server_name = N'(local)';\n");
        }
        return one(sb.append("COMMIT TRANSACTION;").toString());
    }

    private static void appendStep(StringBuilder sb, String job, int id, JobStep s) {
        sb.append("EXEC msdb.dbo.sp_add_jobstep ").append(job).append(", @step_id = ").append(id)
                .append(", @step_name = ").append(unicode(s.name())).append(", @subsystem = ")
                .append(unicode(s.type().isBlank() ? "TSQL" : s.type()));
        if (!s.database().isBlank()) {
            sb.append(", @database_name = ").append(unicode(s.database()));
        }
        if (!s.proxy().isBlank()) {
            sb.append(", @proxy_name = ").append(unicode(s.proxy()));
        }
        if (!s.outputFile().isBlank()) {
            sb.append(", @output_file_name = ").append(unicode(s.outputFile()));
        }
        sb.append(", @retry_attempts = ").append(s.retries()).append(", @retry_interval = ").append(s.retryMinutes())
                .append(",\n    @command = ").append(unicode(s.command())).append(";\n");
    }

    private static void appendSchedules(StringBuilder sb, String job, JobSpec current, JobSpec wanted) {
        Map<String, JobSchedule> before = new LinkedHashMap<>();
        if (current != null) {
            current.schedules().forEach(s -> before.put(s.id(), s));
        }
        for (JobSchedule s : wanted.schedules()) {
            JobSchedule old = before.remove(s.id());
            if (s.id().isEmpty()) {
                sb.append("EXEC msdb.dbo.sp_add_jobschedule ").append(job).append(", @name = ")
                        .append(unicode(s.name())).append(frequency(s)).append(";\n");
            } else if (old == null) {
                sb.append("EXEC msdb.dbo.sp_attach_schedule ").append(job).append(", @schedule_id = ")
                        .append(Integer.parseInt(s.id())).append(";\n");
            } else if (old.differs(s)) {
                sb.append("EXEC msdb.dbo.sp_update_schedule @schedule_id = ").append(Integer.parseInt(s.id()))
                        .append(", @new_name = ").append(unicode(s.name())).append(frequency(s)).append(";\n");
            }
        }
        for (JobSchedule gone : before.values()) {
            sb.append("EXEC msdb.dbo.sp_detach_schedule ").append(job).append(", @schedule_id = ")
                    .append(Integer.parseInt(gone.id())).append(", @delete_unused_schedule = 0;\n");
        }
    }

    private static String frequency(JobSchedule s) {
        int type = switch (s.kind()) {
            case ONCE -> 1;
            case DAILY -> 4;
            case WEEKLY -> 8;
            case MONTHLY -> 16;
            case MONTHLY_RELATIVE -> 32;
            case SERVICE_START -> 64;
            case IDLE -> 128;
            case CALENDAR -> throw new ExplainedArgumentException(
                    Explanation.of(JobText.SCHEDULE_INCOMPLETE, s.name()));
        };
        int interval = switch (s.kind()) {
            case DAILY -> s.every();
            case WEEKLY -> s.days().stream().mapToInt(d -> 1 << d.getValue() % 7).sum();
            case MONTHLY, MONTHLY_RELATIVE -> s.dayOfMonth();
            default -> 1;
        };
        if (interval < 1 || s.name().isBlank()) {
            throw new ExplainedArgumentException(Explanation.of(JobText.SCHEDULE_INCOMPLETE, s.name()));
        }
        int subType = 1;
        int subInterval = 0;
        if (s.repeatSeconds() > 0) {
            subType = s.repeatSeconds() % 3600 == 0 ? 8 : s.repeatSeconds() % 60 == 0 ? 4 : 2;
            subInterval = s.repeatSeconds() / (subType == 8 ? 3600 : subType == 4 ? 60 : 1);
        }
        return ", @enabled = " + (s.enabled() ? 1 : 0) + ", @freq_type = " + type + ", @freq_interval = " + interval
                + ", @freq_subday_type = " + subType + ", @freq_subday_interval = " + subInterval
                + ", @freq_relative_interval = " + (s.kind() == JobSchedule.Kind.MONTHLY_RELATIVE ? s.ordinal() : 0)
                + ", @freq_recurrence_factor = " + (s.kind() == JobSchedule.Kind.WEEKLY
                        || s.kind() == JobSchedule.Kind.MONTHLY
                        || s.kind() == JobSchedule.Kind.MONTHLY_RELATIVE ? s.every() : 0)
                + (s.startDate() == null ? "" : ", @active_start_date = " + number(s.startDate()))
                + (s.endDate() == null ? "" : ", @active_end_date = " + number(s.endDate()))
                + ", @active_start_time = " + number(s.startTime()) + ", @active_end_time = " + number(s.endTime());
    }

    private static void check(JobSpec spec) {
        if (spec.name().isBlank()) {
            throw new ExplainedArgumentException(JobText.NAME_REQUIRED.text());
        }
        if (spec.steps().isEmpty()
                || spec.steps().stream().anyMatch(s -> s.name().isBlank() || s.command().isBlank())) {
            throw new ExplainedArgumentException(JobText.STEP_REQUIRED.text());
        }
    }

    // ------------------------------------------------------------------ valori di msdb

    private static int number(LocalDate d) {
        return d.getYear() * 10000 + d.getMonthValue() * 100 + d.getDayOfMonth();
    }

    private static int number(LocalTime t) {
        return t.getHour() * 10000 + t.getMinute() * 100 + t.getSecond();
    }

    private static LocalDate date(int n) {
        return n == 0 ? null : LocalDate.of(n / 10000, n / 100 % 100, n % 100);
    }

    private static LocalTime time(int n) {
        return LocalTime.of(n / 10000, n / 100 % 100, n % 100);
    }

    private static ZonedDateTime moment(int date, int time, ZoneId zone) {
        return LocalDateTime.of(date(date), time(time)).atZone(zone);
    }

    /** {@code run_duration} è hhmmss scritto come numero, con le ore senza limite. */
    private static Duration duration(int n) {
        return Duration.ofSeconds(n / 10000 * 3600L + n / 100 % 100 * 60L + n % 100);
    }

    private static ServerJob.Outcome outcome(int status) {
        return switch (status) {
            case 0 -> ServerJob.Outcome.FAILED;
            case 1 -> ServerJob.Outcome.SUCCEEDED;
            case 2 -> ServerJob.Outcome.RETRY;
            case 3 -> ServerJob.Outcome.STOPPED;
            case 4 -> ServerJob.Outcome.RUNNING;
            default -> ServerJob.Outcome.UNKNOWN;
        };
    }

    private static int code(JobStep.Action action) {
        return action.ordinal() + 1;
    }

    private static JobStep.Flow flow(int action, int step) {
        return new JobStep.Flow(JobStep.Action.values()[Math.clamp(action - 1, 0, 3)], step);
    }

    /** Il fuso del server: per nome se Java lo conosce, altrimenti lo scarto di adesso. */
    private static ZoneId zone(Connection c) throws SQLException {
        try {
            String name = first(c, "SELECT CURRENT_TIMEZONE_ID()");
            if (ZoneId.getAvailableZoneIds().contains(name)) {
                return ZoneId.of(name);
            }
            String iana = Map.of("W. Europe Standard Time", "Europe/Berlin", "Romance Standard Time", "Europe/Paris",
                    "Central Europe Standard Time", "Europe/Budapest", "GMT Standard Time", "Europe/London",
                    "Eastern Standard Time", "America/New_York", "Central Standard Time", "America/Chicago",
                    "Pacific Standard Time", "America/Los_Angeles").get(name);
            if (iana != null) {
                return ZoneId.of(iana);
            }
        } catch (SQLException e) {
            // CURRENT_TIMEZONE_ID() manca nelle versioni più vecchie.
        }
        return ZoneOffset.of(first(c, "SELECT DATENAME(TZOFFSET, SYSDATETIMEOFFSET())"));
    }

    private static String first(Connection c, String sql) throws SQLException {
        List<String> rows = column(c, sql);
        return rows.isEmpty() || rows.getFirst() == null ? "" : rows.getFirst().strip();
    }

    private static List<String> column(Connection c, String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    @Override
    public List<deer.client.db.jobs.JobObjectKind> objectKinds() {
        return SqlServerJobObjects.kinds();
    }
}
