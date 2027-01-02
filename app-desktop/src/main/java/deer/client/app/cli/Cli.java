package deer.client.app.cli;

import java.nio.file.Files;
import deer.client.engine.UpgradeReport;
import deer.client.app.tools.HealthRun;
import deer.client.analysis.monitor.MonitorStore;
import deer.client.analysis.monitor.HealthReport;
import java.util.Map;
import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import deer.client.engine.script.ScriptProgram;
import deer.client.engine.script.ScriptInterpreter;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.EngineProblem;
import deer.client.engine.DatabaseSession;
import deer.client.db.ScriptDialect;
import deer.client.db.DatabasePlugin;
import deer.client.core.Explanation;
import deer.client.app.automation.WriteGuard;
import deer.client.app.ExplanationTexts;
import deer.client.app.shell.ScriptFiles;
import deer.client.analysis.composite.CompositeRunner;
import deer.client.analysis.composite.CompositeTask;
import deer.client.analysis.composite.RunRecord;
import deer.client.analysis.quality.QualityRuleSet;
import deer.client.analysis.quality.QualityRun;
import deer.client.app.I18n;
import deer.client.app.automation.AutomationTexts;
import deer.client.app.automation.ScriptChanges;
import deer.client.app.automation.TaskEngine;
import deer.client.app.automation.WriteGuard;
import deer.client.analysis.codescan.CodeScanner;
import deer.client.analysis.codescan.ScanReport;
import deer.client.app.load.LoadTestWindow;
import deer.client.engine.load.LoadReport;
import deer.client.engine.load.LoadRunner;
import deer.client.engine.load.LoadScenario;
import deer.client.engine.load.LoadSessions;
import deer.client.app.routinetest.RoutineReports;
import deer.client.app.routinetest.RoutineSuites;
import deer.client.app.sqleditor.FormatFiles;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.FormatOptions;
import deer.client.app.tools.SavedTasks;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.engine.RoutineTests;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.NoSuchFileException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * La CLI di Deer Client: esegue attività e script senza finestra, con la
 * stessa configurazione dell'applicazione. L'esito va nel codice d'uscita,
 * i messaggi su stderr, gli elenchi su stdout.
 */
public final class Cli {
    /** Riuscito. */
    public static final int OK = 0;
    /** L'esecuzione è fallita. */
    public static final int FAILED = 1;
    /** Argomenti sbagliati, o un nome ambiguo. */
    public static final int USAGE = 2;
    /** Rifiutato dalle protezioni (sola lettura, UAT/PROD, istruzioni distruttive). */
    public static final int REFUSED = 3;
    /** Connessione, attività, driver o credenziali non trovati. */
    public static final int MISSING = 4;

    /** L'analisi del codice non è riuscita, anche solo per un oggetto. */
    public static final int ANALYSIS_FAILED = 5;
    /** L'analisi del codice ha trovato problemi. */
    public static final int PROBLEMS = 1;

    /** Chi crea il contesto: quello del sistema nell'applicazione, uno di prova nei test. */
    @FunctionalInterface
    public interface ContextFactory {
        CliContext create() throws IOException;
    }

    private final ContextFactory contexts;
    private final PrintStream out;
    private final PrintStream err;

    public Cli(ContextFactory contexts, PrintStream out, PrintStream err) {
        this.contexts = contexts;
        this.out = out;
        this.err = err;
    }

