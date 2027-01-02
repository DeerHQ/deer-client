package deer.client.app.automation;

import java.io.UncheckedIOException;
import deer.client.db.DatabaseException;
import deer.client.app.tools.HealthRun;
import deer.client.analysis.monitor.MonitorStore;
import deer.client.analysis.composite.CompositeRunner;
import deer.client.analysis.composite.CompositeStore;
import deer.client.analysis.composite.CompositeTask;
import deer.client.analysis.composite.TaskFingerprint;
import deer.client.analysis.composite.RunHistory;
import deer.client.analysis.composite.RunRecord;
import deer.client.analysis.growth.GrowthSettings;
import deer.client.analysis.growth.GrowthStore;
import deer.client.analysis.growth.TableStats;
import deer.client.analysis.quality.QualityHistory;
import deer.client.analysis.quality.QualityRuleSet;
import deer.client.analysis.quality.QualityRun;
import deer.client.analysis.quality.QualityRunner;
import deer.client.analysis.quality.QualitySettings;
import deer.client.analysis.schedule.ScheduleStore;
import deer.client.analysis.schedule.ScheduledJob;
import deer.client.analysis.schedule.SchedulerCore;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.tools.SavedTasks;
import deer.client.core.ConnectionProfile;
import deer.client.engine.DatabaseSession;
import java.io.IOException;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Il lavoro in background di analisi e automazione mentre l'applicazione è
 * aperta: il pianificatore (un controllo ogni 20 secondi), la fotografia
 * giornaliera della crescita quando si apre una connessione che l'ha chiesta,
 * la traccia JDBC. Uno per applicazione.
 */
public final class Automation {
    private static final Logger LOG = LoggerFactory.getLogger(Automation.class);
    private static Automation current;

