package deer.client.app.cli;

import deer.client.app.shell.ScriptFiles;
import deer.client.analysis.composite.CompositeRunner;
import deer.client.analysis.composite.CompositeTask;
import deer.client.analysis.composite.RunRecord;
import deer.client.analysis.quality.QualityRuleSet;
import deer.client.analysis.quality.QualityRun;
import deer.client.app.I18n;
import deer.client.app.automation.AutomationTexts;
import deer.client.app.automation.TaskEngine;
import deer.client.app.tools.SavedTasks;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.NoSuchFileException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;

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
    /** Argomenti sbagliati. */
    public static final int USAGE = 2;
    /** Rifiutato dalle protezioni (sola lettura, UAT/PROD, istruzioni distruttive). */
    public static final int REFUSED = 3;
    /** Connessione, attività, driver o credenziali non trovati. */
    public static final int MISSING = 4;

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
        try (CliContext ctx = contexts.create()) {
            return switch (command) {
                case CliArgs.ListItems l -> list(ctx, l.what());
                case CliArgs.RunScript r -> runScript(ctx, r);
                case CliArgs.RunTask t -> runTask(ctx, t);
                case CliArgs.RunQuality q -> runQuality(ctx, q);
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

    private int list(CliContext ctx, CliArgs.What what) throws IOException {
        if (what == CliArgs.What.CONNECTIONS) {
            for (ConnectionProfile p : ctx.connections()) {
                out.println(p.name() + "\t" + p.driverId() + "\t" + p.environment() + (p.readOnly() ? "\tsola lettura"
                        : ""));
            }
        } else {
            for (SavedTasks.Task t : ctx.savedTasks().all()) {
                out.println(t.name() + "\t" + (t.kind() == SavedTasks.Kind.EXPORT ? "export" : "copia"));
            }
            for (CompositeTask t : ctx.composites().all()) {
                out.println(t.name() + "\tcomposta (" + t.steps().size() + " passi)");
            }
            for (QualityRuleSet s : ctx.quality().all()) {
                out.println(s.name() + "\tqualità (" + s.rules().size() + " regole)");
            }
        }
        return OK;
    }

    private TaskEngine engine(CliContext ctx, boolean yes) {
        return new TaskEngine(ctx::byId, ctx::open, ctx.savedTasks(), ctx.settings().fetchSize(),
                ctx.settings().pageSize(), yes).withFlavors(p -> {
                    try {
                        return ctx.plugin(p).flavor();
                    } catch (DatabaseException e) {
                        return deer.client.sql.SqlFlavor.STANDARD;
                    }
                });
    }

    private int runScript(CliContext ctx, CliArgs.RunScript r) {
        Optional<ConnectionProfile> profile = ctx.connection(r.connection());
        if (profile.isEmpty()) {
            err.println("deer-client: connessione non trovata: «" + r.connection() + "» (vedi list connections)");
            return MISSING;
        }
        String script;
        try {
            script = ScriptFiles.read(r.script());
        } catch (NoSuchFileException e) {
            err.println("deer-client: script non trovato: " + r.script());
            return MISSING;
        } catch (IOException e) {
            err.println("deer-client: script illeggibile: " + e.getMessage());
            return FAILED;
        }
        err.println("deer-client: script " + r.script() + " su «" + profile.get().name() + "» ("
                + profile.get().environment() + ")");
        try {
            TaskEngine.ScriptResult result = engine(ctx, r.yesIKnow()).runScript(profile.get(), script,
                    r.export().orElse(null), line -> err.println("  " + line));
            if (result.failed() > 0) {
                err.println("deer-client: script interrotto da un errore" + switch (result.changes()) {
                    case NONE -> "";
                    case UNDONE -> "; le modifiche sono state annullate";
                    case MAYBE_SAVED -> "; alcune modifiche potrebbero essere già state salvate";
                });
                return FAILED;
            }
            err.println("deer-client: fatto");
            return OK;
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

    private int runTask(CliContext ctx, CliArgs.RunTask t) throws IOException {
        TaskEngine engine = engine(ctx, t.yesIKnow());
        Optional<CompositeTask> composite = ctx.composites().byName(t.task());
        Optional<SavedTasks.Task> saved = ctx.savedTasks().all().stream().filter(x -> x.name().equals(t.task()))
                .findFirst();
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
        err.println("deer-client: attività «" + task.name() + "», " + task.steps().size() + " passi");
        boolean[] refused = {false};
        boolean[] missing = {false};
        CompositeRunner runner = new CompositeRunner((step, log) -> {
            try {
                engine.execute(step, log);
            } catch (TaskEngine.RefusedException e) {
                refused[0] = true;
                throw e;
            } catch (CliContext.MissingException | TaskEngine.MissingException e) {
                missing[0] = true;
                throw e;
            }
        }, Thread::sleep, Clock.systemDefaultZone(), AutomationTexts.run());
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

    private int runQuality(CliContext ctx, CliArgs.RunQuality q) throws IOException {
        Optional<QualityRuleSet> set = ctx.quality().byName(q.ruleSet());
        if (set.isEmpty()) {
            err.println("deer-client: insieme di regole non trovato: «" + q.ruleSet() + "» (vedi list tasks)");
            return MISSING;
        }
        err.println("deer-client: qualità dei dati «" + set.get().name() + "», " + set.get().rules().size()
                + " regole");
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

    private static String message(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && (t.getMessage() == null || t instanceof java.util.concurrent.CompletionException)) {
            t = t.getCause();
        }
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }
}