    /** Esegue gli argomenti e restituisce il codice d'uscita. */
    public int run(List<String> args) {
        // La CLI scrive in italiano, anche i testi che divide con la finestra (TaskEngine, WriteGuard,
        // SavedTasks): senza questa riga seguirebbero la lingua del computer (docs/CLI.md, «Lingua»).
        I18n.init("it");
        CliArgs.Command command;
        try {
            command = CliArgs.parse(args);
        } catch (CliArgs.UsageException e) {
            err.println("deer-client: " + e.getMessage());
            err.println(CliArgs.USAGE);
            return USAGE;
        }
        if (command instanceof CliArgs.Help) {
            out.println(CliArgs.USAGE);
            return OK;
        }
        // Non serve la configurazione: il risultato deve essere lo stesso su ogni computer.
        if (command instanceof CliArgs.CheckFormat f) {
            return checkFormat(f);
        }
        if (command instanceof CliArgs.ScanCode s) {
            return scanCode(s);
        }
        try (CliContext ctx = contexts.create()) {
            return switch (command) {
                case CliArgs.ListItems l -> list(ctx, l.what());
                case CliArgs.RunScript r -> runScript(ctx, r);
                case CliArgs.RunReport r -> runReport(ctx, r);
                case CliArgs.RunTask t -> runTask(ctx, t);
                case CliArgs.RunQuality q -> runQuality(ctx, q);
                case CliArgs.RunHealth h -> runHealth(ctx, h);
                case CliArgs.Analyze a -> analyze(ctx, a);
                case CliArgs.RunTests t -> runTests(ctx, t);
                case CliArgs.RunLoad l -> runLoad(ctx, l);
                case CliArgs.CheckFormat f -> checkFormat(f);
                case CliArgs.ScanCode s -> scanCode(s);
                case CliArgs.QueryStatsTake q -> CliQueryStats.run(ctx, q, out, err);
                case CliArgs.RunUpgrade u -> runUpgrade(ctx, u);
                case CliArgs.Help h -> OK;
            };
        } catch (CliContext.MissingException e) {
            err.println("deer-client: " + e.getMessage());
            return MISSING;
        } catch (IOException e) {
            err.println("deer-client: configurazione illeggibile: " + e.getMessage());
            return FAILED;
        }
    }

    private int checkFormat(CliArgs.CheckFormat command) {
        int toFix = 0;
        int total = 0;
        try {
            for (var file : FormatFiles.expand(command.paths())) {
                FormatFiles.Change c = FormatFiles.check(file, command.dialect().orElse(null),
                        SqlFlavor.STANDARD, FormatOptions.DEFAULT);
                total++;
                c.problems().forEach(p -> out.println(file + ": " + FormatFiles.describe(p)));
                if (c.changed()) {
                    out.println(file.toString());
                }
                if (c.changed() || !c.problems().isEmpty()) {
                    toFix++;
                }
            }
        } catch (NoSuchFileException e) {
            err.println("deer-client: file non trovato: " + e.getMessage());
            return MISSING;
        } catch (IOException e) {
            err.println("deer-client: file illeggibile: " + e.getMessage());
            return FAILED;
        }
        err.println("deer-client: " + toFix + " file da sistemare su " + total);
        return toFix == 0 ? OK : FAILED;
    }

    private int list(CliContext ctx, CliArgs.What what) throws IOException {
        if (what == CliArgs.What.CONNECTIONS) {
            List<ConnectionProfile> all = ctx.sqlConnections();
            for (ConnectionProfile p : all) {
                boolean alone = all.stream().filter(o -> o.name().equals(p.name())).count() == 1;
                out.println(p.name() + "\t" + p.driverId() + "\t" + p.environment() + (p.readOnly() ? "\tsola lettura"
                        : "") + (alone ? "" : "\tid " + p.id() + "\t" + where(p)));
            }
        } else {
            for (SavedTasks.Task t : ctx.savedTasks().all()) {
                out.println(t.name() + "\t" + (t.kind() == SavedTasks.Kind.EXPORT ? "export" : "copia"));
            }
            for (CompositeTask t : ctx.composites().all()) {
                out.println(t.name() + "\tcomposta (" + counted(t.steps().size(), "passo", "passi") + ")");
            }
            for (QualityRuleSet s : ctx.quality().all()) {
                out.println(s.name() + "\tqualità (" + counted(s.rules().size(), "regola", "regole") + ")");
            }
        }
        return OK;
    }

    /** Dove porta una connessione, per distinguerla da un'altra con lo stesso nome: mai un URL, che può avere segreti. */
    private static String where(ConnectionProfile p) {
        String database = p.database().contains("://") ? "" : p.database().replaceFirst("[;?].*", "");
        return Stream.of(p.folder().isEmpty() ? "" : "cartella " + p.folder(), p.host(), database)
                .filter(s -> !s.isEmpty()).collect(Collectors.joining(", "));
    }

