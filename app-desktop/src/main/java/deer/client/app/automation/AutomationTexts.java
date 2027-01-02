package deer.client.app.automation;

import deer.client.analysis.composite.CompositeRunner;
import deer.client.analysis.composite.CompositeTask;
import deer.client.analysis.dashboard.DashboardStore;
import deer.client.analysis.dashboard.DashboardTemplates;
import deer.client.analysis.dashboard.ReadOnlySql;
import deer.client.analysis.quality.QualityRule;
import deer.client.analysis.quality.QualityRunner;
import deer.client.analysis.quality.QualityStore;
import deer.client.analysis.schedule.Schedule;
import deer.client.app.Fx;
import deer.client.app.I18n;
import java.time.format.TextStyle;
import java.util.stream.Collectors;

/**
 * Le parole di pianificatore, attività composte, qualità dei dati e controlli di sola lettura, nella
 * lingua dell'interfaccia. Il modulo {@code analysis} dà dati e identificatori e non traduce.
 *
 * <p>Ciò che si salva nella storia (etichette e log dei passi, esiti delle regole) si scrive nella
 * lingua di quel momento. Gli identificatori, come chi ha avviato un'esecuzione, restano quelli e si
 * traducono solo quando si mostrano.
 */
public final class AutomationTexts {
    private AutomationTexts() {
    }

    /** Il nome breve di un passo di un'attività composta. */
    public static String step(CompositeTask.Step step) {
        return switch (step.kind()) {
            case SCRIPT -> I18n.t("run.step.script", step.file());
            case REPORT -> I18n.t("run.step.report", step.file(), step.taskName());
            case EXPORT -> I18n.t("run.step.export", step.taskName());
            case QUERY_EXPORT -> I18n.t("run.step.queryExport", step.file());
            case TRANSFER -> I18n.t("run.step.copy", step.taskName());
            case WAIT -> I18n.t("run.step.wait", String.valueOf(step.seconds()));
            case SET -> I18n.t("run.step.set", step.taskName());
            case IMPORT -> I18n.t("run.step.import", step.file(), step.taskName());
            case PROGRAM -> I18n.t("run.step.program", step.file());
            case ZIP -> I18n.t("run.step.zip", step.file(), step.taskName());
            case SEND -> I18n.t("run.step.send", step.taskName(), step.file());
            case SCHEMA_COMPARE -> I18n.t("run.step.schemaCompare", step.file());
            case DATA_COMPARE -> I18n.t("run.step.dataCompare", step.file());
            case DOCUMENT -> I18n.t("run.step.document", step.file());
            case HEALTH -> I18n.t("run.step.health", step.file());
            case ANALYZE -> I18n.t("run.step.analyze", step.file());
        };
    }

    /**
     * Chi ha avviato un'esecuzione, da mostrare. Nei file restano {@code manuale} e
     * {@code pianificata}; {@code cli} è il nome di un comando e resta com'è.
     */
    public static String trigger(String trigger) {
        return switch (trigger == null ? "" : trigger) {
            case "manuale" -> I18n.t("runs.trigger.manual");
            case "pianificata" -> I18n.t("runs.trigger.scheduled");
            case "" -> "";
            default -> trigger;
        };
    }

    /** Quando parte una pianificazione. */
    public static String schedule(Schedule schedule) {
        return switch (schedule.kind()) {
            case DAILY -> I18n.t("sched.describe.daily", schedule.time());
            case WEEKLY -> I18n.t("sched.describe.weekly", schedule.days().stream()
                    .map(d -> d.getDisplayName(TextStyle.FULL, I18n.locale())).collect(Collectors.joining(", ")),
                    schedule.time());
            case EVERY_MINUTES -> schedule.minutes() == 1 ? I18n.t("sched.describe.minute")
                    : I18n.t("sched.describe.minutes", String.valueOf(schedule.minutes()));
            case CRON -> I18n.t("sched.describe.cron", schedule.cron());
        };
    }

