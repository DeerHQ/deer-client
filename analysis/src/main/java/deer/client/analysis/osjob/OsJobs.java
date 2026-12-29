package deer.client.analysis.osjob;

import deer.client.analysis.schedule.CronExpression;
import deer.client.analysis.schedule.Schedule;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * I file che registrano un'attività pianificata nel sistema operativo,
 * perché parta anche ad applicazione chiusa: un agente launchd su macOS,
 * un'attività dell'Utilità di pianificazione (XML per {@code schtasks}) su
 * Windows, un timer systemd dell'utente su Linux (o, in alternativa, una
 * riga di crontab). Il comando eseguito è la CLI di Deer Client: nei file
 * ci sono solo nomi, mai segreti, che la CLI legge dall'archivio delle
 * credenziali.
 */
public final class OsJobs {
    /** Combinazioni massime di un'espressione cron tradotta in più intervalli di launchd. */
    static final int MAX_ENTRIES = 96;

    /** I trigger che un'attività di Windows può avere: {@code maxOccurs} di {@code triggersType} nello schema. */
    static final int MAX_WINDOWS_TRIGGERS = 48;

    /** Il sistema operativo. */
    public enum Os {
        MACOS, WINDOWS, LINUX;

        /** Il sistema su cui gira l'applicazione. */
        public static Os current() {
            String name = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            return name.contains("mac") ? MACOS : name.contains("win") ? WINDOWS : LINUX;
        }
    }

    /**
     * Che cosa registrare.
     *
     * @param id identificatore del job, con sole lettere, cifre e trattini
     * @param title il nome da mostrare nel sistema
     * @param command il programma e gli argomenti
     * @param schedule quando
     * @param logFile il file in cui scrivere l'output, dove il sistema lo permette
     */
    public record JobSpec(String id, String title, List<String> command, Schedule schedule, Path logFile) {
        /** Controlla i campi. */
        public JobSpec {
            Objects.requireNonNull(id, "id");
            if (!id.matches("[A-Za-z0-9-]{1,64}")) {
                throw OsJobProblem.BAD_ID.refuse(id);
            }
            title = title == null ? id : title;
            command = List.copyOf(command);
            if (command.isEmpty()) {
                throw OsJobProblem.NO_COMMAND.refuse();
            }
            Objects.requireNonNull(schedule, "schedule");
        }
    }

    /**
     * Un file da scrivere.
     *
     * @param path dove
     * @param content il contenuto
     * @param charset la codifica
     */
    public record GeneratedFile(Path path, String content, Charset charset) {}

    /**
     * Il job per un sistema.
     *
     * @param os il sistema
     * @param files i file da scrivere
     * @param install i comandi che lo registrano, da eseguire dopo aver scritto i file
     * @param uninstall i comandi che lo tolgono
     * @param crontabLine su Linux, la riga equivalente per crontab nel fuso di questo computer; vuota altrove o se
     *     non si può scrivere
     */
    public record OsJob(Os os, List<GeneratedFile> files, List<List<String>> install, List<List<String>> uninstall,
            String crontabLine) {}

    private OsJobs() {}

    /**
     * Prepara il job.
     *
     * @param home la cartella dell'utente
     * @param configDir la cartella di configurazione di Deer Client
     * @throws IllegalArgumentException se la pianificazione non si traduce per quel sistema
     */
    public static OsJob generate(Os os, JobSpec spec, Path home, Path configDir) {
        return switch (os) {
            case MACOS -> launchd(spec, home);
            case WINDOWS -> windows(spec, configDir);
            case LINUX -> systemd(spec, home);
        };
    }

    // ------------------------------------------------------------------ macOS