    private int analyze(CliContext ctx, CliArgs.Analyze a) {
        try {
            deer.client.db.DatabasePlugin plugin;
            List<deer.client.sqltools.review.CodeAnalyzer.Source> sources;
            if (a.folder() != null) {
                plugin = deer.client.engine.PluginRegistry.load().byId(a.engine()).orElse(null);
                if (plugin == null || plugin.codeLanguage().isEmpty()) {
                    err.println("deer-client: non ci sono regole per il motore «" + a.engine() + "»");
                    return USAGE;
                }
                sources = deer.client.app.review.ReviewSources.folder(a.folder());
            } else {
                List<ConnectionProfile> found = ctx.connections(a.connection());
                if (found.size() != 1) {
                    err.println("deer-client: connessione non trovata o ambigua: «" + a.connection() + "»");
                    return found.isEmpty() ? MISSING : USAGE;
                }
                plugin = ctx.plugin(found.getFirst());
                if (plugin.codeLanguage().isEmpty()) {
                    err.println("deer-client: non ci sono regole per " + plugin.displayName());
                    return USAGE;
                }
                var md = ctx.open(found.getFirst()).metadata();
                sources = deer.client.app.review.ReviewSources.objects(md, a.schema())
                        .thenCompose(nodes -> deer.client.app.review.ReviewSources.sources(md, nodes, () -> false))
                        .join();
            }
            if (sources.isEmpty()) {
                err.println("deer-client: niente da analizzare");
                return ANALYSIS_FAILED;
            }
            var rules = a.rules() == null ? deer.client.sqltools.review.RuleSet.DEFAULT
                    : deer.client.sqltools.review.RuleSet.load(a.rules());
            var all = new deer.client.sqltools.review.CodeAnalyzer(plugin.codeLanguage().orElseThrow(),
                    plugin.flavor(), rules).analyze(sources, () -> false, n -> { });
            if (a.saveBaseline() != null) {
                all.saveBaseline(a.saveBaseline());
            }
            var report = a.baseline() == null ? all : all.since(a.baseline());
            report.findings().forEach(f -> out.println(deer.client.app.review.ReviewTexts.line(f)));
            report.unread().forEach(u -> err.println(deer.client.app.review.ReviewTexts.line(u)));
            if (a.report() != null) {
                java.nio.file.Files.writeString(a.report(), deer.client.app.review.ReviewTexts.html(report));
            }
            err.println("deer-client: " + report.objects() + " oggetti, " + report.findings().size()
                    + " problemi, " + report.unread().size() + " non analizzati");
            return !report.unread().isEmpty() ? ANALYSIS_FAILED : report.findings().isEmpty() ? OK : PROBLEMS;
        } catch (CliContext.MissingException e) {
            err.println("deer-client: " + e.getMessage());
            return MISSING;
        } catch (IOException | DatabaseException | RuntimeException e) {
            err.println("deer-client: analisi non riuscita: " + message(e));
            return ANALYSIS_FAILED;
        }
    }

    private TaskEngine engine(CliContext ctx, boolean yes) {
        return new TaskEngine(ctx::byId, ctx::open, ctx.savedTasks(), ctx.settings().fetchSize(),
                ctx.settings().pageSize(), yes).withFlavors(p -> {
                    try {
                        return ctx.plugin(p).flavor();
                    } catch (DatabaseException e) {
                        return deer.client.sql.SqlFlavor.STANDARD;
                    }
                }).withExtras(TaskEngine.groupsIn(ctx.configDir()),
                        new deer.client.app.automation.TaskSender(ctx.configDir(), ctx.credentials()));
    }

    private int runReport(CliContext ctx, CliArgs.RunReport r) {
        List<ConnectionProfile> found = ctx.connections(r.connection());
        if (found.size() != 1) {
            err.println("deer-client: «" + r.connection() + "» non indica una connessione sola (vedi list "
                    + "connections)");
            return found.isEmpty() ? MISSING : USAGE;
        }
        ConnectionProfile profile = found.getFirst();
        try {
            long rows = deer.client.app.report.ReportCommand.run(ctx.open(profile), profile,
                    ctx.plugin(profile).flavor(), r.definition(), r.defines(), r.export());
            err.println("deer-client: report scritto, " + rows + " righe");
            return OK;
        } catch (CliContext.MissingException e) {
            err.println("deer-client: " + e.getMessage());
            return MISSING;
        } catch (Exception e) {
            err.println("deer-client: errore: " + message(e));
            return FAILED;
        }
    }