    private final AppContext app;
    private final ScheduleStore schedules;
    private final CompositeStore composites;
    private final RunHistory history;
    private final GrowthSettings growthSettings;
    private final QualitySettings qualitySettings;
    private final QualityHistory qualityHistory;
    private final SchedulerCore scheduler;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("pianificatore").factory());
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    /** I file del pianificatore e della qualità dei dati, per le loro finestre. */
    private final FileQueue files = new FileQueue("deer-automation-files");
    /** L'interruttore e le modifiche al file della crescita: a parte, perché un file fermo non fermi le altre. */
    private final FileQueue growthFiles = new FileQueue("deer-growth-files");
    private GrowthStore growth;
    private final AtomicBoolean growthBusy = new AtomicBoolean();
    private final QueryStats queryStats;

    private Automation(AppContext app) {
        this.app = app;
        var dirs = app.platform().directories();
        this.schedules = new ScheduleStore(dirs.config());
        this.composites = new CompositeStore(dirs.config());
        this.history = new RunHistory(dirs.data());
        this.growthSettings = new GrowthSettings(dirs.config());
        this.qualitySettings = new QualitySettings(dirs.config());
        this.qualityHistory = new QualityHistory(dirs.data());
        this.queryStats = new QueryStats(app, workers);
        this.scheduler = new SchedulerCore(new SchedulerCore.Jobs() {
            @Override
            public List<ScheduledJob> all() throws IOException {
                return schedules.all();
            }

            @Override
            public void started(ScheduledJob job, Instant at) throws IOException {
                // Non il job letto prima: l'utente può averlo cambiato o tolto nel frattempo.
                schedules.started(job.id(), at.toEpochMilli());
            }
        }, this::runScheduled, Clock.systemDefaultZone(), e -> LOG.warn("Pianificatore: {}", e.getMessage()));
    }

    /** Avvia il lavoro in background; una volta sola. */
    public static synchronized Automation start(AppContext app) {
        if (current == null) {
            current = new Automation(app);
            current.timer.scheduleAtFixedRate(() -> {
                try {
                    current.scheduler.tick();
                } catch (RuntimeException e) {
                    LOG.warn("Pianificatore: {}", e.getMessage());
                }
            }, 5, 20, TimeUnit.SECONDS);
            current.timer.scheduleAtFixedRate(() -> {
                try {
                    current.queryStats.tick();
                } catch (RuntimeException e) {
                    LOG.warn("Fotografie delle query: {}", e.getMessage());
                }
            }, 10, 60, TimeUnit.SECONDS);
            app.sessions().addListener(current::sessionChanged);
        }
        return current;
    }

    /** Il lavoro avviato, se c'è. */
    public static synchronized Optional<Automation> current() {
        return Optional.ofNullable(current);
    }

    /** Il lavoro dell'applicazione, avviandolo se serve. */
    public static Automation of(AppContext app) {
        return start(app);
    }

    /** Ferma tutto, alla chiusura. */
    public static synchronized void stop() {
        if (current != null) {
            current.timer.shutdownNow();
            current.workers.shutdownNow();
            // Una modifica chiesta da una finestra si completa prima di chiudere.
            boolean written = current.files.close(Duration.ofSeconds(5));
            written &= current.growthFiles.close(Duration.ofSeconds(5));
            if (!written) {
                LOG.warn("Automazione: modifiche ai file non completate alla chiusura");
            }
            current.queryStats.close();
            GrowthStore open = current.growth;
            if (open != null) {
                // Come la cronologia in AppContext.close: non dal thread JavaFX, che chiude l'app.
                Thread closer = Thread.ofPlatform().daemon().name("deer-growth-close").start(() -> {
                    try {
                        open.close();
                    } catch (SQLException e) {
                        LOG.debug("Crescita: {}", e.getMessage());
                    }
                });
                try {
                    closer.join(Duration.ofSeconds(5));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            current = null;
        }
    }

    /** La coda delle letture e delle scritture che le finestre chiedono a questi file. */
    public FileQueue files() {
        return files;
    }

    /** La coda dell'interruttore della crescita e delle modifiche al suo file. */
    public FileQueue growthFiles() {
        return growthFiles;
    }

    public ScheduleStore schedules() {
        return schedules;
    }

    public CompositeStore composites() {
        return composites;
    }

    public RunHistory history() {
        return history;
    }

    public SchedulerCore scheduler() {
        return scheduler;
    }

    public QueryStats queryStats() {
        return queryStats;
    }

    public GrowthSettings growthSettings() {
        return growthSettings;
    }

    public TraceSupport trace() {
        return app.trace();
    }

    /** Dove stanno le regole di qualità dei dati. */
    public QualitySettings qualitySettings() {
        return qualitySettings;
    }

    /** La storia dei controlli di qualità. */
    public QualityHistory qualityHistory() {
        return qualityHistory;
    }

    /** Il file locale della crescita, aperto alla prima richiesta. */
    public synchronized GrowthStore growth() throws SQLException {
        if (growth == null) {
            growth = new GrowthStore(app.platform().directories().data(), ZoneId.systemDefault());
        }
        return growth;
    }

    // ------------------------------------------------------------------ crescita

    private void sessionChanged(String profileId) {
        Optional<DatabaseSession> session = app.sessions().session(profileId);
        if (session.isEmpty()) {
            return;
        }
        // L'avviso arriva sul thread JavaFX: il file della crescita si legge sui lavoratori.
        try {
            workers.execute(() -> growthIfDue(profileId, session.get()));
        } catch (java.util.concurrent.RejectedExecutionException e) {
            LOG.debug("Crescita: l'automazione è chiusa");
        }
    }

    private void growthIfDue(String profileId, DatabaseSession session) {
        try {
            // Nella coda della crescita: vede i clic fatti prima sull'interruttore.
            if (!growthFiles.submit(() -> growthSettings.isEnabled(profileId)).join()
                    || growth().recordedOn(profileId, LocalDate.now())) {
                return;
            }
        } catch (SQLException | java.util.concurrent.CompletionException e) {
            LOG.warn("Crescita: {}", Fx.message(e));
            return;
        }
        recordGrowth(session);
    }

    /**
     * Fa la fotografia di oggi della connessione, se non c'è ancora.
     *
     * @return vero se l'ha registrata
     */
    public CompletableFuture<Boolean> recordGrowth(DatabaseSession session) {
        if (!growthBusy.compareAndSet(false, true)) {
            return CompletableFuture.completedFuture(false);
        }
        String id = session.profile().id();
        recordSpace(session);
        return TableStats.collect(session).thenApplyAsync(stats -> {
            try {
                boolean done = growth().record(id, Instant.now(), stats);
                if (done) {
                    LOG.info("Crescita di {}: {} tabelle registrate", session.profile().name(), stats.size());
                }
                return done;
            } catch (SQLException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }, workers).whenComplete((ok, e) -> {
            growthBusy.set(false);
            if (e != null) {
                LOG.warn("Crescita di {} non registrata: {}", session.profile().name(), Fx.message(e));
            }
        });
    }

    /** La fotografia dello spazio, per le previsioni: se non si legge, le tabelle si registrano lo stesso. */
    private void recordSpace(DatabaseSession session) {
        session.plugin().admin().space().ifPresent(space -> {
            try {
                session.metadata()
                        .read((deer.client.engine.MetadataService.ConnectionRead<
                                List<deer.client.db.admin.SpaceFile>>) space::files)
                        .thenAcceptAsync(files -> {
                            try {
                                growth().recordSpace(session.profile().id(), Instant.now(),
                                        deer.client.db.admin.SpaceFile.usedByContainer(files));
                            } catch (SQLException e) {
                                throw new java.util.concurrent.CompletionException(e);
                            }
                        }, workers).exceptionally(e -> {
                            LOG.warn("Spazio di {} non registrato: {}", session.profile().name(), Fx.message(e));
                            return null;
                        });
            } catch (deer.client.db.DatabaseException e) {
                LOG.warn("Spazio di {} non registrato: {}", session.profile().name(), Fx.message(e));
            }
        });
    }

    // ----------------------------------------------------------------- attività

    /** Chi esegue i passi, con le protezioni scelte e le connessioni di questa esecuzione. */
    private TaskEngine engine(boolean accepted, TaskSessions sessions) {
        return new TaskEngine(app.connections()::byId, sessions,
                new SavedTasks(app.platform().directories().config()), app.settings().fetchSize(),
                app.settings().pageSize(), accepted).withFlavors(p -> app.plugins().byId(p.driverId())
                        .map(deer.client.db.DatabasePlugin::flavor).orElse(deer.client.sql.SqlFlavor.STANDARD))
                .withExtras(TaskEngine.groupsIn(app.platform().directories().config()),
                        new TaskSender(app.platform().directories().config(), app.credentials()));
    }

    /**
     * Esegue uno script su una connessione sua, chiusa alla fine. Blocca il
     * thread di chi chiama, che può essere quello JavaFX solo se le protezioni
     * lo rifiutano prima di aprire.
     */
    public TaskEngine.ScriptResult runScript(ConnectionProfile profile, String script, boolean accepted,
            Consumer<String> log) throws Exception {
        try (TaskSessions sessions = new TaskSessions(app.sessions())) {
            return engine(accepted, sessions).runScript(profile, script, null, log);
        }
    }

    /** Esegue un'attività salvata per nome: per i pulsanti dei moduli, già confermati. */
    public String runSavedNamed(String name) throws Exception {
        SavedTasks.Task t = new SavedTasks(app.platform().directories().config()).all().stream()
                .filter(x -> x.name().equals(name)).findFirst()
                .orElseThrow(() -> new IOException(I18n.t("task.savedNotFound", name)));
        try (TaskSessions sessions = new TaskSessions(app.sessions())) {
            return engine(true, sessions).runSaved(t, line -> { });
        }
    }

    /** L'attività da eseguire per un job: la composta, o quella salvata come passo unico. */
    public CompositeTask taskOf(ScheduledJob.Target target, String name) throws IOException {
        if (target == ScheduledJob.Target.COMPOSITE) {
            return composites.byName(name).orElseThrow(() -> new IOException(I18n.t("task.compositeNotFound",
                    name)));
        }
        SavedTasks.Task t = new SavedTasks(app.platform().directories().config()).all().stream()
                .filter(x -> x.name().equals(name)).findFirst()
                .orElseThrow(() -> new IOException(I18n.t("task.savedNotFound", name)));
        return new CompositeTask(t.name(), List.of(t.kind() == SavedTasks.Kind.EXPORT
                ? CompositeTask.Step.export(t.name(), false) : CompositeTask.Step.transfer(t.name(), false)));
    }

    /** L'impronta di ciò che l'attività esegue, attività salvate e script compresi. */
    public String fingerprint(CompositeTask task) throws IOException {
        List<String> names = task.steps().stream().map(CompositeTask.Step::taskName).toList();
        String saved = new SavedTasks(app.platform().directories().config()).all().stream()
                .filter(t -> names.contains(t.name())).map(String::valueOf).sorted()
                .collect(java.util.stream.Collectors.joining("\n"));
        return TaskFingerprint.of(task, saved);
    }

    /**
     * Esegue un'attività in background, registrandola nella storia e nelle
     * attività in corso, con una notifica alla fine.
     *
     * @param trigger {@code manuale} o {@code pianificata}
     * @param accepted vero se l'utente ha accettato scritture protette e istruzioni distruttive
     * @param progress riceve lo stato, da un thread in background
     */
    public CompletableFuture<RunRecord> run(CompositeTask task, String trigger, boolean accepted,
            Consumer<RunRecord> progress) {
        AtomicBoolean cancelled = new AtomicBoolean();
        var bt = app.tasks().startWithCancellationRequest(I18n.t("auto.running", task.name()),
                () -> cancelled.set(true));
        TaskSessions sessions = new TaskSessions(app.sessions());
        TaskEngine engine = engine(accepted, sessions);
        AutomationTexts.RunTexts texts = AutomationTexts.run();
        CompositeRunner runner = new CompositeRunner(TaskExecution.of(engine), Thread::sleep, Clock.systemDefaultZone(), texts);
        return CompletableFuture.supplyAsync(() -> {
            try (sessions) {
                return runner.run(task, trigger, cancelled::get, r -> {
                    try {
                        history.save(r);
                    } catch (IOException e) {
                        LOG.warn("Storia delle esecuzioni: {}", e.getMessage());
                    }
                    long done = r.steps().stream().filter(s -> s.status() != RunRecord.Status.PENDING).count();
                    bt.progress(r.steps().isEmpty() ? 1 : (double) done / r.steps().size(), task.name());
                    progress.accept(r);
                });
            }
        }, workers).whenComplete((r, e) -> {
            if (e != null) {
                bt.failed(e);
                Notifications.notify(Notifications.Level.ERROR, I18n.t("auto.notify.failed", task.name()),
                        Fx.message(e));
                return;
            }
            String text = I18n.t("auto.notify.text", AutomationTexts.trigger(trigger),
                    (r.endedMillis() - r.startedMillis()) / 1000.0);
            switch (r.status()) {
                case OK -> {
                    bt.done(I18n.t("auto.status.OK"));
                    Notifications.notify(Notifications.Level.OK, I18n.t("auto.notify.ok", task.name()), text);
                }
                case CANCELLED -> {
                    bt.cancelled("");
                    Notifications.notify(Notifications.Level.WARNING, I18n.t("auto.notify.cancelled", task.name()),
                            text);
                }
                default -> {
                    String failure = texts.firstFailure();
                    bt.failed(new IOException(failure));
                    Notifications.notify(Notifications.Level.ERROR, I18n.t("auto.notify.failed", task.name()),
                            text + (failure.isEmpty() ? "" : "\n" + failure));
                }
            }
        });
    }

    /**
     * Esegue in background un insieme di regole di qualità: l'esito va nella
     * storia e nel centro notifiche. Violazioni ed errori si mostrano sempre;
     * un controllo pianificato andato bene resta nel centro notifiche senza
     * comparire sullo schermo.
     *
     * @param trigger {@code manuale} o {@code pianificata}
     */
    public CompletableFuture<QualityRun> runQuality(QualityRuleSet set, String trigger) {
        var bt = app.tasks().start(I18n.t("quality.running", set.name()), null);
        return CompletableFuture.supplyAsync(() -> {
            QualityRun run;
            try (TaskSessions sessions = new TaskSessions(app.sessions())) {
                run = engine(false, sessions).runQuality(set, trigger);
            } catch (Exception e) {
                run = QualityRunner.failed(set, trigger, Clock.systemDefaultZone(), AutomationTexts.quality(),
                        Fx.message(e));
            }
            try {
                qualityHistory.save(run);
            } catch (IOException e) {
                LOG.warn("Storia dei controlli di qualità: {}", e.getMessage());
            }
            return run;
        }, workers).whenComplete((run, e) -> {
            if (e != null) {
                bt.failed(e);
                Notifications.notify(Notifications.Level.ERROR, I18n.t("quality.notify.error", set.name()),
                        Fx.message(e));
                return;
            }
            int problems = run.problems().size();
            switch (run.status()) {
                case OK -> {
                    bt.done(I18n.t("quality.status.OK"));
                    String title = I18n.t("quality.notify.ok", set.name(), run.results().size());
                    if (trigger.equals("pianificata")) {
                        Notifications.add(Notifications.Level.OK, title, "");
                    } else {
                        Notifications.notify(Notifications.Level.OK, title, "");
                    }
                }
                case VIOLATED -> {
                    bt.done(I18n.t("quality.status.VIOLATED"));
                    Notifications.notify(Notifications.Level.WARNING, I18n.t("quality.notify.violated", set.name(),
                            problems), run.summary());
                }
                case ERROR -> {
                    bt.failed(new IOException(run.summary()));
                    Notifications.notify(Notifications.Level.ERROR, I18n.t("quality.notify.error", set.name()),
                            run.summary());
                }
            }
        });
    }

    /** Esegue subito un job, come fa il pianificatore quando scade. */
    public CompletableFuture<Void> runJob(ScheduledJob job) {
        CompletableFuture<Void> finished = new CompletableFuture<>();
        runScheduled(job, () -> finished.complete(null));
        return finished;
    }

    /** Le connessioni di cui si sanno controllare le condizioni. */
    List<String> healthTargets() {
        return app.sqlConnections().stream().filter(p -> {
            try {
                return !app.connectionFactory().plugin(p).monitor().checks().isEmpty();
            } catch (DatabaseException e) {
                return false;
            }
        }).map(ConnectionProfile::name).toList();
    }

    /** I controlli di salute di una connessione: salva il rapporto e avvisa se qualcosa non va. */
    public CompletableFuture<Void> runHealth(String connection, String trigger) {
        var profile = app.sqlConnections().stream().filter(p -> p.name().equals(connection)).findFirst()
                .orElse(null);
        CompletableFuture<Void> result;
        if (profile == null) {
            result = CompletableFuture.failedFuture(new IOException(I18n.t("sched.healthMissing", connection)));
        } else {
            MonitorStore store = new MonitorStore(app.platform().directories().config());
            result = app.sessions().connect(profile).thenCompose(session -> {
                try {
                    return session.metadata().read(c -> HealthRun.run(c, session.plugin().monitor()));
                } catch (DatabaseException e) {
                    return CompletableFuture.failedFuture(e);
                }
            }).thenAcceptAsync(report -> {
                try {
                    HealthRun.store(store, profile.id(), report);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                if (!HealthRun.passed(report)) {
                    Notifications.notify(Notifications.Level.ERROR, I18n.t("sched.healthFailed", connection),
                            HealthRun.lines(report).stream().filter(l -> !l.get(1).equals("PASSED")).limit(5)
                                    .map(l -> l.get(0) + " " + l.get(2)).collect(java.util.stream.Collectors
                                            .joining("\n")));
                }
            }, app.background());
        }
        return result.whenComplete((r, e) -> {
            if (e != null) {
                Notifications.notify(Notifications.Level.ERROR, I18n.t("sched.healthFailed", connection),
                        Fx.message(e));
            }
        });
    }

    private void runScheduled(ScheduledJob job, Runnable done) {
        if (job.target() == ScheduledJob.Target.QUALITY) {
            QualityRuleSet set;
            try {
                set = qualitySettings.store().byName(job.targetName()).orElseThrow(() -> new IOException(
                        I18n.t("quality.missing", job.targetName())));
            } catch (IOException e) {
                Notifications.notify(Notifications.Level.ERROR, I18n.t("quality.notify.error", job.targetName()),
                        Fx.message(e));
                done.run();
                return;
            }
            runQuality(set, "pianificata").whenComplete((r, e) -> done.run());
            return;
        }
        if (job.target() == ScheduledJob.Target.HEALTH) {
            runHealth(job.targetName(), "pianificata").whenComplete((r, e) -> done.run());
            return;
        }
        CompositeTask task;
        boolean accepted = job.allowProtectedWrites();
        try {
            task = taskOf(job.target(), job.targetName());
            if (accepted && (job.approved() == null || !job.approved().equals(fingerprint(task)))) {
                // Ciò che era stato autorizzato è cambiato: si esegue senza il permesso di scrivere.
                accepted = false;
                Notifications.notify(Notifications.Level.WARNING, I18n.t("sched.expired", job.targetName()),
                        I18n.t("sched.expired.text"));
            }
        } catch (IOException e) {
            Notifications.notify(Notifications.Level.ERROR, I18n.t("auto.notify.failed", job.targetName()),
                    Fx.message(e));
            done.run();
            return;
        }
        run(task, "pianificata", accepted, r -> { }).whenComplete((r, e) -> done.run());
    }
}
