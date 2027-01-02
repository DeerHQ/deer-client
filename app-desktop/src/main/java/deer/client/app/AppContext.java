package deer.client.app;

import deer.client.app.shell.BackgroundTasks;
import deer.client.app.shell.Workspaces;
import deer.client.connections.ConnectionStore;
import deer.client.connections.CredentialService;
import deer.client.core.JsonFileStore;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.PluginRegistry;
import deer.client.engine.plugins.ExternalPluginLoader;
import deer.client.history.QueryHistory;
import deer.client.platform.PlatformServices;
import deer.client.platform.common.PlatformServicesFactory;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * I servizi dell'applicazione, costruiti una volta all'avvio. L'interfaccia
 * li riceve da qui e non conosce le implementazioni dei database.
 */
public final class AppContext implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(AppContext.class);

    private final PlatformServices platform;
    private final SettingsFile settingsFile;
    private final boolean settingsUnreadable;
    private final Path settingsBackup;
    private final boolean settingsWritable;
    private final JsonFileStore<WorkspaceState> workspaceFile;
    private final SessionLock sessionLock;
    private final Workspaces workspaces;
    private final JsonFileStore<PluginSettings> pluginSettingsFile;
    private volatile PluginSettings pluginSettings;
    private final ConnectionStore connections;
    private final CredentialService credentials;
    private final deer.client.connections.SignInService signIn;
    private final deer.client.connections.MasterPassword masterPassword;
    private ClosedTabs closedTabs;
    private TextVersions textVersions;
    private final deer.client.core.AdminPolicy policy;
    private final deer.client.connections.NetworkProfileStore networkProfiles;
    private final deer.client.connections.CommandApprovals commandApprovals;
    private final PluginRegistry plugins;
    /** I motori non SQL (ADR 0026), accanto ai plugin SQL. */
    private final deer.client.engine.NoSqlRegistry noSql;
    private final DriverLibrary drivers;
    private final ConnectionFactory connectionFactory;
    /** La cronologia, quando il suo file è aperto: si apre in background. */
    private volatile QueryHistory history;
    /** Perché la cronologia non si è aperta; null se si è aperta o è ancora in apertura. */
    private volatile HistoryProblem historyProblem;
    /** L'apertura della cronologia, finita con o senza file. */
    private final java.util.concurrent.CompletableFuture<Void> historyOpened;
    private final SessionManager sessions;
    private final ExecutorService background = Executors.newVirtualThreadPerTaskExecutor();
    private final BackgroundTasks tasks = new BackgroundTasks();
    private volatile Settings settings;
    /** Quanto si aspettano le scritture in corso prima di chiudere l'app. */
    static final java.time.Duration WRITE_LIMIT = java.time.Duration.ofSeconds(5);
    private final Questions questions = new Questions();
    /** Preferenze, sessione, risultati e script si scrivono fuori dal thread JavaFX. */
    private final deer.client.app.save.WriteBehind writes = new deer.client.app.save.WriteBehind();
    /** I file che l'utente ha scelto di lasciare non finiti uscendo: {@link #close} non li aspetta. */
    private java.util.Set<Path> leftWrites = java.util.Set.of();
    /** La sessione letta in anticipo all'avvio; null dopo il primo uso. */
    private volatile WorkspaceState preloadedWorkspace;
    /** Dove è stata messa la sessione che non si è letta. */
    private volatile java.nio.file.Path unreadableSession;
    private final deer.client.app.shell.WorkspaceNames workspaceNames;
    /** Il workspace con nome letto in anticipo, se all'avvio ce n'era uno scelto. */
    private volatile PreloadedWorkspace preloadedNamed;

    /** Un workspace con nome letto dal thread dell'avvio: lo stato, o l'errore della lettura. */
    private record PreloadedWorkspace(String name, WorkspaceState state, Exception error) {}
    /** Configurazione e scelte dell'assistente AI, lette all'avvio. */
    private final deer.client.app.ai.AiMemory ai;
    /** La traccia JDBC, già sulla fabbrica delle connessioni: vale dalla prima che si apre. */
    private final deer.client.app.automation.TraceSupport trace;
    /** I modelli SQL, letti fuori dal thread JavaFX appena l'app parte. */
    private final java.util.concurrent.CompletableFuture<deer.client.app.features.SqlTemplates> templates;
    private final java.util.List<java.util.function.Consumer<deer.client.app.features.QueryLogEntry>> queryListeners =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    public AppContext() throws IOException {
        this.platform = PlatformServicesFactory.create();
        Path config = platform.directories().config();
        Path data = platform.directories().data();
        this.settingsFile = new SettingsFile(config.resolve("settings.json"));
        this.workspaceFile = new JsonFileStore<>(data.resolve("session.json"), WorkspaceState.class);
        this.workspaces = new Workspaces(data);
        this.workspaceNames = new deer.client.app.shell.WorkspaceNames(workspaces::names, background);
        this.sessionLock = SessionLock.take(data);
        SettingsFile.Loaded loaded = settingsFile.load();
        this.settings = loaded.value();
        this.settingsBackup = loaded.backup();
        this.settingsWritable = loaded.writable();
        this.settingsUnreadable = loaded.backupPending();
        this.templates = java.util.concurrent.CompletableFuture.supplyAsync(
                () -> new deer.client.app.features.SqlTemplates(config), background);
        // Gli editor le leggono poi dalla memoria, sul thread JavaFX.
        var preferences = java.util.concurrent.CompletableFuture.runAsync(() -> {
            deer.client.app.sqleditor.ExecutionPreferences.load(config);
            deer.client.app.sqleditor.WritingPreferences.load(config);
        }, background);
        deer.client.app.grid.ResultMemory.setDefaultLimitMb(settings.results().memoryMb());
        deer.client.app.grid.CellFormats.use(settings.results(), I18n.localeFor(settings.language()));
        this.connections = new ConnectionStore(platform.directories());
        this.connections.loadForRecovery();
        if (connections.recoveryProblem().isPresent()) {
            LOG.warn("Impossibile leggere il file delle connessioni {}", connections.file());
        }
        // Le finestre dell'assistente le chiedono poi dalla memoria, sul thread JavaFX.
        this.ai = new deer.client.app.ai.AiMemory(config, writes);
        var assistant = ai.load(background);
        var tracing = java.util.concurrent.CompletableFuture.supplyAsync(() -> new deer.client.app.automation
                .TraceSupport(config, platform.directories().logs()), background);
        // La policy dell'amministratore: accanto all'applicazione installata e nella configurazione.
        this.policy = deer.client.core.AdminPolicy.load(deer.client.core.AdminPolicy.locations(
                Optional.ofNullable(System.getProperty("jpackage.app-path")).map(Path::of), config));
        if (!policy.errors().isEmpty()) {
            LOG.error("Policy dell'amministratore non valida, tutte le restrizioni accese: {}",
                    policy.errors().stream().map(deer.client.core.Explanation::message).toList());
        } else if (policy.restricts()) {
            LOG.info("Policy dell'amministratore da {}", policy.sources());
        }
        deer.client.app.tools.AdminGuard.install(policy);
        this.networkProfiles = new deer.client.connections.NetworkProfileStore(config);
        try {
            this.networkProfiles.load();
        } catch (IOException e) {
            LOG.warn("network-profiles.json illeggibile: {}", e.getMessage());
        }
        this.commandApprovals = new deer.client.connections.CommandApprovals(config);
        try {
            this.commandApprovals.load();
        } catch (IOException e) {
            LOG.warn("command-approvals.json illeggibile: i comandi si chiederanno di nuovo: {}", e.getMessage());
        }
        this.masterPassword = new deer.client.connections.MasterPassword(config);
        try {
            masterPassword.load();
        } catch (IOException e) {
            LOG.error("Password principale non disponibile: {}", e.getMessage());
        }
        masterPassword.setPrompt(deer.client.app.tools.MasterPasswordDialog.prompt(masterPassword, questions));
        this.credentials = new CredentialService(platform.credentials(), masterPassword);
        this.pluginSettingsFile = new JsonFileStore<>(config.resolve("plugins.json"), PluginSettings.class);
        this.pluginSettings = readPluginSettings();
        // Con i plugin vietati dalla policy si caricano solo quelli inclusi nell'applicazione.
        this.plugins = policy.forbidPlugins() ? PluginRegistry.load()
                : PluginRegistry.load(new ExternalPluginLoader.Config(pluginsFolder(),
                        platform.directories().cache().resolve("plugins"), version(),
                        pluginSettings.trustedFingerprints(), java.util.Set.copyOf(pluginSettings.disabledPlugins())));
        this.noSql = deer.client.engine.NoSqlRegistry.load(plugins);
        this.drivers = new DriverLibrary(platform.directories().drivers());
        // Il modello di Deer Client sul computer: si scarica dalle preferenze e si accende alla prima richiesta.
        deer.client.ai.local.LocalAi.configure(platform.directories().data().resolve("ai"));
        this.connectionFactory = new ConnectionFactory(plugins, drivers);
        this.connectionFactory.setWalletPasswords(credentials::walletPassword);
        this.signIn = new deer.client.connections.SignInService(credentials,
                uri -> platform.desktop().browse(uri), I18n.t("signIn.done"));
        this.connectionFactory.setTokenProvider(new ConnectionFactory.TokenProvider() {
            @Override
            public char[] token(deer.client.core.ConnectionProfile profile, boolean interactive,
                    java.util.function.BooleanSupplier cancelled) throws deer.client.db.DatabaseException {
                return signIn.token(profile, interactive, cancelled);
            }

            @Override
            public String account(deer.client.core.ConnectionProfile profile) {
                return signIn.status(profile.id()).map(deer.client.connections.SignInService.Status::account)
                        .orElse("");
            }
        });
        // I comandi della shell si eseguono solo se l'utente ha approvato quel testo (CommandConfirm).
        this.connectionFactory.setCommandGate((kind, profile, command) ->
                commandApprovals.approved(kind, profile.id(), command));
        // Un server SSH mai visto non si accetta in silenzio: si mostra l'impronta e si chiede.
        this.connectionFactory.setHostKeyPrompt(deer.client.app.tools.HostKeyDialog.prompt());
        applyConnectTimeout();
        assistant.join();
        this.trace = tracing.join();
        this.trace.install(connectionFactory);
        // Aprire la cronologia sono una dozzina di istruzioni SQLite, più la pulizia delle voci
        // vecchie: fuori dal thread JavaFX, che all'avvio non deve aspettare il disco.
        this.historyOpened = java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                QueryHistory h = new QueryHistory(data);
                purgeHistory(h);
                history = h;
            } catch (java.sql.SQLException | LinkageError e) {
                // LinkageError: la libreria nativa di SQLite che il sistema non lascia caricare.
                HistoryProblem problem = HistoryProblem.of(e);
                LOG.warn("Cronologia non disponibile: {}", problem.cause());
                historyProblem = problem;
            }
        }, background);
        this.sessions = new SessionManager(this);
        preferences.join();
        LOG.info("Deer Client avviato: {} {}, cartelle {}", platform.os(), platform.architecture(),
                platform.directories());
    }

    /** Toglie dalla cronologia le query più vecchie dei giorni scelti nelle preferenze (0: nessuna). */
    private void purgeHistory(QueryHistory h) {
        try {
            int removed = h.purgeOlderThan(settings.connections().historyDays());
            if (removed > 0) {
                LOG.info("Cronologia: tolte {} query scadute", removed);
            }
        } catch (java.sql.SQLException e) {
            LOG.warn("Cronologia non ripulita: {}", e.getMessage());
        }
    }

    /** Il tempo d'apertura predefinito delle preferenze, per i profili che non ne hanno uno. */
    private void applyConnectTimeout() {
        if (connectionFactory != null) {
            connectionFactory.setDefaultConnectTimeout(java.time.Duration.ofSeconds(
                    settings.connections().connectTimeoutSeconds()));
        }
    }

    Path settingsBackup() {
        return settingsBackup;
    }

    boolean settingsWritable() {
        return settingsWritable;
    }

    private PluginSettings readPluginSettings() {
        try {
            return pluginSettingsFile.read().orElse(PluginSettings.defaults()).normalized();
        } catch (IOException e) {
            LOG.warn("plugins.json illeggibile: nessun firmatario fidato, nessun plugin disattivato: {}",
                    e.getMessage());
            return PluginSettings.defaults();
        }
    }

    /** La versione di Deer Client, dal manifest del jar; {@code 0.0.0} quando gira dai sorgenti. */
    public static String version() {
        return Optional.ofNullable(AppContext.class.getPackage().getImplementationVersion()).orElse("0.0.0");
    }

    /** La cartella dei plugin esterni: {@code plugins} nella cartella dati. Può non esistere ancora. */
    public Path pluginsFolder() {
        return platform.directories().plugins();
    }

    /** Firmatari fidati e plugin disattivati: valgono dal prossimo avvio. */
    public PluginSettings pluginSettings() {
        return pluginSettings;
    }

    public void updatePluginSettings(PluginSettings next) {
        pluginSettings = next.normalized();
        try {
            pluginSettingsFile.write(pluginSettings);
        } catch (IOException e) {
            LOG.error("Impossibile salvare le impostazioni dei plugin", e);
        }
    }

    public PlatformServices platform() {
        return platform;
    }

    /** Configurazione e scelte dell'assistente AI, in memoria: le usano le classi di {@code ai}. */
    public deer.client.app.ai.AiMemory ai() {
        return ai;
    }

    /** La traccia JDBC: per quali connessioni è accesa, e gli ultimi eventi. */
    public deer.client.app.automation.TraceSupport trace() {
        return trace;
    }

    public Settings settings() {
        return settings;
    }

    boolean settingsUnreadable() {
        return settingsUnreadable;
    }

    public void updateSettings(Settings next) {
        settings = next.normalized();
        deer.client.app.grid.ResultMemory.setDefaultLimitMb(settings.results().memoryMb());
        deer.client.app.grid.CellFormats.use(settings.results(), I18n.locale());
        applyConnectTimeout();
        if (!settingsWritable) {
            return;
        }
        writes.save(settingsFile.file(), settings, settingsFile::write).whenComplete((done, e) -> {
            if (e != null) {
                LOG.error("Impossibile salvare le impostazioni", e);
            }
        });
    }

    /** Le scritture fuori dal thread JavaFX: chi legge un file da qui scritto guarda prima qui. */
    public deer.client.app.save.WriteBehind writes() {
        return writes;
    }

    /** Il lavoro sui file scelti dall'utente: in coda con {@link #writes()} e mostrato tra le attività. */
    public deer.client.app.save.FileWork fileWork() {
        return new deer.client.app.save.FileWork(writes, tasks);
    }

    /**
     * Legge {@code session.json} in anticipo, dal thread che prepara l'avvio: la prima {@link
     * #readWorkspace()} trova la sessione già letta e il thread JavaFX non aspetta il disco. Lo stesso per le
     * preferenze della shell, la sola lettura e i nomi dei workspace, che la finestra
     * mostra appena nasce.
     */
    void preloadWorkspace() {
        preloadedWorkspace = readWorkspaceFile();
        workspaceNames.load();
        Path config = platform.directories().config();
        deer.client.app.readonly.ReadOnlySwitch.preload(config, writes);
        String name = deer.client.app.shell.ShellSettings.preload(config, writes).get().workspace();
        if (name.isEmpty()) {
            return;
        }
        try {
            preloadedNamed = new PreloadedWorkspace(name, workspaces.read(name), null);
        } catch (IOException | RuntimeException e) {
            preloadedNamed = new PreloadedWorkspace(name, null, e);
        }
    }

    /** I nomi dei workspace, in memoria. */
    deer.client.app.shell.WorkspaceNames workspaceNames() {
        return workspaceNames;
    }

    Workspaces.Draft workspaceDraft(String name, WorkspaceState opened, WorkspaceState visible) {
        return workspaces.draft(name, opened, visible);
    }

    /** La sincronizzazione e i salvataggi dei workspace non scrivono nello stesso momento. */
    public <T> T withWorkspaceFiles(deer.client.app.save.FileTurns.Step<T> step) throws IOException {
        synchronized (workspaces) {
            return step.run();
        }
    }

    /**
     * Lo stato del workspace con nome: quello letto all'avvio, se è lo stesso
     * nome e non è ancora stato preso, altrimenti dal file.
     */
    public WorkspaceState readWorkspace(String name) throws IOException {
        PreloadedWorkspace early = preloadedNamed;
        if (early != null) {
            // Come la sessione predefinita: vale una volta sola, all'avvio.
            preloadedNamed = null;
            if (early.name().equals(name)) {
                if (early.error() instanceof IOException io) {
                    throw io;
                }
                if (early.error() instanceof RuntimeException r) {
                    throw r;
                }
                return early.state();
            }
        }
        var waiting = writes.pending(workspaces.path(name), WorkspaceState.class);
        return waiting.isPresent() ? waiting.get() : workspaces.read(name);
    }

    public WorkspaceState readWorkspace() {
        WorkspaceState early = preloadedWorkspace;
        if (early != null) {
            // Vale una volta sola, all'avvio: dopo, il file può essere cambiato.
            preloadedWorkspace = null;
            return early;
        }
        return writes.pending(workspaceFile.file(), WorkspaceState.class).orElseGet(this::readWorkspaceFile);
    }

    private WorkspaceState readWorkspaceFile() {
        try {
            return workspaceFile.read().orElse(WorkspaceState.empty());
        } catch (IOException e) {
            LOG.warn("session.json illeggibile: {}", e.getMessage());
            try {
                // Il prossimo salvataggio non deve sostituire le schede che non si sono lette.
                unreadableSession = workspaceFile.setAside();
                LOG.warn("La sessione illeggibile sta in {}", unreadableSession);
            } catch (IOException | RuntimeException notMoved) {
                LOG.error("La sessione illeggibile non si riesce a mettere da parte", notMoved);
            }
            return WorkspaceState.empty();
        }
    }

    /** Dove sta la sessione che non si è letta, una volta sola; vuoto se si è letta. */
    java.util.Optional<java.nio.file.Path> takeUnreadableSession() {
        var aside = java.util.Optional.ofNullable(unreadableSession);
        unreadableSession = null;
        return aside;
    }

    /** Falso se un'altra copia aperta sugli stessi dati tiene già la sessione: questa non la salva. */
    boolean ownsSession() {
        return sessionLock.owner();
    }

    /** Scrive fuori dal thread JavaFX la sessione predefinita; l'errore va nel log e nel future. */
    public java.util.concurrent.CompletableFuture<?> writeWorkspace(WorkspaceState state) {
        return writes.save(workspaceFile.file(), state, value -> {
            workspaceFile.write(value);
            return true;
        }).whenComplete((done, e) -> {
            if (e != null) {
                LOG.error("Impossibile salvare la sessione", e);
            }
        });
    }

    /** Legge fuori dal thread JavaFX un workspace, vuoto per quello predefinito; l'errore arriva nel future. */
    java.util.concurrent.CompletableFuture<WorkspaceState> readWorkspaceLater(String name) {
        return name.isEmpty() ? java.util.concurrent.CompletableFuture.supplyAsync(this::readWorkspace, background)
                : deer.client.app.save.FileTurns.submit(writes, workspaces.path(name), () -> workspaces.read(name));
    }

    /**
     * Crea il file di un workspace, fuori dal thread JavaFX.
     *
     * @return falso se c'è già un workspace con quel nome, che resta com'è
     */
    java.util.concurrent.CompletableFuture<Boolean> createWorkspace(String name, WorkspaceState state) {
        return deer.client.app.save.FileTurns.submit(writes, workspaces.path(name), () -> withWorkspaceFiles(() -> {
            if (workspaces.exists(name)) {
                return false;
            }
            workspaces.write(name, state);
            return true;
        }));
    }

    /** Toglie il workspace di {@link #createWorkspace} a cui l'utente ha rinunciato, se si è creato. */
    void undoCreateWorkspace(String name, java.util.concurrent.CompletableFuture<Boolean> created) {
        // Un passo dopo, sullo stesso file: a questo punto la creazione è finita.
        deer.client.app.save.FileTurns.submit(writes, workspaces.path(name), () -> {
            if (!created.isCompletedExceptionally() && created.join()) {
                workspaces.delete(name);
            }
            return null;
        }).whenComplete((done, e) -> {
            if (e != null) {
                LOG.warn("Workspace annullato non tolto: {}", Fx.message(e));
            }
        });
    }

    /** Elimina il file di un workspace, dopo le sue scritture già chieste. */
    java.util.concurrent.CompletableFuture<?> deleteWorkspace(String name, Workspaces.Draft renamed) {
        return deer.client.app.save.FileTurns.submit(writes, workspaces.path(name), () -> withWorkspaceFiles(() -> {
            if (renamed == null) {
                workspaces.delete(name);
            } else {
                renamed.removeOriginal();
            }
            return null;
        }));
    }

    /** Scrive fuori dal thread JavaFX lo stato di un workspace con nome; l'errore arriva nel future. */
    java.util.concurrent.CompletableFuture<?> writeWorkspace(String name, WorkspaceState state) {
        return writes.save(workspaces.path(name), state, value -> {
            workspaces.write(name, value);
            return true;
        });
    }

    /** Salva lo stato della finestra, proteggendo le modifiche arrivate dal profilo. */
    java.util.concurrent.CompletableFuture<?> writeWorkspace(String name, WorkspaceState state,
            Workspaces.Draft draft) {
        return writes.save(workspaces.path(name), state, value -> draft.save(value,
                copy -> Fx.later(() -> {
                    workspaceNames.added(copy);
                    deer.client.app.automation.Notifications.notify(
                            deer.client.app.automation.Notifications.Level.WARNING, I18n.t("menu.workspaces"),
                            I18n.t("workspace.localCopy", name, copy));
                })));
    }

    public ConnectionStore connections() {
        return connections;
    }

    /**
     * Le connessioni che le funzioni SQL (editor, confronti, export e copia,
     * dashboard, strumenti, assistente) elencano: tutte tranne quelle dei
     * motori non SQL, che hanno il loro spazio di lavoro (ADR 0026).
     */
    public java.util.List<deer.client.core.ConnectionProfile> sqlConnections() {
        return connections.all().stream().filter(p -> !noSql.handles(p.driverId())).toList();
    }

    public deer.client.connections.SignInService signIn() {
        return signIn;
    }

    public CredentialService credentials() {
        return credentials;
    }

    private deer.client.app.restore.RestoreService restore;

    /** Le copie di ripristino di questo computer. */
    public synchronized deer.client.app.restore.RestoreService restore() {
        if (restore == null) {
            restore = new deer.client.app.restore.RestoreService(this, platform.directories().data());
        }
        return restore;
    }

    /** La policy dell'amministratore di questa esecuzione: {@code AdminPolicy.NONE} senza file. */
    public deer.client.core.AdminPolicy policy() {
        return policy;
    }

    /** I comandi della shell delle connessioni approvati dall'utente. */
    public deer.client.connections.CommandApprovals commandApprovals() {
        return commandApprovals;
    }

    /** I profili di rete ({@code network-profiles.json}). */
    public deer.client.connections.NetworkProfileStore networkProfiles() {
        return networkProfiles;
    }

    /**
     * Le chiavi dell'archivio credenziali che l'applicazione può aver
     * scritto: connessioni, profili di rete, chiavi
     * dell'assistente AI. Servono a cifrare, ricifrare o riportare in chiaro i
     * segreti quando cambia la password principale.
     */
    public java.util.List<String> knownCredentialKeys() {
        return deer.client.app.tools.SecurityKeys.collect(connections.all(), networkProfiles.all());
    }

    public PluginRegistry plugins() {
        return plugins;
    }

    /** I plugin dei motori non SQL. */
    public deer.client.engine.NoSqlRegistry noSql() {
        return noSql;
    }

    public DriverLibrary drivers() {
        return drivers;
    }

    public ConnectionFactory connectionFactory() {
        return connectionFactory;
    }

    /**
     * I modelli SQL ({@code sel}, {@code ins}…), dalla cartella di configurazione.
     * Se la lettura non è finita la aspetta: sul thread JavaFX si usa
     * {@link #templatesLoading()}.
     */
    public deer.client.app.features.SqlTemplates templates() {
        return templates.join();
    }

    /** Finisce quando i modelli SQL sono letti. */
    public java.util.concurrent.CompletableFuture<deer.client.app.features.SqlTemplates> templatesLoading() {
        return templates;
    }

    /** Scrive i modelli SQL fuori dal thread che chiede; l'errore arriva nel future. */
    public java.util.concurrent.CompletableFuture<?> saveTemplates() {
        deer.client.app.features.SqlTemplates now = templates();
        return deer.client.app.save.FileTurns.submit(writes, now.file(), () -> {
            now.save();
            return null;
        });
    }

    /**
     * Scrive le connessioni in memoria fuori dal thread che chiede: chi
     * le cambia sul thread JavaFX usa {@code keep}, {@code drop} o
     * {@code keepImported}, poi questo. Se la scrittura fallisce lo dice
     * all'utente: la connessione vale finché l'app è aperta, e la prossima
     * scrittura la riprova.
     */
    public java.util.concurrent.CompletableFuture<?> saveConnections() {
        return save(connections.file(), connections::save, "conn.saveFailed");
    }

    /**
     * Salva una connessione e, se è cambiata, la sua password: valgono subito, e si scrivono dopo.
     *
     * @throws IOException se la connessione ha una password in chiaro nell'URL o tra le proprietà: non si salva
     */
    public void saveConnection(deer.client.core.ConnectionProfile profile, deer.client.core.Secret password,
            boolean passwordChanged) throws IOException {
        connections.keep(profile);
        saveConnections();
        if (passwordChanged || !profile.savePassword()) {
            saveCredentials(password.isEmpty() && !profile.savePassword() ? credentials.forgetting(profile)
                    : credentials.remembering(profile, password), "conn.saveFailed");
        }
    }

    /** Come {@link #saveConnections}, per i profili di rete cambiati con {@code keep} e {@code drop}. */
    public java.util.concurrent.CompletableFuture<?> saveNetworkProfiles() {
        return save(networkProfiles.file(), networkProfiles::save, "net.saveFailed");
    }

    /**
     * Come {@link #saveConnections}, per i comandi che l'utente ha approvato: se
     * il file non si scrive l'approvazione vale finché l'app è aperta.
     */
    public java.util.concurrent.CompletableFuture<?> saveApprovals() {
        return save(commandApprovals.file(), commandApprovals::save, "conn.cmd.approveFailed");
    }

    /**
     * Scrive nell'archivio delle password del sistema, che può fermarsi, fuori
     * dal thread che chiede. La modifica vale già. Una alla volta, e alla
     * chiusura si aspettano come i file.
     *
     * @return finisce con l'errore se l'archivio non la prende
     */
    public java.util.concurrent.CompletableFuture<?> saveCredentials(CredentialService.Change change) {
        return deer.client.app.save.FileTurns.submit(writes, credentialsTurn(), () -> {
            try {
                change.write();
            } catch (deer.client.platform.CredentialException e) {
                throw new CompletionException(e);
            }
            return null;
        });
    }

    /**
     * Come {@link #saveCredentials(CredentialService.Change)}, e se l'archivio non la prende lo dice all'utente.
     *
     * @param failed la chiave del titolo dell'errore
     */
    public java.util.concurrent.CompletableFuture<?> saveCredentials(CredentialService.Change change, String failed) {
        var saved = saveCredentials(change);
        Fx.on(saved, done -> { }, e -> Fx.error(I18n.t(failed), e));
        return saved;
    }

    /** Il posto dell'archivio delle password nella coda delle scritture: un nome, non un file. */
    private Path credentialsTurn() {
        return platform.directories().config().resolve("archivio-password");
    }

    /** Come si chiama per l'utente ciò che si sta ancora scrivendo. */
    String writeName(Path file) {
        return file.equals(credentialsTurn().toAbsolutePath().normalize())
                ? CredentialStoreNames.of(credentials.store()) : file.toString();
    }

    @FunctionalInterface
    private interface FileWriting {
        void write() throws IOException;
    }

    private java.util.concurrent.CompletableFuture<?> save(Path file, FileWriting writing, String failed) {
        var saved = deer.client.app.save.FileTurns.submit(writes, file, () -> {
            writing.write();
            return null;
        });
        Fx.on(saved, done -> { }, e -> Fx.error(I18n.t(failed), e));
        return saved;
    }

    /** Chi vuole sapere di ogni istruzione eseguita da un editor (il log delle query). */
    public void onQueryExecuted(java.util.function.Consumer<deer.client.app.features.QueryLogEntry> listener) {
        queryListeners.add(listener);
    }

    /** Toglie un ascoltatore di {@link #onQueryExecuted}: una finestra chiusa non resta in elenco. */
    public void removeQueryListener(java.util.function.Consumer<deer.client.app.features.QueryLogEntry> listener) {
        queryListeners.remove(listener);
    }

    /** Un editor ha eseguito un'istruzione: lo dice agli ascoltatori. Sicuro da qualsiasi thread. */
    public void queryExecuted(deer.client.app.features.QueryLogEntry entry) {
        for (var l : queryListeners) {
            l.accept(entry);
        }
    }

    /** La cronologia, se il suo file si è aperto. */
    public Optional<QueryHistory> history() {
        return Optional.ofNullable(history);
    }

    /** Perché la cronologia non si è aperta, se non si è aperta. */
    Optional<HistoryProblem> historyProblem() {
        return Optional.ofNullable(historyProblem);
    }

    /** Finisce quando la cronologia è aperta, o quando si sa che non si apre. */
    public java.util.concurrent.CompletableFuture<Void> historyOpened() {
        return historyOpened;
    }

    public SessionManager sessions() {
        return sessions;
    }

    /** Gli editor chiusi da poco. Si leggono dal disco la prima volta che servono. */
    public synchronized ClosedTabs closedTabs() {
        if (closedTabs == null) {
            closedTabs = new ClosedTabs(platform.directories().data().resolve("closed-tabs.json"), background(),
                    this::ownsSession);
        }
        return closedTabs;
    }

    /** Le versioni del testo degli editor. */
    public synchronized TextVersions textVersions() {
        if (textVersions == null) {
            textVersions = new TextVersions(platform.directories().data().resolve("text-versions.json"),
                    background(), this::ownsSession);
        }
        return textVersions;
    }

    public ExecutorService background() {
        return background;
    }

    /** Un lavoro fuori dal thread JavaFX, come una lettura dal disco; l'errore arriva nel future. */
    public <T> CompletableFuture<T> inBackground(Callable<T> work) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return work.call();
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }, background);
    }

    /** Le domande di chi apre una connessione, una alla volta. */
    public Questions questions() {
        return questions;
    }

    /**
     * Il registro delle attività in background: chi esegue un lavoro lungo
     * (export, import, confronti) lo apre con {@link BackgroundTasks#start}
     * e l'utente lo vede nella barra di stato e nella finestra delle attività.
     */
    public BackgroundTasks tasks() {
        return tasks;
    }

    /**
     * La cartella degli script del pannello «Script»: quella scelta nelle
     * preferenze o, se non è stata scelta, {@code scripts} nella cartella dati.
     * Può non esistere ancora.
     */
    public Path scriptsFolder() {
        String configured = settings.scriptsFolder();
        return configured == null || configured.isBlank() ? platform.directories().data().resolve("scripts")
                : Path.of(configured);
    }

    /** L'utente, avvertito, esce senza aspettare le scritture di questi file. */
    void leaveWrites(java.util.Set<Path> files) {
        leftWrites = java.util.Set.copyOf(files);
    }

    @Override
    public void close() {
        deer.client.app.automation.Notifications.stopSaving(writes);
        // Ciò che l'utente ha lasciato in scrittura, al massimo per WRITE_LIMIT.
        if (!writes.drainWrites(WRITE_LIMIT, leftWrites)) {
            LOG.warn("Salvataggi non completati alla chiusura");
        }
        deer.client.ai.local.LocalAi.shared().ifPresent(deer.client.ai.local.LocalAi::stop);
        sessions.closeAll();
        // La cronologia può essere ancora in apertura: si aspetta, così si chiude anche lei.
        try {
            historyOpened.get(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            LOG.debug("Apertura della cronologia: {}", e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        background.shutdownNow();
        // Dopo le sessioni: i plugin esterni liberano le copie dei loro file.
        plugins.close();
        QueryHistory open = history;
        if (open != null) {
            // Non dal thread che chiude l'app, che è quello JavaFX: la chiude un thread a parte, e
            // la chiusura lo aspetta al più cinque secondi.
            Thread closer = Thread.ofPlatform().daemon().name("deer-history-close").start(() -> {
                try {
                    open.close();
                } catch (java.sql.SQLException e) {
                    LOG.debug("Chiusura della cronologia: {}", e.getMessage());
                }
            });
            try {
                closer.join(java.time.Duration.ofSeconds(5));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        // Per ultima: fino a qui la copia che si apre adesso non deve scrivere la sessione.
        sessionLock.close();
    }
}