    private int runScript(CliContext ctx, CliArgs.RunScript r) {
        List<ConnectionProfile> found = ctx.connections(r.connection());
        if (found.isEmpty()) {
            err.println("deer-client: connessione non trovata: «" + r.connection() + "» (vedi list connections)");
            return MISSING;
        }
        if (found.size() > 1) {
            err.println("deer-client: ci sono " + found.size() + " connessioni «" + r.connection()
                    + "»: non è stato eseguito niente. Passa a --connection l'id di quella giusta:");
            found.forEach(p -> err.println("  " + p.id() + "\t" + p.name() + "\t" + p.environment() + "\t" + where(p)));
            return USAGE;
        }
        ConnectionProfile profile = found.getFirst();
        String script;
        try {
            if (r.encoding().isPresent()) {
                var forced = deer.client.app.shell.ScriptEncoding.named(r.encoding().get());
                script = forced.decode(java.nio.file.Files.readAllBytes(r.script()));
            } else {
                script = ScriptFiles.read(r.script());
            }
        } catch (NoSuchFileException e) {
            err.println("deer-client: script non trovato: " + r.script());
            return MISSING;
        } catch (IOException | IllegalArgumentException e) {
            err.println("deer-client: script illeggibile: " + e.getMessage());
            return FAILED;
        }
        err.println("deer-client: script " + r.script() + " su «" + profile.name() + "» ("
                + profile.environment() + ")");
        try {
            var plugin = ctx.plugin(profile);
            var style = plugin.scriptDialect().style();
            if (r.sqlcmd() || !r.defines().isEmpty() || style == ScriptDialect.Style.SQLPLUS
                    && ScriptProgram.hasClientCommands(script)) {
                return interpret(ctx, r, profile, plugin, script);
            }
            TaskEngine.ScriptResult result = engine(ctx, r.yesIKnow()).runScript(profile, script,
                    r.export().orElse(null), line -> err.println("  " + line));
            if (result.failed() > 0) {
                err.println("deer-client: script interrotto da un errore" + fate(result.changes()));
                return FAILED;
            }
            err.println("deer-client: fatto");
            return OK;
        } catch (TaskEngine.CommitFailedException e) {
            err.println("deer-client: errore: " + e.getMessage() + fate(e.changes()));
            return FAILED;
        } catch (TaskEngine.RefusedException e) {
            err.println("deer-client: rifiutato: " + e.getMessage());
            return REFUSED;
        } catch (CliContext.MissingException e) {
            err.println("deer-client: " + e.getMessage());
            return MISSING;
        } catch (Exception e) {
            err.println("deer-client: errore: " + message(e));
            return FAILED;
        }
    }