    static OsJob launchd(JobSpec spec, Path home) {
        String label = "deer.client.job." + spec.id();
        Path file = home.resolve("Library").resolve("LaunchAgents").resolve(label + ".plist");
        StringBuilder b = new StringBuilder();
        b.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        b.append("<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" "
                + "\"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n");
        b.append("<plist version=\"1.0\">\n<dict>\n");
        b.append("  <key>Label</key>\n  <string>").append(xml(label)).append("</string>\n");
        b.append("  <key>ProgramArguments</key>\n  <array>\n");
        for (String arg : spec.command()) {
            b.append("    <string>").append(xml(arg)).append("</string>\n");
        }
        b.append("  </array>\n");
        Schedule s = spec.schedule();
        if (s.kind() == Schedule.Kind.EVERY_MINUTES) {
            b.append("  <key>StartInterval</key>\n  <integer>").append(s.minutes() * 60).append("</integer>\n");
        } else {
            List<List<int[]>> entries = calendarEntries(s);
            b.append("  <key>StartCalendarInterval</key>\n");
            if (entries.size() == 1) {
                dict(b, entries.getFirst(), "  ");
            } else {
                b.append("  <array>\n");
                for (List<int[]> e : entries) {
                    dict(b, e, "    ");
                }
                b.append("  </array>\n");
            }
        }
        if (spec.logFile() != null) {
            b.append("  <key>StandardOutPath</key>\n  <string>").append(xml(spec.logFile().toString()))
                    .append("</string>\n");
            b.append("  <key>StandardErrorPath</key>\n  <string>").append(xml(spec.logFile().toString()))
                    .append("</string>\n");
        }
        b.append("  <key>RunAtLoad</key>\n  <false/>\n");
        b.append("</dict>\n</plist>\n");
        return new OsJob(Os.MACOS, List.of(new GeneratedFile(file, b.toString(), StandardCharsets.UTF_8)),
                List.of(List.of("launchctl", "load", "-w", file.toString())),
                List.of(List.of("launchctl", "unload", "-w", file.toString())), "");
    }

    /** Le chiavi di launchd: Month, Day, Weekday, Hour, Minute; un elemento è {chiave, valore}. */
    private static final String[] LAUNCHD_KEYS = {"Month", "Day", "Weekday", "Hour", "Minute"};

    private static void dict(StringBuilder b, List<int[]> entry, String indent) {
        b.append(indent).append("<dict>\n");
        for (int[] kv : entry) {
            b.append(indent).append("  <key>").append(LAUNCHD_KEYS[kv[0]]).append("</key>\n").append(indent)
                    .append("  <integer>").append(kv[1]).append("</integer>\n");
        }
        b.append(indent).append("</dict>\n");
    }

    /** Gli intervalli di calendario di launchd: ogni voce è una lista di coppie {indice chiave, valore}. */
    static List<List<int[]>> calendarEntries(Schedule s) {
        List<List<int[]>> out = new ArrayList<>();
        switch (s.kind()) {
            case DAILY -> out.add(List.of(new int[] {3, s.localTime().getHour()},
                    new int[] {4, s.localTime().getMinute()}));
            case WEEKLY -> {
                for (DayOfWeek d : s.days()) {
                    out.add(List.of(new int[] {2, d.getValue() % 7}, new int[] {3, s.localTime().getHour()},
                            new int[] {4, s.localTime().getMinute()}));
                }
            }
            case CRON -> {
                CronExpression c = CronExpression.parse(s.cron());
                List<Integer> months = c.months().size() == 12 ? List.of(-1) : c.months();
                List<Integer> hours = c.hours().size() == 24 ? List.of(-1) : c.hours();
                List<Integer> minutes = c.minutes().size() == 60 ? List.of(-1) : c.minutes();
                // launchd fa scattare il job se coincide il giorno del mese o quello della settimana.
                if (!c.daysAreAlternatives() && c.dayOfMonthRestricted() && c.dayOfWeekRestricted()) {
                    throw OsJobProblem.MACOS_MIXED_DAYS.refuse();
                }
                List<int[]> dayParts = new ArrayList<>();
                if (c.dayOfMonthRestricted()) {
                    c.daysOfMonth().forEach(d -> dayParts.add(new int[] {1, d}));
                }
                if (c.dayOfWeekRestricted()) {
                    c.daysOfWeek().forEach(d -> dayParts.add(new int[] {2, d.getValue() % 7}));
                }
                if (dayParts.isEmpty()) {
                    dayParts.add(null);
                }
                long total = (long) months.size() * hours.size() * minutes.size() * dayParts.size();
                if (total > MAX_ENTRIES) {
                    throw OsJobProblem.TOO_MANY_COMBINATIONS.refuse(total, MAX_ENTRIES);
                }
                for (int month : months) {
                    for (int[] day : dayParts) {
                        for (int hour : hours) {
                            for (int minute : minutes) {
                                List<int[]> e = new ArrayList<>();
                                if (month >= 0) {
                                    e.add(new int[] {0, month});
                                }
                                if (day != null) {
                                    e.add(day);
                                }
                                if (hour >= 0) {
                                    e.add(new int[] {3, hour});
                                }
                                if (minute >= 0) {
                                    e.add(new int[] {4, minute});
                                }
                                out.add(e);
                            }
                        }
                    }
                }
            }
            case EVERY_MINUTES -> throw OsJobProblem.NOT_A_CALENDAR_INTERVAL.refuse();
        }
        return out;
    }

