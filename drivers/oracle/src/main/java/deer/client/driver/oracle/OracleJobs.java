package deer.client.driver.oracle;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.admin.AdminStatement;
import deer.client.db.jobs.JobRun;
import deer.client.db.jobs.JobSchedule;
import deer.client.db.jobs.JobSpec;
import deer.client.db.jobs.JobStep;
import deer.client.db.jobs.JobText;
import deer.client.db.jobs.ServerJob;
import deer.client.db.jobs.ServerJobs;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** I job di Oracle Scheduler, letti dalle viste {@code ALL_SCHEDULER_*} e cambiati con {@code DBMS_SCHEDULER}. */
final class OracleJobs implements ServerJobs {

    private static final List<String> TYPES = List.of("PLSQL_BLOCK", "STORED_PROCEDURE", "EXECUTABLE",
            "SQL_SCRIPT", "BACKUP_SCRIPT", "CHAIN");
    private static final List<String> PROGRAMS = List.of("EXECUTABLE", "SQL_SCRIPT", "BACKUP_SCRIPT");
    private static final DateTimeFormatter WALL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter OFFSET = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss xxx");
    private static final String SECONDS = "EXTRACT(DAY FROM %1$s) * 86400 + EXTRACT(HOUR FROM %1$s) * 3600 "
            + "+ EXTRACT(MINUTE FROM %1$s) * 60 + EXTRACT(SECOND FROM %1$s)";

    private final OraclePlugin plugin;

    OracleJobs(OraclePlugin plugin) {
        this.plugin = plugin;
    }

    private String lit(String text) {
        return plugin.stringLiteral(text);
    }

    private String name(String owner, String job) {
        return lit((owner.isBlank() ? "" : plugin.quoteIdentifier(owner) + ".") + plugin.quoteIdentifier(job));
    }

    // ------------------------------------------------------------------ lettura

    @Override
    public List<Explanation> notices(Connection c) {
        try {
            List<String[]> rows = rows(c, "SELECT value FROM v$parameter WHERE name = 'job_queue_processes'", 1);
            return !rows.isEmpty() && "0".equals(rows.getFirst()[0]) ? List.of(JobText.SERVICE_STOPPED.text())
                    : List.of();
        } catch (SQLException e) {
            // v$parameter chiede un privilegio: senza, del servizio non si dice nulla.
            return List.of();
        }
    }