    /** Uno script con i comandi del client: lo stesso interprete della finestra. */
    private int interpret(CliContext ctx, CliArgs.RunScript r, ConnectionProfile profile, DatabasePlugin plugin,
            String script) throws Exception {
        if (r.export().isPresent()) {
            err.println("deer-client: --export non va con i comandi di script: usa SPOOL o :out");
            return USAGE;
        }
        ScriptProgram program = ScriptProgram.parse(script, new ScriptProgram.Options(plugin.scriptDialect(),
                plugin.flavor(), r.sqlcmd(), r.script(), ScriptFiles::read));
        for (ScriptProgram.Issue i : program.issues()) {
            err.println("  " + i.file() + ":" + i.line() + " " + ExplanationTexts.text(i.what()));
        }
        Map<String, String> values = new LinkedHashMap<>();
        r.defines().forEach((k, v) -> values.put(k.toUpperCase(Locale.ROOT), v));
        List<String> missing = program.variables().keySet().stream().filter(k -> !values.containsKey(k)).toList();
        if (!missing.isEmpty()) {
            err.println("deer-client: variabili senza valore, passale con --define: " + String.join(", ", missing));
            return USAGE;
        }
        Map<String, ConnectionProfile> targets = new LinkedHashMap<>();
        for (String name : program.connections()) {
            List<ConnectionProfile> found = ctx.connections(name);
            if (found.size() != 1) {
                err.println("deer-client: " + ExplanationTexts.text(
                        Explanation.of(EngineProblem.SCRIPT_UNKNOWN_CONNECTION, name)));
                return MISSING;
            }
            targets.put(name, found.getFirst());
        }
        if (program.blocked()) {
            return FAILED;
        }
        // Prima di qualunque scrittura, su ogni connessione in cui lo script passa.
        List<ConnectionProfile> all = new ArrayList<>(targets.values());
        all.add(profile);
        for (ConnectionProfile p : all) {
            var refusal = WriteGuard.refusal(p, program.statements(), plugin.flavor(), r.yesIKnow());
            if (refusal.isPresent()) {
                err.println("deer-client: rifiutato: " + refusal.get());
                return REFUSED;
            }
        }
        var exec = new ExecutionOptions(ctx.settings().fetchSize(), ctx.settings().pageSize(), r.yesIKnow());
        var runner = new ScriptInterpreter(program, ctx.open(profile), values, true, exec,
                new ScriptInterpreter.Host() {
                    @Override
                    public DatabaseSession connect(String name) throws Exception {
                        return ctx.open(targets.get(name));
                    }

                    @Override
                    public void check(DatabaseSession session, String sql) throws Exception {
                        var refusal = WriteGuard.refusal(session.profile(), List.of(sql), plugin.flavor(),
                                r.yesIKnow());
                        if (refusal.isPresent()) {
                            throw new TaskEngine.RefusedException(refusal.get());
                        }
                    }

                    @Override
                    public void step(deer.client.engine.ScriptRunner.Step step) {
                        err.println("  [" + step.index() + "/" + step.total() + "] " + (step.ok() ? "OK"
                                : step.reason() == null ? step.error() : ExplanationTexts.text(step.reason())));
                    }

                    @Override
                    public void message(String text) {
                        out.println(text);
                    }

                    @Override
                    public void message(Explanation reason) {
                        out.println(ExplanationTexts.text(reason));
                    }
                });
        var outcome = runner.run();
        DatabaseSession last = outcome.session();
        if (!last.isAutoCommit() && last.hasOpenTransaction()) {
            if (outcome.failed() == 0) {
                last.commit().join();
            } else {
                last.rollback().join();
            }
        }
        if (outcome.failed() > 0) {
            err.println("deer-client: script finito con errori");
            return FAILED;
        }
        err.println("deer-client: fatto");
        return OK;
    }

    private int runTests(CliContext ctx, CliArgs.RunTests t) {
        List<ConnectionProfile> found = ctx.connections(t.connection());
        if (found.isEmpty()) {
            err.println("deer-client: connessione non trovata: «" + t.connection() + "» (vedi list connections)");
            return MISSING;
        }
        if (found.size() > 1) {
            err.println("deer-client: più connessioni «" + t.connection() + "»: passa a --connection l'id:");
            found.forEach(p -> err.println("  " + p.id() + "\t" + p.name() + "\t" + p.environment()));
            return USAGE;
        }
        List<RoutineTests.Case> cases;
        try {
            cases = RoutineSuites.read(t.suite());
        } catch (NoSuchFileException e) {
            err.println("deer-client: suite non trovata: " + t.suite());
            return MISSING;
        } catch (IOException e) {
            // Il messaggio di Jackson riporta pezzi del file: basta il nome.
            err.println("deer-client: suite illeggibile: " + t.suite());
            return FAILED;
        }
        try {
            var session = ctx.open(found.getFirst());
            ConnectionProfile profile = session.profile();
            List<RoutineTests.Result> results = new java.util.ArrayList<>();
            boolean guarded = false;
            err.println("deer-client: " + I18n.t("routinetest.commitWarning"));
            for (RoutineTests.Case c : cases) {
                Map<String, String> secrets = new java.util.HashMap<>();
                for (String name : c.secrets()) {
                    String value = System.getenv("DEER_SECRET_" + name);
                    if (value != null) {
                        secrets.put(name, value);
                    }
                }
                Optional<String> refusal = WriteGuard.refusal(profile,
                        RoutineTests.statements(session.plugin(), c, secrets), session.plugin().flavor(),
                        t.yesIKnow());
                RoutineTests.Result r;
                if (refusal.isPresent()) {
                    guarded = true;
                    err.println(c.name() + ": " + RoutineTests.mask(refusal.get(), c, secrets));
                    r = new RoutineTests.Result(c.name(), RoutineTests.Status.REFUSED,
                            profile.readOnly() ? RoutineTests.Refusal.READ_ONLY : RoutineTests.Refusal.PROTECTED,
                            profile.name(), List.of(), List.of(), false);
                } else {
                    r = RoutineTests.run(session, c, secrets, t.yesIKnow()).join();
                }
                results.add(r);
                out.println(r.name() + "\t" + String.join("\n  ", RoutineReports.lines(r)));
            }
            if (t.report().isPresent()) {
                java.nio.file.Files.writeString(t.report().get(),
                        RoutineReports.xml(t.suite().getFileName().toString(), results));
            }
            long passed = results.stream().filter(r -> r.status() == RoutineTests.Status.PASSED).count();
            err.println("deer-client: " + I18n.t("routinetest.summary", passed, results.size()));
            if (passed == results.size() && !results.isEmpty()) {
                return OK;
            }
            return guarded && results.stream().allMatch(r -> r.status() == RoutineTests.Status.REFUSED)
                    ? REFUSED : FAILED;
        } catch (CliContext.MissingException e) {
            err.println("deer-client: " + e.getMessage());
            return MISSING;
        } catch (Exception e) {
            err.println("deer-client: errore: " + message(e));
            return FAILED;
        }
    }