    // ---------------------------------------------------------------- Windows

    static OsJob windows(JobSpec spec, Path configDir) {
        Path file = configDir.resolve("jobs").resolve(spec.id() + ".xml");
        // Con l'id: due pianificazioni della stessa attività non si sostituiscono a vicenda.
        String taskName = "Deer Client\\" + spec.title().replaceAll("[\\\\/:*?\"<>|]", "_") + " " + spec.id();
        StringBuilder b = new StringBuilder();
        b.append("<?xml version=\"1.0\" encoding=\"UTF-16\"?>\r\n");
        b.append("<Task version=\"1.2\" xmlns=\"http://schemas.microsoft.com/windows/2004/02/mit/task\">\r\n");
        b.append("  <RegistrationInfo>\r\n    <Description>").append(xml("Deer Client: " + spec.title()))
                .append("</Description>\r\n  </RegistrationInfo>\r\n");
        b.append("  <Triggers>\r\n");
        for (String trigger : windowsTriggers(spec.schedule())) {
            b.append(trigger);
        }
        b.append("  </Triggers>\r\n");
        b.append("  <Settings>\r\n    <MultipleInstancesPolicy>IgnoreNew</MultipleInstancesPolicy>\r\n"
                + "    <DisallowStartIfOnBatteries>false</DisallowStartIfOnBatteries>\r\n"
                + "    <StopIfGoingOnBatteries>false</StopIfGoingOnBatteries>\r\n"
                + "    <StartWhenAvailable>false</StartWhenAvailable>\r\n    <Enabled>true</Enabled>\r\n"
                + "  </Settings>\r\n");
        b.append("  <Actions Context=\"Author\">\r\n    <Exec>\r\n      <Command>").append(xml(spec.command().getFirst()))
                .append("</Command>\r\n");
        if (spec.command().size() > 1) {
            b.append("      <Arguments>").append(xml(spec.command().subList(1, spec.command().size()).stream()
                    .map(OsJobs::windowsArgument).collect(Collectors.joining(" ")))).append("</Arguments>\r\n");
        }
        b.append("    </Exec>\r\n  </Actions>\r\n</Task>\r\n");
        return new OsJob(Os.WINDOWS, List.of(new GeneratedFile(file, b.toString(), StandardCharsets.UTF_16)),
                List.of(List.of("schtasks", "/Create", "/TN", taskName, "/XML", file.toString(), "/F")),
                List.of(List.of("schtasks", "/Delete", "/TN", taskName, "/F")), "");
    }

    private static final String START = "2026-01-01T";