    @Override
    public List<ServerJob> list(Connection c) throws SQLException {
        boolean stopped = !notices(c).isEmpty();
        String sql = "SELECT j.owner, j.job_name, j.job_class, j.enabled, j.state, j.failure_count, j.max_failures, "
                + "j.last_start_date, " + SECONDS.formatted("j.last_run_duration") + ", j.next_run_date, "
                + "j.schedule_name, j.schedule_type, j.repeat_interval, j.start_date, "
                + "(SELECT MAX(d.status) KEEP (DENSE_RANK LAST ORDER BY d.log_id) FROM all_scheduler_job_run_details d "
                + "WHERE d.owner = j.owner AND d.job_name = j.job_name AND d.job_subname IS NULL), "
                + "(SELECT COUNT(*) FROM all_scheduler_windows w WHERE w.window_name = j.schedule_name "
                + "AND w.active = 'FALSE') FROM all_scheduler_jobs j ORDER BY 1, 2";
        Map<String, String> stoppedClasses = classesWithoutService(c);
        Explanation full = processLimit(c);
        List<ServerJob> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                boolean enabled = "TRUE".equals(rs.getString(4));
                String state = rs.getString(5);
                int failures = rs.getInt(6);
                int max = rs.getInt(7);
                boolean broken = "BROKEN".equals(state) || max > 0 && failures >= max;
                List<Explanation> why = new ArrayList<>();
                if (broken) {
                    why.add(Explanation.of(JobText.TOO_MANY_FAILURES, String.valueOf(failures)));
                } else if (!enabled) {
                    why.add(JobText.DISABLED.text());
                }
                if (stopped) {
                    why.add(JobText.SERVICE_STOPPED.text());
                }
                if (rs.getString(11) == null && rs.getString(13) == null && rs.getObject(14) == null
                        && !"EVENT".equals(rs.getString(12))) {
                    why.add(JobText.NO_SCHEDULE.text());
                }
                if (rs.getInt(16) > 0) {
                    why.add(Explanation.of(JobText.WINDOW_CLOSED, rs.getString(11)));
                }
                String service = stoppedClasses.get(rs.getString(3));
                if (service != null) {
                    why.add(Explanation.of(JobText.CLASS_SERVICE_STOPPED, service));
                }
                if (full != null && enabled && !"RUNNING".equals(state)) {
                    why.add(full);
                }
                double seconds = rs.getDouble(9);
                Duration duration = rs.wasNull() ? null : Duration.ofSeconds(Math.round(seconds));
                boolean running = "RUNNING".equals(state);
                out.add(new ServerJob(rs.getString(2), rs.getString(1), rs.getString(3), enabled, running,
                        outcome(rs.getString(15)), zoned(rs, 8), duration, enabled ? zoned(rs, 10) : null, failures,
                        why));
            }
        }
        return out;
    }

    /** Le classi legate a un servizio che non è attivo: i loro job non partono. */
    private static Map<String, String> classesWithoutService(Connection c) {
        Map<String, String> out = new LinkedHashMap<>();
        try {
            for (String[] row : rows(c, "SELECT job_class_name, service FROM all_scheduler_job_classes "
                    + "WHERE service IS NOT NULL AND UPPER(service) NOT IN "
                    + "(SELECT UPPER(name) FROM v$active_services)", 2)) {
                out.put(row[0], row[1]);
            }
        } catch (SQLException e) {
            // v$active_services chiede un privilegio: senza, del limite non si dice nulla.
            out.clear();
        }
        return out;
    }

    /** Tutti i processi dei job occupati: chi deve partire aspetta. */
    private static Explanation processLimit(Connection c) {
        try {
            List<String[]> rows = rows(c, "SELECT p.value, (SELECT COUNT(*) FROM all_scheduler_running_jobs) "
                    + "FROM v$parameter p WHERE p.name = 'job_queue_processes'", 2);
            if (rows.isEmpty()) {
                return null;
            }
            int limit = Integer.parseInt(rows.getFirst()[0]);
            return limit > 0 && Integer.parseInt(rows.getFirst()[1]) >= limit
                    ? Explanation.of(JobText.PROCESS_LIMIT, String.valueOf(limit)) : null;
        } catch (SQLException e) {
            return null;
        }
    }

    @Override
    public List<JobRun> history(Connection c, ServerJob job) throws SQLException {
        List<JobRun> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT job_subname, actual_start_date, "
                + SECONDS.formatted("run_duration") + ", status, additional_info, output, errors, instance_id "
                + "FROM all_scheduler_job_run_details WHERE owner = ? AND job_name = ? ORDER BY log_id DESC "
                + "FETCH FIRST 500 ROWS ONLY")) {
            ps.setString(1, job.owner());
            ps.setString(2, job.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String sub = rs.getString(1);
                    String info = rs.getString(5);
                    String errors = rs.getString(7);
                    String message = info == null ? errors : errors == null || errors.equals(info) ? info
                            : info + "\n" + errors;
                    String node = rs.getString(8);
                    out.add(new JobRun(sub == null ? 0 : 1, sub == null ? job.name() : sub, zoned(rs, 2),
                            Duration.ofSeconds(Math.round(rs.getDouble(3))), outcome(rs.getString(4)),
                            message == null ? "" : message, rs.getString(6) == null ? "" : rs.getString(6),
                            node == null ? "" : node));
                }
            }
        }
        return out;
    }

    @Override
    public Options options(Connection c) throws SQLException {
        List<JobSchedule> shared = new ArrayList<>();
        for (String[] r : rows(c, "SELECT owner, schedule_name, repeat_interval FROM all_scheduler_schedules "
                + "WHERE repeat_interval IS NOT NULL ORDER BY 1, 2", 3)) {
            shared.add(named(c, r[0], r[1], r[2]));
        }
        return new Options(TYPES, PROGRAMS,
                column(c, "SELECT job_class_name FROM all_scheduler_job_classes ORDER BY 1"),
                column(c, "SELECT username FROM all_users ORDER BY 1"), List.of(), shared,
                List.of(JobSchedule.Kind.CALENDAR, JobSchedule.Kind.ONCE), false, true);
    }

    private JobSchedule named(Connection c, String owner, String schedule, String calendar) throws SQLException {
        List<String> users = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT job_name FROM all_scheduler_jobs "
                + "WHERE schedule_owner = ? AND schedule_name = ? ORDER BY 1")) {
            ps.setString(1, owner);
            ps.setString(2, schedule);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    users.add(rs.getString(1));
                }
            }
        }
        return calendar(owner + "." + schedule, schedule, calendar, users);
    }

    private static JobSchedule calendar(String id, String name, String expression, List<String> users) {
        return new JobSchedule(id, name, true, JobSchedule.Kind.CALENDAR, 1, Set.of(), 0, 0, null, null, null, null,
                0, expression, users);
    }

    @Override
    public JobSpec read(Connection c, ServerJob job) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT job_type, job_action, comments, schedule_owner, "
                + "schedule_name, schedule_type, repeat_interval, start_date, program_name "
                + "FROM all_scheduler_jobs WHERE owner = ? AND job_name = ?")) {
            ps.setString(1, job.owner());
            ps.setString(2, job.name());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new SQLException(job.name());
                }
                String type = rs.getString(1);
                String action = rs.getString(2);
                String program = rs.getString(9);
                List<JobStep> steps = new ArrayList<>();
                if ("CHAIN".equals(type)) {
                    try (PreparedStatement chain = c.prepareStatement("SELECT step_name, program_name FROM "
                            + "all_scheduler_chain_steps WHERE owner || '.' || chain_name = ? ORDER BY step_name")) {
                        chain.setString(1, action.contains(".") ? action.replace("\"", "")
                                : job.owner() + "." + action.replace("\"", ""));
                        try (ResultSet s = chain.executeQuery()) {
                            while (s.next()) {
                                steps.add(new JobStep(s.getString(1), type, s.getString(2), "", "", null, null, 0, 0,
                                        ""));
                            }
                        }
                    }
                } else {
                    steps.add(new JobStep(job.name(), type == null ? "PROGRAM" : type,
                            action == null ? program : action, "", "", null, null, 0, 0, ""));
                }
                List<JobSchedule> schedules = new ArrayList<>();
                String owner = rs.getString(4);
                String schedule = rs.getString(5);
                String repeat = rs.getString(7);
                OffsetDateTime start = rs.getObject(8, OffsetDateTime.class);
                if (schedule != null && "NAMED".equals(rs.getString(6))) {
                    for (String[] r : rows(c, "SELECT repeat_interval FROM all_scheduler_schedules WHERE owner = "
                            + lit(owner) + " AND schedule_name = " + lit(schedule), 1)) {
                        schedules.add(named(c, owner, schedule, r[0]));
                    }
                } else if (repeat != null) {
                    schedules.add(calendar("", "", repeat, List.of(job.name())));
                } else if (start != null) {
                    schedules.add(new JobSchedule("", "", true, JobSchedule.Kind.ONCE, 1, Set.of(), 0, 0,
                            start.toLocalDate(), start.toLocalTime(), null, null, 0, "", List.of(job.name())));
                }
                return new JobSpec(job.name(), job.owner(), job.category(), rs.getString(3), job.enabled(), 1, steps,
                        schedules);
            }
        }
    }

    @Override
    public String script(Connection c, ServerJob job) throws SQLException {
        try (CallableStatement cs = c.prepareCall("BEGIN DBMS_METADATA.SET_TRANSFORM_PARAM("
                + "DBMS_METADATA.SESSION_TRANSFORM, 'SQLTERMINATOR', TRUE); END;")) {
            cs.execute();
        }
        StringBuilder sb = new StringBuilder();
        // Le pianificazioni condivise non stanno nel DDL del job: vanno create prima.
        for (JobSchedule s : read(c, job).schedules()) {
            if (!s.id().isEmpty()) {
                int dot = s.id().indexOf('.');
                sb.append(ddl(c, s.id().substring(dot + 1), s.id().substring(0, dot)));
            }
        }
        return sb.append(ddl(c, job.name(), job.owner())).toString();
    }

    private static String ddl(Connection c, String name, String owner) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT DBMS_METADATA.GET_DDL('PROCOBJ', ?, ?) FROM DUAL")) {
            ps.setString(1, name);
            ps.setString(2, owner);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getString(1) != null ? rs.getString(1).strip() + "\n" : "";
            }
        }
    }

    /** Le partenze calcolate dal server stesso, nel fuso predefinito dello Scheduler. */
    @Override
    public List<ZonedDateTime> nextRuns(Connection c, JobSchedule s, int count) throws SQLException {
        if (s.kind() != JobSchedule.Kind.CALENDAR) {
            if (s.kind() != JobSchedule.Kind.ONCE || s.startDate() == null) {
                return List.of();
            }
        }
        List<String> zone = column(c, "SELECT value FROM all_scheduler_global_attribute "
                + "WHERE attribute_name = 'DEFAULT_TIMEZONE'");
        String tz = zone.isEmpty() || zone.getFirst() == null ? "+00:00" : zone.getFirst();
        if (s.kind() == JobSchedule.Kind.ONCE) {
            ZonedDateTime once = s.startDate().atTime(s.startTime()).atZone(java.time.ZoneId.of(tz));
            return once.isAfter(ZonedDateTime.now()) ? List.of(once) : List.of();
        }
        List<ZonedDateTime> out = new ArrayList<>();
        String start = (s.startDate() == null ? ZonedDateTime.now(java.time.ZoneOffset.UTC).toLocalDate()
                : s.startDate()).atTime(s.startTime()).format(WALL) + " " + tz;
        String after = OffsetDateTime.now().format(OFFSET);
        try (CallableStatement cs = c.prepareCall("DECLARE n TIMESTAMP WITH TIME ZONE; BEGIN "
                + "DBMS_SCHEDULER.EVALUATE_CALENDAR_STRING(calendar_string => ?, "
                + "start_date => TO_TIMESTAMP_TZ(?, 'YYYY-MM-DD HH24:MI:SS TZR'), "
                + "return_date_after => TO_TIMESTAMP_TZ(?, 'YYYY-MM-DD\"T\"HH24:MI:SS TZH:TZM'), next_run_date => n); "
                + "? := TO_CHAR(n, 'YYYY-MM-DD\"T\"HH24:MI:SS TZH:TZM'); END;")) {
            for (int i = 0; i < count; i++) {
                cs.setString(1, s.calendar());
                cs.setString(2, start);
                cs.setString(3, after);
                cs.registerOutParameter(4, Types.VARCHAR);
                cs.execute();
                after = cs.getString(4);
                if (after == null) {
                    break;
                }
                out.add(OffsetDateTime.parse(after, OFFSET).toZonedDateTime());
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ comandi

    private static List<AdminStatement> call(String procedure) {
        return List.of(AdminStatement.of("BEGIN\n  DBMS_SCHEDULER." + procedure + ";\nEND;"));
    }

    @Override
    public List<AdminStatement> setEnabled(ServerJob job, boolean enabled) {
        return call((enabled ? "ENABLE(" : "DISABLE(") + name(job.owner(), job.name()) + ")");
    }

    @Override
    public List<AdminStatement> start(ServerJob job, String step) {
        return call("RUN_JOB(" + name(job.owner(), job.name()) + ", use_current_session => FALSE)");
    }

    @Override
    public List<AdminStatement> stop(ServerJob job, boolean force) {
        return call("STOP_JOB(" + name(job.owner(), job.name()) + ", force => " + (force ? "TRUE" : "FALSE") + ")");
    }

    @Override
    public List<AdminStatement> delete(ServerJob job) {
        return call("DROP_JOB(" + name(job.owner(), job.name()) + ")");
    }

    @Override
    public List<AdminStatement> save(JobSpec current, JobSpec wanted) {
        if (wanted.name().isBlank()) {
            throw new ExplainedArgumentException(JobText.NAME_REQUIRED.text());
        }
        if (wanted.steps().size() > 1 && !"CHAIN".equals(wanted.steps().getFirst().type())) {
            throw new ExplainedArgumentException(JobText.ONE_STEP.text());
        }
        if (wanted.steps().isEmpty() || wanted.steps().getFirst().command().isBlank()) {
            throw new ExplainedArgumentException(JobText.STEP_REQUIRED.text());
        }
        if (wanted.schedules().size() > 1) {
            throw new ExplainedArgumentException(JobText.ONE_SCHEDULE.text());
        }
        JobSchedule schedule = wanted.schedules().isEmpty() ? null : wanted.schedules().getFirst();
        if (schedule != null && (schedule.kind() == JobSchedule.Kind.CALENDAR && schedule.calendar().isBlank()
                || schedule.kind() == JobSchedule.Kind.ONCE && schedule.startDate() == null)) {
            throw new ExplainedArgumentException(Explanation.of(JobText.SCHEDULE_INCOMPLETE, schedule.name()));
        }
        JobStep step = wanted.steps().getFirst();
        String job = name(wanted.owner(), wanted.name());
        List<String> out = new ArrayList<>();
        Map<String, String> attributes = new LinkedHashMap<>();
        if (current == null) {
            out.add("DBMS_SCHEDULER.CREATE_JOB(job_name => " + job + ", job_type => " + lit(step.type())
                    + ", job_action => " + lit(step.command()) + ", enabled => FALSE)");
        } else if (!"CHAIN".equals(step.type()) && !current.steps().equals(wanted.steps())) {
            attributes.put("job_type", step.type());
            attributes.put("job_action", step.command());
        }
        if (!wanted.category().isBlank()) {
            attributes.put("job_class", wanted.category());
        }
        attributes.put("comments", wanted.description());
        attributes.forEach((key, value) -> out.add("DBMS_SCHEDULER.SET_ATTRIBUTE(" + job + ", " + lit(key) + ", "
                + lit(value) + ")"));
        JobSchedule old = current == null || current.schedules().isEmpty() ? null : current.schedules().getFirst();
        if (schedule == null && old != null) {
            out.add("DBMS_SCHEDULER.SET_ATTRIBUTE_NULL(" + job + ", 'repeat_interval')");
            out.add("DBMS_SCHEDULER.SET_ATTRIBUTE_NULL(" + job + ", 'start_date')");
        } else if (schedule != null && (old == null || old.differs(schedule))) {
            if (!schedule.id().isEmpty()) {
                String shared = lit(schedule.id());
                if (old != null && old.id().equals(schedule.id())) {
                    out.add("DBMS_SCHEDULER.SET_ATTRIBUTE(" + shared + ", 'repeat_interval', "
                            + lit(schedule.calendar()) + ")");
                } else {
                    out.add("DBMS_SCHEDULER.SET_ATTRIBUTE(" + job + ", 'schedule_name', " + shared + ")");
                }
            } else {
                if (schedule.startDate() != null) {
                    // Il nome del fuso, non lo scarto: così l'ora resta quella anche col cambio dell'ora.
                    out.add("DECLARE tz VARCHAR2(64); BEGIN\n    "
                            + "DBMS_SCHEDULER.GET_SCHEDULER_ATTRIBUTE('default_timezone', tz);\n    "
                            + "DBMS_SCHEDULER.SET_ATTRIBUTE(" + job + ", 'start_date', TO_TIMESTAMP_TZ("
                            + lit(schedule.startDate().atTime(schedule.startTime()).format(WALL) + " ")
                            + " || tz, 'YYYY-MM-DD HH24:MI:SS TZR'));\n  END");
                }
                if (schedule.kind() == JobSchedule.Kind.CALENDAR) {
                    out.add("DBMS_SCHEDULER.SET_ATTRIBUTE(" + job + ", 'repeat_interval', " + lit(schedule.calendar())
                            + ")");
                }
            }
        }
        if (wanted.enabled()) {
            out.add("DBMS_SCHEDULER.ENABLE(" + job + ")");
        } else if (current != null && current.enabled()) {
            out.add("DBMS_SCHEDULER.DISABLE(" + job + ")");
        }
        return List.of(AdminStatement.of("BEGIN\n  " + String.join(";\n  ", out) + ";\nEND;"));
    }

    // ------------------------------------------------------------------ valori

    private static ZonedDateTime zoned(ResultSet rs, int column) throws SQLException {
        OffsetDateTime t = rs.getObject(column, OffsetDateTime.class);
        return t == null ? null : t.toZonedDateTime();
    }

    private static ServerJob.Outcome outcome(String status) {
        if (status == null) {
            return ServerJob.Outcome.NONE;
        }
        return switch (status) {
            case "SUCCEEDED" -> ServerJob.Outcome.SUCCEEDED;
            case "FAILED" -> ServerJob.Outcome.FAILED;
            case "STOPPED" -> ServerJob.Outcome.STOPPED;
            default -> ServerJob.Outcome.UNKNOWN;
        };
    }

    private static List<String[]> rows(Connection c, String sql, int columns) throws SQLException {
        List<String[]> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String[] row = new String[columns];
                for (int i = 0; i < columns; i++) {
                    row[i] = rs.getString(i + 1);
                }
                out.add(row);
            }
        }
        return out;
    }

    private static List<String> column(Connection c, String sql) throws SQLException {
        return rows(c, sql, 1).stream().map(r -> r[0]).toList();
    }

    @Override
    public List<deer.client.db.jobs.JobObjectKind> objectKinds() {
        return new OracleJobObjects(plugin).kinds();
    }
}