    private int runLoad(CliContext ctx, CliArgs.RunLoad l) {
        List<ConnectionProfile> found = ctx.connections(l.connection());
        if (found.size() != 1) {
            err.println("deer-client: connessione non trovata o ambigua: «" + l.connection() + "»");
            return found.isEmpty() ? MISSING : USAGE;
        }
        ConnectionProfile profile = found.getFirst();
        try {
            var scenario = LoadScenario.parse(java.nio.file.Files.readString(l.scenario()));
            var flavor = ctx.plugin(profile).flavor();
            // Il profilo della sessione porta anche quello che impone la policy.
            var refusal = LoadSessions.refusal(ctx.open(profile).profile(), scenario, flavor);
            if (refusal != null) {
                err.println("deer-client: " + I18n.t(refusal == LoadSessions.Refusal.PRODUCTION
                        ? "load.refused.prod" : "load.refused.readOnly", profile.name()));
                return REFUSED;
            }
            if (LoadSessions.modifies(scenario, flavor) && !l.yesIKnow()) {
                err.println("deer-client: lo scenario modifica i dati: serve --yes-i-know");
                return REFUSED;
            }
            LoadReport report;
            try (var own = ctx.openNew(profile)) {
                var parameters = deer.client.engine.load.LoadParameters.load(scenario.parameters(),
                        l.scenario().toAbsolutePath().getParent(), own);
                parameters.check(scenario);
                var probe = new deer.client.engine.load.ServerProbe(own);
                var configuration = probe.configuration();
                probe.start(scenario.warmupSeconds());
                report = new LoadRunner(scenario, () -> LoadSessions.client(
                        ctx.openNew(profile), scenario.commit(), parameters, s -> s.close()))
                        .run(LoadTestWindow.config(profile, scenario)).with(configuration);
                report = report.with(probe.stop());
            }
            report.lines().forEach(out::println);
            if (l.baseline().isPresent()) {
                report.compare(LoadReport.read(java.nio.file.Files.readString(l.baseline().get())))
                        .forEach(out::println);
            }
            if (l.report().isPresent()) {
                java.nio.file.Files.writeString(l.report().get(), report.save());
            }
            var all = report.transactions().get(LoadReport.ALL);
            boolean slow = l.maxP95().isPresent() && (all == null || all.p95() > l.maxP95().get());
            boolean broken = l.maxErrors().isPresent() && report.failures() > l.maxErrors().get();
            return slow || broken ? FAILED : OK;
        } catch (CliContext.MissingException | NoSuchFileException e) {
            err.println("deer-client: " + e.getMessage());
            return MISSING;
        } catch (Exception e) {
            err.println("deer-client: errore: " + message(e));
            return FAILED;
        }
    }