    static List<String> windowsTriggers(Schedule s) {
        List<String> out = new ArrayList<>();
        switch (s.kind()) {
            case DAILY -> out.add(calendar(s.localTime(), "<ScheduleByDay><DaysInterval>1</DaysInterval></ScheduleByDay>"));
            case WEEKLY -> out.add(calendar(s.localTime(), byWeek(s.days())));
            case EVERY_MINUTES -> out.add("    <TimeTrigger>\r\n      <Repetition>\r\n        <Interval>PT" + s.minutes()
                    + "M</Interval>\r\n      </Repetition>\r\n      <StartBoundary>" + START
                    + "00:00:00</StartBoundary>\r\n      <Enabled>true</Enabled>\r\n    </TimeTrigger>\r\n");
            case CRON -> {
                CronExpression c = CronExpression.parse(s.cron());
                boolean allMonths = c.months().size() == 12;
                if (c.dayOfWeekRestricted() && (c.dayOfMonthRestricted() || !allMonths)) {
                    throw OsJobProblem.WINDOWS_MIXED_DAYS.refuse();
                }
                long total = (long) c.hours().size() * c.minutes().size();
                if (total > MAX_WINDOWS_TRIGGERS) {
                    throw OsJobProblem.WINDOWS_TOO_MANY_TIMES.refuse(total, MAX_WINDOWS_TRIGGERS);
                }
                String schedule;
                if (c.dayOfWeekRestricted()) {
                    schedule = byWeek(c.daysOfWeek());
                } else if (c.dayOfMonthRestricted() || !allMonths) {
                    StringBuilder m = new StringBuilder("<ScheduleByMonth><DaysOfMonth>");
                    c.daysOfMonth().forEach(d -> m.append("<Day>").append(d).append("</Day>"));
                    m.append("</DaysOfMonth><Months>");
                    c.months().forEach(n -> m.append('<').append(MONTH_NAMES[n - 1]).append("/>"));
                    m.append("</Months></ScheduleByMonth>");
                    schedule = m.toString();
                } else {
                    schedule = "<ScheduleByDay><DaysInterval>1</DaysInterval></ScheduleByDay>";
                }
                for (int h : c.hours()) {
                    for (int min : c.minutes()) {
                        out.add(calendar(LocalTime.of(h, min), schedule));
                    }
                }
            }
        }
        return out;
    }

    private static final String[] MONTH_NAMES = {"January", "February", "March", "April", "May", "June", "July",
        "August", "September", "October", "November", "December"};