    /** Che cosa controlla una regola di qualità. */
    public static String rule(QualityRule rule) {
        return switch (rule.kind()) {
            case NOT_NULL -> I18n.t("quality.describe.notNull", rule.target());
            case UNIQUE -> I18n.t("quality.describe.unique", rule.target());
            case RANGE -> rule.min().isEmpty() ? I18n.t("quality.describe.atMost", rule.target(), rule.max())
                    : rule.max().isEmpty() ? I18n.t("quality.describe.atLeast", rule.target(), rule.min())
                            : I18n.t("quality.describe.between", rule.target(), rule.min(), rule.max());
            case REGEX -> I18n.t("quality.describe.regex", rule.target(), rule.pattern());
            case FOREIGN_KEY -> I18n.t("quality.describe.foreignKey", rule.target(),
                    (rule.refSchema().isEmpty() ? "" : rule.refSchema() + ".") + rule.refTable() + "."
                            + rule.refColumn());
            case FRESHNESS -> rule.maxAgeHours() == 1 ? I18n.t("quality.describe.freshnessHour", rule.target())
                    : I18n.t("quality.describe.freshness", rule.target(), String.valueOf(rule.maxAgeHours()));
            case CUSTOM_SQL -> I18n.t("quality.describe.customSql");
        };
    }

    /** Il nome di una regola: quello dato dall'utente, o la descrizione. */
    public static String ruleName(QualityRule rule) {
        return rule.name().isEmpty() ? rule(rule) : rule.name();
    }

    /** Perché una query non è una lettura. */
    public static String refusal(ReadOnlySql.Problem problem) {
        return switch (problem.reason()) {
            case EMPTY -> I18n.t("sqlcheck.empty");
            case SEVERAL_STATEMENTS -> I18n.t("sqlcheck.severalStatements", problem.detail());
            case NOT_A_READ -> I18n.t("sqlcheck.notARead", problem.detail());
            case SELECT_INTO -> I18n.t("sqlcheck.selectInto");
            case LOCKS_ROWS -> I18n.t("sqlcheck.locksRows", problem.detail());
        };
    }

    /** Come {@link #refusal}, per la query di una regola di qualità. */
    public static String ruleRefusal(ReadOnlySql.Problem problem) {
        return switch (problem.reason()) {
            case EMPTY -> I18n.t("sqlcheck.empty");
            case SEVERAL_STATEMENTS -> I18n.t("quality.sqlcheck.severalStatements", problem.detail());
            case NOT_A_READ -> I18n.t("quality.sqlcheck.notARead", problem.detail());
            case SELECT_INTO -> I18n.t("quality.sqlcheck.selectInto");
            case LOCKS_ROWS -> I18n.t("quality.sqlcheck.locksRows", problem.detail());
        };
    }

    /** I nomi e i titoli dei modelli di dashboard: si salvano nella lingua di quando si crea la dashboard. */
    public static String template(DashboardTemplates.Text text) {
        return I18n.t(switch (text) {
            case SERVER -> "dash.template.server";
            case TABLES -> "dash.template.tables";
            case SESSIONS -> "dash.tmpl.sessions";
            case TRANSACTIONS -> "dash.tmpl.transactions";
            case READS -> "dash.tmpl.reads";
            case CACHE_READS -> "dash.tmpl.cacheReads";
            case DATABASE_SIZE -> "dash.tmpl.databaseSize";
            case LARGEST_TABLES -> "dash.tmpl.largestTables";
            case MOST_ROWS -> "dash.tmpl.mostRows";
            case ROWS_AND_SIZE -> "dash.tmpl.rowsAndSize";
            case GROWTH -> "dash.tmpl.growth";
        });
    }

    /** L'errore di un file di regole o di una dashboard: la query rifiutata si dice nella lingua. */
    public static String fileError(Throwable error) {
        if (error instanceof QualityStore.RefusedRuleException e) {
            return I18n.t("quality.refusedRule", ruleName(e.rule()), ruleRefusal(e.problem()));
        }
        if (error instanceof DashboardStore.RefusedTileException e) {
            return I18n.t("dash.refusedTile", e.title(), refusal(e.problem()));
        }
        return Fx.message(error);
    }