    private int scanCode(CliArgs.ScanCode command) {
        try {
            var result = CodeScanner.scan(command.folder(), command.included(), command.excluded(),
                    command.binaries());
            result.queries().forEach(q -> out.println(ScanReport.line(q)));
            result.skipped().forEach(s -> err.println("deer-client: saltato: " + s));
            if (command.baseline().isPresent()) {
                var before = ScanReport.read(java.nio.file.Files.readString(command.baseline().get()));
                ScanReport.compare(before, result).forEach(out::println);
            }
            if (command.report().isPresent()) {
                java.nio.file.Files.writeString(command.report().get(), ScanReport.save(result));
            }
            return OK;
        } catch (NoSuchFileException e) {
            err.println("deer-client: non trovato: " + e.getMessage());
            return MISSING;
        } catch (IOException | IllegalArgumentException e) {
            err.println("deer-client: errore: " + message(e));
            return FAILED;
        }
    }

    private static String fate(ScriptChanges.State changes) {
        return switch (changes) {
            case NONE -> "";
            case UNDONE -> "; le modifiche sono state annullate";
            case MAYBE_SAVED -> "; alcune modifiche potrebbero essere già state salvate";
        };
    }

    private int runTask(CliContext ctx, CliArgs.RunTask t) throws IOException {
        TaskEngine engine = engine(ctx, t.yesIKnow());
        Optional<CompositeTask> composite = t.type().filter(x -> x == CliArgs.TaskType.SAVED).isPresent()
                ? Optional.empty() : ctx.composites().byName(t.task());
        Optional<SavedTasks.Task> saved = t.type().filter(x -> x == CliArgs.TaskType.COMPOSITE).isPresent()
                ? Optional.empty() : ctx.savedTasks().all().stream().filter(x -> x.name().equals(t.task())).findFirst();
        if (composite.isPresent() && saved.isPresent()) {
            err.println("deer-client: «" + t.task() + "» è il nome di un'attività salvata e di una composta: non è stato "
                    + "eseguito niente. Aggiungi --type saved o --type composite; un job del sistema si riscrive da "
                    + "«Job del sistema…» nel pianificatore.");
            return USAGE;
        }
        CompositeTask task;
        if (composite.isPresent()) {
            task = composite.get();
        } else if (saved.isPresent()) {
            task = new CompositeTask(saved.get().name(), List.of(saved.get().kind() == SavedTasks.Kind.EXPORT
                    ? CompositeTask.Step.export(saved.get().name(), false)
                    : CompositeTask.Step.transfer(saved.get().name(), false)));
        } else {
            err.println("deer-client: attività non trovata: «" + t.task() + "» (vedi list tasks)");
            return MISSING;
        }
        err.println("deer-client: attività «" + task.name() + "», " + counted(task.steps().size(), "passo", "passi"));
        boolean[] refused = {false};
        boolean[] missing = {false};
        CompositeRunner runner = new CompositeRunner(deer.client.app.automation.TaskExecution.of(engine, (step, log) -> {
            try {
                engine.execute(step, log);
            } catch (TaskEngine.RefusedException e) {
                refused[0] = true;
                throw e;
            } catch (CliContext.MissingException | TaskEngine.MissingException e) {
                missing[0] = true;
                throw e;
            }
        }), Thread::sleep, Clock.systemDefaultZone(), AutomationTexts.run());
        int[] printed = {0};
        RunRecord run = runner.run(task, "cli", () -> false, r -> {
            for (RunRecord.StepRun s : r.steps()) {
                if (s.index() > printed[0] && s.status() != RunRecord.Status.PENDING
                        && s.status() != RunRecord.Status.RUNNING) {
                    err.println("[" + s.index() + "/" + r.steps().size() + "] " + s.label() + ": " + s.status());
                    s.log().forEach(line -> err.println("  " + line));
                    printed[0] = s.index();
                }
            }
        });
        try {
            ctx.history().save(run);
        } catch (IOException e) {
            err.println("deer-client: storia delle esecuzioni non salvata: " + e.getMessage());
        }
        err.println("deer-client: esito " + run.status());
        if (run.status() == RunRecord.Status.OK) {
            return OK;
        }
        return refused[0] ? REFUSED : missing[0] ? MISSING : FAILED;
    }

