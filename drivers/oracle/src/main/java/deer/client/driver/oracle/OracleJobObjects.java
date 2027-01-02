package deer.client.driver.oracle;

import static deer.client.db.jobs.JobFields.area;
import static deer.client.db.jobs.JobFields.check;
import static deer.client.db.jobs.JobFields.choice;
import static deer.client.db.jobs.JobFields.number;
import static deer.client.db.jobs.JobFields.on;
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
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Programmi, orari, classi, finestre, catene e job di DBMS_JOB. */
final class OracleJobObjects {
    private static final Pattern EVERY = Pattern.compile("(?i)(?:SYSDATE|SYSTIMESTAMP)\\+(\\d+)(?:/(\\d+))?");

    private final OraclePlugin plugin;

    OracleJobObjects(OraclePlugin plugin) {
        this.plugin = plugin;
    }

    private String lit(String text) {
        return plugin.stringLiteral(text);
    }

    private String full(String owner, String name) {
        return (owner == null || owner.isBlank() ? "" : plugin.quoteIdentifier(owner) + ".")
                + plugin.quoteIdentifier(name);
    }

    /** {@code schema.nome} scritto dall'utente: il nome non quotato vale in maiuscole. */
    private String qualified(String typed) {
        if (typed.contains("\"")) {
            return typed;
        }
        int dot = typed.indexOf('.');
        String upper = typed.toUpperCase(java.util.Locale.ROOT);
        return dot < 0 ? full("", upper) : full(upper.substring(0, dot), upper.substring(dot + 1));
    }

    private static AdminStatement call(String body) {
        return AdminStatement.of("BEGIN DBMS_SCHEDULER." + body + "; END;");
    }

    private AdminStatement attribute(String object, String name, String value) {
        return call(value.isEmpty() ? "SET_ATTRIBUTE_NULL(name => " + lit(object) + ", attribute => " + lit(name) + ")"
                : "SET_ATTRIBUTE(name => " + lit(object) + ", attribute => " + lit(name) + ", value => " + value + ")");
    }

    /** Un attributo per ogni valore cambiato, con il valore scritto come vuole il suo tipo. */
    private List<AdminStatement> changed(String object, Map<String, String> row, Map<String, String> v,
            Map<String, Function<String, String>> attributes) {
        List<AdminStatement> out = new ArrayList<>();
        attributes.forEach((id, write) -> {
            String now = value(v, id);
            if (!now.equals(value(row, id))) {
                out.add(attribute(object, id, now.isEmpty() ? "" : write.apply(now)));
            }
        });
        return out;
    }