    private static String byWeek(List<DayOfWeek> days) {
        StringBuilder b = new StringBuilder("<ScheduleByWeek><DaysOfWeek>");
        for (DayOfWeek d : days) {
            b.append('<').append(d.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH)).append("/>");
        }
        return b.append("</DaysOfWeek><WeeksInterval>1</WeeksInterval></ScheduleByWeek>").toString();
    }

    private static String calendar(LocalTime t, String schedule) {
        return "    <CalendarTrigger>\r\n      <StartBoundary>" + START
                + String.format(Locale.ROOT, "%02d:%02d:00", t.getHour(), t.getMinute())
                + "</StartBoundary>\r\n      <Enabled>true</Enabled>\r\n      " + schedule
                + "\r\n    </CalendarTrigger>\r\n";
    }

    /** Un argomento per la riga di comando di Windows (le regole di CommandLineToArgvW). */
    static String windowsArgument(String arg) {
        if (!arg.isEmpty() && arg.chars().noneMatch(c -> c == ' ' || c == '\t' || c == '"')) {
            return arg;
        }
        StringBuilder b = new StringBuilder("\"");
        int backslashes = 0;
        for (char c : arg.toCharArray()) {
            if (c == '\\') {
                backslashes++;
                continue;
            }
            if (c == '"') {
                b.append("\\".repeat(backslashes * 2 + 1)).append('"');
            } else {
                b.append("\\".repeat(backslashes)).append(c);
            }
            backslashes = 0;
        }
        b.append("\\".repeat(backslashes * 2)).append('"');
        return b.toString();
    }

    // ------------------------------------------------------------------ Linux

    static OsJob systemd(JobSpec spec, Path home) {
        String unit = "deer-client-" + spec.id();
        Path dir = home.resolve(".config").resolve("systemd").resolve("user");
        Path service = dir.resolve(unit + ".service");
        Path timer = dir.resolve(unit + ".timer");
        String serviceText = "[Unit]\nDescription=" + systemdText("Deer Client: " + spec.title()) + "\n\n[Service]\n"
                + "Type=oneshot\nExecStart=" + spec.command().stream().map(OsJobs::systemdArgument)
                        .collect(Collectors.joining(" ")) + "\n";
        StringBuilder t = new StringBuilder("[Unit]\nDescription=" + systemdText("Deer Client: " + spec.title())
                + "\n\n[Timer]\n");
        Schedule s = spec.schedule();
        if (s.kind() == Schedule.Kind.EVERY_MINUTES) {
            t.append("OnActiveSec=").append(s.minutes()).append("min\nOnUnitActiveSec=").append(s.minutes())
                    .append("min\n");
        } else {
            for (String calendar : onCalendar(s)) {
                t.append("OnCalendar=").append(calendar).append('\n');
            }
        }
        t.append("Persistent=false\nUnit=").append(unit).append(".service\n\n[Install]\nWantedBy=timers.target\n");
        String cronLine = s.asCron(ZoneId.systemDefault()).map(c -> c + " " + spec.command().stream().map(OsJobs::shellQuote)
                .collect(Collectors.joining(" ")) + (spec.logFile() == null ? ""
                        : " >> " + shellQuote(spec.logFile().toString()) + " 2>&1")).map(l -> l.replace("%", "\\%"))
                .orElse("");
        return new OsJob(Os.LINUX, List.of(new GeneratedFile(service, serviceText, StandardCharsets.UTF_8),
                new GeneratedFile(timer, t.toString(), StandardCharsets.UTF_8)),
                List.of(List.of("systemctl", "--user", "daemon-reload"),
                        List.of("systemctl", "--user", "enable", "--now", unit + ".timer")),
                List.of(List.of("systemctl", "--user", "disable", "--now", unit + ".timer")), cronLine);
    }

    private static final String[] SYSTEMD_DAYS = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};

    /** Le espressioni {@code OnCalendar}; più d'una quando il cron vale per giorno del mese o della settimana. */
    static List<String> onCalendar(Schedule s) {
        return switch (s.kind()) {
            case DAILY -> List.of("*-*-* " + time(s.localTime()));
            case WEEKLY -> List.of(s.days().stream().map(d -> SYSTEMD_DAYS[d.getValue() - 1])
                    .collect(Collectors.joining(",")) + " *-*-* " + time(s.localTime()));
            case CRON -> {
                CronExpression c = CronExpression.parse(s.cron());
                String months = c.months().size() == 12 ? "*" : join(c.months());
                String clock = (c.hours().size() == 24 ? "*" : join(c.hours())) + ":"
                        + (c.minutes().size() == 60 ? "*" : join(c.minutes())) + ":00";
                String dow = c.daysOfWeek().stream().map(d -> SYSTEMD_DAYS[d.getValue() - 1])
                        .collect(Collectors.joining(","));
                String dom = join(c.daysOfMonth());
                if (c.daysAreAlternatives()) {
                    yield List.of("*-" + months + "-" + dom + " " + clock, dow + " *-" + months + "-* " + clock);
                }
                String prefix = c.dayOfWeekRestricted() ? dow + " " : "";
                yield List.of(prefix + "*-" + months + "-" + (c.dayOfMonthRestricted() ? dom : "*") + " " + clock);
            }
            case EVERY_MINUTES -> throw OsJobProblem.NOT_A_CALENDAR_EXPRESSION.refuse();
        };
    }

    private static String join(List<Integer> values) {
        return values.stream().map(v -> String.format(Locale.ROOT, "%02d", v)).collect(Collectors.joining(","));
    }

    private static String time(LocalTime t) {
        return String.format(Locale.ROOT, "%02d:%02d:00", t.getHour(), t.getMinute());
    }

    /** Un argomento di {@code ExecStart}: tra virgolette, con {@code %} e {@code $} raddoppiati. */
    static String systemdArgument(String arg) {
        String escaped = arg.replace("\\", "\\\\").replace("\"", "\\\"").replace("%", "%%").replace("$", "$$");
        return "\"" + escaped + "\"";
    }

    private static String systemdText(String text) {
        return text.replace("%", "%%").replaceAll("[\\r\\n]", " ");
    }

    /** Un argomento per la shell POSIX, tra apici singoli. */
    static String shellQuote(String arg) {
        return "'" + arg.replace("'", "'\\''") + "'";
    }

    private static String xml(String text) {
        StringBuilder b = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            switch (c) {
                case '&' -> b.append("&amp;");
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                case '"' -> b.append("&quot;");
                case '\'' -> b.append("&apos;");
                default -> b.append(c < 0x20 && c != '\t' && c != '\n' && c != '\r' ? ' ' : c);
            }
        }
        return b.toString();
    }
}