    private static String counted(int n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }

    private int runQuality(CliContext ctx, CliArgs.RunQuality q) throws IOException {
        Optional<QualityRuleSet> set = ctx.quality().byName(q.ruleSet());
        if (set.isEmpty()) {
            err.println("deer-client: insieme di regole non trovato: «" + q.ruleSet() + "» (vedi list tasks)");
            return MISSING;
        }
        err.println("deer-client: qualità dei dati «" + set.get().name() + "», " + counted(set.get().rules().size(),
                "regola", "regole"));
        QualityRun run;
        try {
            run = engine(ctx, false).runQuality(set.get(), "cli");
        } catch (IOException e) {
            // Connessione non trovata, driver non scaricato o password assente dall'archivio.
            err.println("deer-client: " + e.getMessage());
            return MISSING;
        } catch (Exception e) {
            err.println("deer-client: errore: " + message(e));
            return FAILED;
        }
        for (QualityRun.Result r : run.results()) {
            out.println(r.status() + "\t" + r.rule() + "\t" + r.message());
        }
        try {
            ctx.qualityHistory().save(run);
        } catch (IOException e) {
            err.println("deer-client: storia dei controlli non salvata: " + e.getMessage());
        }
        err.println("deer-client: esito " + run.status());
        return run.status() == QualityRun.Status.OK ? OK : FAILED;
    }

    private int runHealth(CliContext ctx, CliArgs.RunHealth h) throws IOException {
        var found = ctx.connections(h.connection());
        if (found.size() != 1) {
            err.println("deer-client: connessione non trovata o non univoca: «" + h.connection() + "»");
            return MISSING;
        }
        ConnectionProfile profile = found.getFirst();
        HealthReport report;
        try {
            DatabaseSession session = ctx.open(profile);
            report = session.metadata().read(c -> HealthRun.run(c, session.plugin().monitor())).get();
        } catch (IOException e) {
            err.println("deer-client: " + e.getMessage());
            return MISSING;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return FAILED;
        } catch (Exception e) {
            err.println("deer-client: errore: " + message(e));
            return FAILED;
        }
        HealthRun.lines(report).forEach(l -> out.println(String.join("\t", l)));
        HealthRun.store(new MonitorStore(ctx.directories().config()), profile.id(), report);
        if (h.report().isPresent()) {
            Files.writeString(h.report().get(), HealthRun.html(profile.name(), report));
        }
        return HealthRun.passed(report) ? OK : FAILED;
    }

    private int runUpgrade(CliContext ctx, CliArgs.RunUpgrade u) throws IOException {
        var found = ctx.connections(u.connection());
        if (found.size() != 1) {
            err.println("deer-client: connessione non trovata o non univoca: «" + u.connection() + "»");
            return MISSING;
        }
        try {
            DatabaseSession session = ctx.open(found.getFirst());
            var admin = session.plugin().admin();
            var checks = admin.panels().stream().filter(p -> p.id().equals("upgrade")).flatMap(p -> p.views().stream())
                    .filter(v -> v.id().endsWith(".upgrade." + u.target())).findFirst()
                    .map(v -> admin.upgradeChecks(v.id())).orElse(java.util.List.of());
            if (checks.isEmpty()) {
                err.println("deer-client: nessuna regola per la destinazione «" + u.target() + "»");
                return MISSING;
            }
            var rows = session.metadata().read(c -> UpgradeReport.run(c, checks)).get();
            String report = UpgradeReport.write(rows);
            out.print(report);
            if (u.report().isPresent()) {
                Files.writeString(u.report().get(), report);
            }
            if (u.previous().isPresent()) {
                var c = UpgradeReport.compare(UpgradeReport.read(Files.readString(u.previous().get())), rows);
                out.println("risolti: " + c.resolved().size() + ", nuovi: " + c.added().size() + ", rimasti: "
                        + c.remaining().size());
            }
            return UpgradeReport.blocked(rows) ? FAILED : OK;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return FAILED;
        } catch (Exception e) {
            err.println("deer-client: errore: " + message(e));
            return FAILED;
        }
    }

    private static String message(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && (t.getMessage() == null || t instanceof java.util.concurrent.CompletionException)) {
            t = t.getCause();
        }
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }
}