    /** Le parole di un'attività composta. Una istanza per esecuzione. */
    public static RunTexts run() {
        return new RunTexts();
    }

    /** Le parole di un'esecuzione, che ricorda la prima riga d'errore per la notifica. */
    public static final class RunTexts implements CompositeRunner.Texts {
        private volatile String firstFailure = "";

        /** La riga del primo passo fallito, vuota se non ce ne sono. */
        public String firstFailure() {
            return firstFailure;
        }

        @Override
        public String step(CompositeTask.Step step) {
            return AutomationTexts.step(step);
        }

        @Override
        public String waiting(int seconds) {
            return I18n.t("run.step.wait", String.valueOf(seconds));
        }

        @Override
        public String interrupted() {
            return I18n.t("run.log.interrupted");
        }

        @Override
        public String failed(String detail) {
            String line = I18n.t("run.log.error", detail);
            if (firstFailure.isEmpty()) {
                firstFailure = line;
            }
            return line;
        }

        @Override
        public String continuing() {
            return I18n.t("run.log.continuing");
        }

        @Override
        public String error(Throwable error) {
            return Fx.message(error);
        }
    }

    /** Una durata in ore e minuti, senza la parte che è zero. */
    private static String age(String hours, String minutes) {
        if (minutes.equals("0")) {
            return I18n.t("quality.note.hours", hours);
        }
        return hours.equals("0") ? I18n.t("quality.note.minutes", minutes)
                : I18n.t("quality.note.hoursMinutes", hours, minutes);
    }

    /** Le parole degli esiti della qualità dei dati. */
    public static QualityRunner.Texts quality() {
        return new QualityRunner.Texts() {
            @Override
            public String rule(QualityRule rule) {
                return ruleName(rule);
            }

            @Override
            public String connection() {
                return I18n.t("quality.note.connection");
            }

            @Override
            public String note(QualityRunner.Note note, String... args) {
                Object[] values = args;
                return switch (note) {
                    case NO_VIOLATIONS -> I18n.t("quality.note.noViolations");
                    case NULL_VALUES -> I18n.t("quality.note.nullValues", values);
                    case REPEATED_VALUES -> I18n.t("quality.note.repeatedValues", values);
                    case OUT_OF_RANGE -> I18n.t("quality.note.outOfRange", values);
                    case ORPHAN_KEYS -> I18n.t("quality.note.orphanKeys", values);
                    case FORMAT_OK -> I18n.t("quality.note.formatOk");
                    case FORMAT_BAD -> I18n.t("quality.note.formatBad", values);
                    case ONLY_FIRST_VALUES -> I18n.t("quality.note.onlyFirstValues", values);
                    case NO_DATE -> I18n.t("quality.note.noDate");
                    case NOT_A_DATE -> I18n.t("quality.note.notADate");
                    case FRESH -> I18n.t("quality.note.fresh", age(args[0], args[1]));
                    case STALE -> I18n.t("quality.note.stale", age(args[0], args[1]),
                            age(args[2], "0"));
                    case NO_ROWS -> I18n.t("quality.note.noRows");
                    case ROWS -> I18n.t("quality.note.rows", values);
                    case AT_LEAST_ROWS -> I18n.t("quality.note.atLeastRows", values);
                    case NO_COUNT -> I18n.t("quality.note.noCount");
                    case REJECTED -> I18n.t("quality.note.rejected", values);
                    case INTERRUPTED -> I18n.t("quality.note.interrupted");
                    case FAILED -> I18n.t("quality.note.failed", values);
                };
            }

            @Override
            public String refusal(ReadOnlySql.Problem problem) {
                return ruleRefusal(problem);
            }

            @Override
            public String error(Throwable error) {
                return Fx.message(error);
            }
        };
    }
}