    private static Map<String, Function<String, String>> ordered(Object... pairs) {
        Map<String, Function<String, String>> out = new java.util.LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            @SuppressWarnings("unchecked")
            Function<String, String> write = (Function<String, String>) pairs[i + 1];
            out.put((String) pairs[i], write);
        }
        return out;
    }

    private String timestamp(String text) {
        return "TO_TIMESTAMP_TZ(" + lit(text) + ", 'YYYY-MM-DD HH24:MI:SS TZH:TZM')";
    }

    List<JobObjectKind> kinds() {
        return List.of(programs(), schedules(), classes(), windows(), chains(), steps(), rules(), oldJobs());
    }

    private JobObjectKind programs() {
        Function<String, String> string = this::lit;
        Function<String, String> plain = s -> s;
        return new JobObjectKind("program", JobObjectText.PROGRAM.text(),
                "SELECT program_name AS name, owner, program_type, program_action, number_of_arguments, enabled, "
                        + "comments FROM all_scheduler_programs ORDER BY owner, program_name",
                List.of(text("name", JobObjectText.NAME),
                        choice("program_type", JobObjectText.TYPE, "PLSQL_BLOCK", "STORED_PROCEDURE", "EXECUTABLE"),
                        area("program_action", JobObjectText.ACTION),
                        text("number_of_arguments", JobObjectText.ARGUMENTS),
                        check("enabled", JobObjectText.ENABLED), text("comments", JobObjectText.COMMENTS)),
                v -> List.of(call("CREATE_PROGRAM(program_name => "
                        + lit(qualified(required(v, "name", JobObjectText.NAME))) + ", program_type => "
                        + lit(value(v, "program_type")) + ", program_action => "
                        + lit(required(v, "program_action", JobObjectText.ACTION)) + ", number_of_arguments => "
                        + number(v, "number_of_arguments", JobObjectText.ARGUMENTS, 0) + ", enabled => "
                        + (on(v, "enabled") ? "TRUE" : "FALSE") + ", comments => " + lit(value(v, "comments")) + ")")),
                (row, v) -> {
                    String object = full(row.get("owner"), row.get("name"));
                    List<AdminStatement> out = changed(object, row, v, ordered("program_type", string,
                            "program_action", string, "number_of_arguments", plain, "comments", string));
                    if (on(v, "enabled") != on(row, "enabled") || !out.isEmpty() && on(v, "enabled")) {
                        // Un attributo cambiato può spegnere il programma: lo si riabilita dopo.
                        out.add(call((on(v, "enabled") ? "ENABLE(" : "DISABLE(") + lit(object) + ")"));
                    }
                    return out;
                },
                row -> List.of(call("DROP_PROGRAM(program_name => " + lit(full(row.get("owner"), row.get("name")))
                        + ")")), List.of());
    }

    private JobObjectKind schedules() {
        String format = "'YYYY-MM-DD HH24:MI:SS TZH:TZM'";
        return new JobObjectKind("schedule", JobObjectText.SCHEDULE.text(),
                "SELECT schedule_name AS name, owner, TO_CHAR(start_date, " + format + ") AS start_date, "
                        + "repeat_interval, TO_CHAR(end_date, " + format + ") AS end_date, comments "
                        + "FROM all_scheduler_schedules ORDER BY owner, schedule_name",
                List.of(text("name", JobObjectText.NAME), text("start_date", JobObjectText.START),
                        text("repeat_interval", JobObjectText.REPEAT), text("end_date", JobObjectText.END),
                        text("comments", JobObjectText.COMMENTS)),
                v -> {
                    String start = value(v, "start_date");
                    String end = value(v, "end_date");
                    return List.of(call("CREATE_SCHEDULE(schedule_name => "
                            + lit(qualified(required(v, "name", JobObjectText.NAME)))
                            + (start.isEmpty() ? "" : ", start_date => " + timestamp(start))
                            + ", repeat_interval => " + lit(required(v, "repeat_interval", JobObjectText.REPEAT))
                            + (end.isEmpty() ? "" : ", end_date => " + timestamp(end)) + ", comments => "
                            + lit(value(v, "comments")) + ")"));
                },
                (row, v) -> changed(full(row.get("owner"), row.get("name")), row, v,
                        ordered("start_date", (Function<String, String>) this::timestamp, "repeat_interval",
                                (Function<String, String>) this::lit, "end_date",
                                (Function<String, String>) this::timestamp, "comments",
                                (Function<String, String>) this::lit)),
                row -> List.of(call("DROP_SCHEDULE(schedule_name => " + lit(full(row.get("owner"), row.get("name")))
                        + ")")), List.of());
    }

    private JobObjectKind classes() {
        Function<String, String> string = this::lit;
        return new JobObjectKind("class", JobObjectText.JOB_CLASS.text(),
                "SELECT job_class_name AS name, resource_consumer_group, service, logging_level, log_history, "
                        + "comments FROM all_scheduler_job_classes ORDER BY job_class_name",
                List.of(text("name", JobObjectText.NAME),
                        text("resource_consumer_group", JobObjectText.CONSUMER_GROUP),
                        text("service", JobObjectText.SERVICE),
                        choice("logging_level", JobObjectText.LOGGING, "OFF", "RUNS", "FAILED RUNS", "FULL"),
                        text("log_history", JobObjectText.LOG_HISTORY), text("comments", JobObjectText.COMMENTS)),
                v -> {
                    String name = qualified(required(v, "name", JobObjectText.NAME));
                    String group = value(v, "resource_consumer_group");
                    String service = value(v, "service");
                    String level = value(v, "logging_level").replace(' ', '_');
                    return List.of(call("CREATE_JOB_CLASS(job_class_name => " + lit(name)
                            + (group.isEmpty() ? "" : ", resource_consumer_group => " + lit(group))
                            + (service.isEmpty() ? "" : ", service => " + lit(service))
                            + ", logging_level => DBMS_SCHEDULER.LOGGING_" + level
                            + (value(v, "log_history").isEmpty() ? ""
                                    : ", log_history => " + number(v, "log_history", JobObjectText.LOG_HISTORY, 30))
                            + ", comments => " + lit(value(v, "comments")) + ")"));
                },
                (row, v) -> changed(full("SYS", row.get("name")), row, v, ordered("resource_consumer_group", string,
                        "service", string, "logging_level",
                        (Function<String, String>) s -> "DBMS_SCHEDULER.LOGGING_" + s.replace(' ', '_'),
                        "log_history", (Function<String, String>) s -> s, "comments", string)),
                row -> List.of(call("DROP_JOB_CLASS(job_class_name => " + lit(full("SYS", row.get("name"))) + ")")),
                List.of());
    }

    private JobObjectKind windows() {
        Function<String, String> string = this::lit;
        return new JobObjectKind("window", JobObjectText.WINDOW.text(),
                "SELECT window_name AS name, resource_plan, repeat_interval, EXTRACT(DAY FROM duration) * 1440 "
                        + "+ EXTRACT(HOUR FROM duration) * 60 + EXTRACT(MINUTE FROM duration) AS duration, "
                        + "window_priority, comments, enabled, active FROM all_scheduler_windows ORDER BY window_name",
                List.of(text("name", JobObjectText.NAME), text("resource_plan", JobObjectText.RESOURCE_PLAN),
                        text("repeat_interval", JobObjectText.REPEAT), text("duration", JobObjectText.DURATION),
                        choice("window_priority", JobObjectText.PRIORITY, "LOW", "HIGH"),
                        text("comments", JobObjectText.COMMENTS)),
                v -> List.of(call("CREATE_WINDOW(window_name => "
                        + lit(qualified(required(v, "name", JobObjectText.NAME))) + ", resource_plan => "
                        + lit(value(v, "resource_plan")) + ", repeat_interval => "
                        + lit(required(v, "repeat_interval", JobObjectText.REPEAT)) + ", duration => "
                        + minutes(String.valueOf(number(v, "duration", JobObjectText.DURATION, 60)))
                        + ", window_priority => " + lit(value(v, "window_priority")) + ", comments => "
                        + lit(value(v, "comments")) + ")")),
                (row, v) -> changed(full("SYS", row.get("name")), row, v, ordered("resource_plan", string,
                        "repeat_interval", string, "duration", (Function<String, String>) OracleJobObjects::minutes,
                        "window_priority", string, "comments", string)),
                row -> List.of(call("DROP_WINDOW(window_name => " + lit(full("SYS", row.get("name"))) + ")")),
                List.of());
    }

    private static String minutes(String n) {
        return "NUMTODSINTERVAL(" + Integer.parseInt(n) + ", 'MINUTE')";
    }

    private JobObjectKind chains() {
        return new JobObjectKind("chain", JobObjectText.CHAIN.text(),
                "SELECT chain_name AS name, owner, enabled, number_of_rules, number_of_steps, comments "
                        + "FROM all_scheduler_chains ORDER BY owner, chain_name",
                List.of(text("name", JobObjectText.NAME), check("enabled", JobObjectText.ENABLED),
                        text("comments", JobObjectText.COMMENTS)),
                v -> {
                    String name = qualified(required(v, "name", JobObjectText.NAME));
                    List<AdminStatement> out = new ArrayList<>(List.of(call("CREATE_CHAIN(chain_name => " + lit(name)
                            + ", comments => " + lit(value(v, "comments")) + ")")));
                    if (on(v, "enabled")) {
                        out.add(call("ENABLE(" + lit(name) + ")"));
                    }
                    return out;
                },
                (row, v) -> {
                    String object = full(row.get("owner"), row.get("name"));
                    List<AdminStatement> out = changed(object, row, v,
                            ordered("comments", (Function<String, String>) this::lit));
                    if (on(v, "enabled") != on(row, "enabled")) {
                        out.add(call((on(v, "enabled") ? "ENABLE(" : "DISABLE(") + lit(object) + ")"));
                    }
                    return out;
                },
                row -> List.of(call("DROP_CHAIN(chain_name => " + lit(full(row.get("owner"), row.get("name")))
                        + ")")), List.of());
    }

    private JobObjectKind steps() {
        return new JobObjectKind("chain-step", JobObjectText.CHAIN_STEP.text(),
                "SELECT step_name AS name, owner || '.' || chain_name AS chain, CASE WHEN program_owner IS NULL "
                        + "THEN program_name ELSE program_owner || '.' || program_name END AS program, skip, pause, "
                        + "owner, chain_name FROM all_scheduler_chain_steps ORDER BY owner, chain_name, step_name",
                List.of(text("chain", JobObjectText.CHAIN_NAME), text("name", JobObjectText.STEP),
                        text("program", JobObjectText.PROGRAM_NAME), check("skip", JobObjectText.SKIP),
                        check("pause", JobObjectText.PAUSE)),
                v -> {
                    String chain = qualified(required(v, "chain", JobObjectText.CHAIN_NAME));
                    String step = required(v, "name", JobObjectText.STEP);
                    List<AdminStatement> out = new ArrayList<>(List.of(define(chain, step, v)));
                    flags(chain, step, Map.of(), v, out);
                    return out;
                },
                (row, v) -> {
                    String chain = full(row.get("owner"), row.get("chain_name"));
                    String step = row.get("name");
                    List<AdminStatement> out = new ArrayList<>();
                    Map<String, String> before = row;
                    if (!value(row, "program").equals(value(v, "program"))) {
                        out.add(dropStep(chain, step));
                        out.add(define(chain, step, v));
                        before = Map.of();
                    }
                    flags(chain, step, before, v, out);
                    return out;
                },
                row -> List.of(dropStep(full(row.get("owner"), row.get("chain_name")), row.get("name"))), List.of());
    }

    private AdminStatement define(String chain, String step, Map<String, String> v) {
        return call("DEFINE_CHAIN_STEP(chain_name => " + lit(chain) + ", step_name => " + lit(step)
                + ", program_name => " + lit(qualified(required(v, "program", JobObjectText.PROGRAM_NAME))) + ")");
    }

    private AdminStatement dropStep(String chain, String step) {
        return call("DROP_CHAIN_STEP(chain_name => " + lit(chain) + ", step_name => " + lit(step) + ")");
    }

    private void flags(String chain, String step, Map<String, String> row, Map<String, String> v,
            List<AdminStatement> out) {
        for (String flag : List.of("skip", "pause")) {
            if (on(v, flag) != on(row, flag)) {
                out.add(call("ALTER_CHAIN(chain_name => " + lit(chain) + ", step_name => " + lit(step)
                        + ", attribute => " + lit(flag.toUpperCase(java.util.Locale.ROOT)) + ", value => "
                        + (on(v, flag) ? "TRUE" : "FALSE") + ")"));
            }
        }
    }

    private JobObjectKind rules() {
        Function<Map<String, String>, AdminStatement> define = v -> call("DEFINE_CHAIN_RULE(chain_name => "
                + lit(qualified(required(v, "chain", JobObjectText.CHAIN_NAME))) + ", condition => "
                + lit(required(v, "condition", JobObjectText.RULE_CONDITION)) + ", action => "
                + lit(required(v, "action", JobObjectText.RULE_ACTION))
                + (value(v, "name").isEmpty() ? "" : ", rule_name => " + lit(value(v, "name"))) + ")");
        Function<Map<String, String>, AdminStatement> drop = row -> call("DROP_CHAIN_RULE(chain_name => "
                + lit(full(row.get("owner"), row.get("chain_name"))) + ", rule_name => " + lit(row.get("name")) + ")");
        return new JobObjectKind("chain-rule", JobObjectText.CHAIN_RULE.text(),
                "SELECT rule_name AS name, owner || '.' || chain_name AS chain, condition, action, owner, chain_name "
                        + "FROM all_scheduler_chain_rules ORDER BY owner, chain_name, rule_name",
                List.of(text("chain", JobObjectText.CHAIN_NAME), text("name", JobObjectText.NAME),
                        area("condition", JobObjectText.RULE_CONDITION), text("action", JobObjectText.RULE_ACTION)),
                v -> List.of(define.apply(v)),
                (row, v) -> List.of(drop.apply(row), define.apply(v)),
                row -> List.of(drop.apply(row)), List.of());
    }

    private JobObjectKind oldJobs() {
        return new JobObjectKind("dbms-job", JobObjectText.OLD_JOB.text(),
                "SELECT job AS name, schema_user, what, interval, TO_CHAR(next_date, 'YYYY-MM-DD HH24:MI:SS') "
                        + "AS next_date, broken, failures FROM all_jobs ORDER BY job",
                List.of(), null, null, null,
                List.of(new JobObjectKind.Action(JobObjectText.TO_SCHEDULER.text(),
                        row -> new ObjectForm(JobObjectText.TO_SCHEDULER.text(), List.of(), v -> toScheduler(row)))));
    }

    /** La ripetizione dello Scheduler per le forme più comuni di intervallo, altrimenti {@code null}. */
    static String repeat(String interval) {
        String compact = interval == null ? "" : interval.replaceAll("\\s", "");
        if (compact.isEmpty() || compact.equalsIgnoreCase("null")) {
            return "";
        }
        Matcher m = EVERY.matcher(compact);
        if (!m.matches()) {
            return null;
        }
        long days = Long.parseLong(m.group(1));
        long part = m.group(2) == null ? 1 : Long.parseLong(m.group(2));
        if (part == 0 || days == 0 || 86400 * days % part != 0) {
            return null;
        }
        long seconds = 86400 * days / part;
        for (var unit : new Object[][] {{"DAILY", 86400L}, {"HOURLY", 3600L}, {"MINUTELY", 60L}}) {
            long size = (Long) unit[1];
            if (seconds % size == 0) {
                return "FREQ=" + unit[0] + ";INTERVAL=" + seconds / size;
            }
        }
        return "FREQ=SECONDLY;INTERVAL=" + seconds;
    }

    /** Il job nuovo e la rimozione del vecchio; un intervallo che non si traduce lascia il nuovo spento. */
    List<AdminStatement> toScheduler(Map<String, String> row) {
        String repeat = repeat(row.get("interval"));
        String note = repeat == null ? "DBMS_JOB " + row.get("name") + ", interval: " + row.get("interval")
                : "DBMS_JOB " + row.get("name");
        List<AdminStatement> out = new ArrayList<>();
        out.add(call("CREATE_JOB(job_name => " + lit(full(row.get("schema_user"), "DBMS_JOB_" + row.get("name")))
                + ", job_type => 'PLSQL_BLOCK', job_action => " + lit("BEGIN " + row.get("what") + " END;")
                + ", start_date => CAST(TO_TIMESTAMP(" + lit(row.get("next_date")) + ", 'YYYY-MM-DD HH24:MI:SS') "
                + "AS TIMESTAMP WITH TIME ZONE)"
                + (repeat == null || repeat.isEmpty() ? "" : ", repeat_interval => " + lit(repeat))
                + ", enabled => " + (repeat != null && !"Y".equals(row.get("broken")) ? "TRUE" : "FALSE")
                + ", comments => " + lit(note) + ")"));
        if (repeat != null) {
            out.add(AdminStatement.of("BEGIN DBMS_IJOB.REMOVE(" + Integer.parseInt(row.get("name"))
                    + "); COMMIT; END;"));
        }
        return out;
    }
}
