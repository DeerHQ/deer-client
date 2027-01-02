package deer.client.app.cli;

import deer.client.analysis.composite.CompositeStore;
import deer.client.analysis.composite.RunHistory;
import deer.client.app.Settings;
import deer.client.app.tools.SavedTasks;
import deer.client.connections.CommandApprovals;
import deer.client.connections.ConnectionStore;
import deer.client.connections.CredentialKeys;
import deer.client.connections.CredentialService;
import deer.client.connections.MasterPassword;
import deer.client.connections.NetworkProfileStore;
import deer.client.core.AdminPolicy;
import deer.client.core.ConnectionProfile;
import deer.client.core.ProxySettings;
import deer.client.core.Secret;
import deer.client.core.SshSettings;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExplainedDatabaseException;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectAttempt;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.EngineProblem;
import deer.client.engine.PluginRegistry;
import deer.client.engine.RouteSecrets;
import deer.client.platform.AppDirectories;
import deer.client.platform.CredentialException;
import deer.client.platform.CredentialStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Ciò che serve alla CLI, senza interfaccia: la stessa configurazione e lo
 * stesso archivio delle credenziali dell'applicazione. Le connessioni si
 * aprono solo con ciò che è già salvato: la CLI non chiede mai password, non
 * scarica driver e non accetta server SSH mai visti.
 */
public final class CliContext implements AutoCloseable {
    private final AppDirectories directories;
    private final ConnectionStore connections;
    private final CredentialService credentials;
    private final AdminPolicy policy;
    private final NetworkProfileStore networks;
    private final PluginRegistry plugins;
    private final DriverLibrary drivers;
    private final ConnectionFactory factory;
    private final deer.client.engine.NoSqlRegistry noSql;
    private final Settings settings;
    private final Map<String, DatabaseSession> open = new LinkedHashMap<>();

    /**
     * @param directories le cartelle dell'applicazione
     * @param store l'archivio delle credenziali del sistema
     * @param plugins i plugin; {@code null} per caricarli come l'applicazione
     */
    public CliContext(AppDirectories directories, CredentialStore store, PluginRegistry plugins) throws IOException {
        this.directories = directories;
        Path config = directories.config();
        this.connections = new ConnectionStore(directories);
        connections.load();
        this.policy = AdminPolicy.load(AdminPolicy.locations(
                Optional.ofNullable(System.getProperty("jpackage.app-path")).map(Path::of), config));
        deer.client.app.tools.AdminGuard.install(policy);
        // L'interruttore «Solo lettura» dell'interfaccia vale anche qui: stessa cartella, stesso file.
        deer.client.core.ReadOnlyMode.open(config);
        this.networks = new NetworkProfileStore(config);
        networks.load();
        CommandApprovals approvals = new CommandApprovals(config);
        approvals.load();
        MasterPassword master = new MasterPassword(config);
        master.load();
        this.credentials = new CredentialService(store, master);
        this.plugins = plugins != null ? plugins : PluginRegistry.load();
        this.drivers = new DriverLibrary(directories.drivers());
        this.factory = new ConnectionFactory(this.plugins, drivers);
        factory.setWalletPasswords(credentials::walletPassword);
        this.noSql = deer.client.engine.NoSqlRegistry.load(this.plugins);
        deer.client.connections.SignInService signIn =
                new deer.client.connections.SignInService(credentials, null, "");
        factory.setTokenProvider(new ConnectionFactory.TokenProvider() {
            @Override
            public char[] token(ConnectionProfile profile, boolean interactive,
                    java.util.function.BooleanSupplier cancelled) throws DatabaseException {
                return signIn.token(profile, interactive, cancelled);
            }

            @Override
            public String account(ConnectionProfile profile) {
                return signIn.status(profile.id()).map(deer.client.connections.SignInService.Status::account)
                        .orElse("");
            }
        });
        factory.setCommandGate((kind, profile, command) -> approvals.approved(kind, profile.id(), command));
        this.settings = Settings.read(config.resolve("settings.json")).orElse(Settings.defaults()).normalized();
    }

    public Path configDir() {
        return directories.config();
    }

    public CredentialService credentials() {
        return credentials;
    }

    public AppDirectories directories() {
        return directories;
    }

    public List<ConnectionProfile> sqlConnections() {
        return connections.all().stream().filter(p -> !noSql.handles(p.driverId())).toList();
    }

    /**
     * Le connessioni con quel nome o, se nessuna si chiama così, con quell'id, o con quel nome scritto con altre
     * maiuscole. Più d'una se il nome è ambiguo: chi scrive deve fermarsi, non sceglierne una.
     */
    public List<ConnectionProfile> connections(String nameOrId) {
        List<ConnectionProfile> exact = connections.all().stream().filter(p -> p.name().equals(nameOrId)).toList();
        if (!exact.isEmpty()) {
            return exact;
        }
        Optional<ConnectionProfile> byId = connections.byId(nameOrId);
        return byId.isPresent() ? List.of(byId.get()) : connections.all().stream()
                .filter(p -> p.name().equalsIgnoreCase(nameOrId)).toList();
    }

    public Optional<ConnectionProfile> byId(String id) {
        return connections.byId(id);
    }

    public SavedTasks savedTasks() {
        return new SavedTasks(directories.config());
    }

    public CompositeStore composites() {
        return new CompositeStore(directories.config());
    }

    public RunHistory history() {
        return new RunHistory(directories.data());
    }

    /** Gli insiemi di regole di qualità, dalla cartella scelta nell'applicazione. */
    public deer.client.analysis.quality.QualityStore quality() throws IOException {
        return new deer.client.analysis.quality.QualitySettings(directories.config()).store();
    }

    public deer.client.analysis.quality.QualityHistory qualityHistory() {
        return new deer.client.analysis.quality.QualityHistory(directories.data());
    }

    public Settings settings() {
        return settings;
    }

    /** Il plugin di una connessione. */
    public DatabasePlugin plugin(ConnectionProfile profile) throws DatabaseException {
        requireSql(profile);
        return factory.plugin(profile);
    }

    /** Le connessioni non SQL (ADR 0026) non hanno query, export né copie: lo si dice, senza «nessun driver». */
    private void requireSql(ConnectionProfile profile) throws DatabaseException {
        if (noSql.handles(profile.driverId())) {
            throw new DatabaseException("«" + profile.name() + "» è una connessione NoSQL: la riga di comando lavora "
                    + "solo sui database SQL. Aprila dall'applicazione.");
        }
    }

    /** Apre (una volta sola) la connessione, con password e segreti dall'archivio. */
    public synchronized DatabaseSession open(ConnectionProfile requested) throws IOException, DatabaseException {
        DatabaseSession known = open.get(requested.id());
        if (known != null) {
            return known;
        }
        DatabaseSession s = openNew(requested);
        open.put(requested.id(), s);
        return s;
    }

    /** Una sessione in più, che chiude chi la chiede: gli utenti di una prova di carico. */
    public synchronized DatabaseSession openNew(ConnectionProfile requested) throws IOException, DatabaseException {
        requireSql(requested);
        ConnectionProfile policed = policy.apply(settings.connections().limited(requested));
        NetworkProfileStore.Resolved route = networks.resolve(policed);
        ConnectionProfile profile = route.profile();
        DatabasePlugin plugin;
        try {
            plugin = factory.plugin(profile);
        } catch (ExplainedDatabaseException e) {
            if (e.explanation().code() == EngineProblem.NO_DRIVER) {
                throw new MissingException(e.getMessage(), e);
            }
            throw e;
        }
        if (!drivers.isReady(plugin.driverSource(profile))) {
            throw new MissingException("Il driver di " + plugin.displayName() + " non è ancora scaricato: apri la "
                    + "connessione una volta dall'applicazione");
        }
        List<Secret> toClose = new ArrayList<>();
        try {
            Secret password;
            if (plugin.usesCredentials(profile.customUrl()) && !profile.user().isEmpty()
                    && !profile.options().hooks().credentialCommand().present()
                    && !profile.options().signIn().token()) {
                var saved = credentials.password(profile);
                if (saved.isEmpty() && plugin.requiresPassword(profile.customUrl())) {
                    throw new MissingException("La password di «" + profile.name()
                            + "» non è nell'archivio delle credenziali: salvala dall'applicazione");
                }
                password = saved.orElseGet(() -> Secret.of(""));
            } else {
                password = Secret.of("");
            }
            toClose.add(password);
            RouteSecrets secrets = secrets(route, toClose);
            DatabaseSession s = factory.openRoute(profile, password, secrets, new ConnectAttempt());
            return s;
        } catch (CredentialException e) {
            throw new MissingException("Archivio delle credenziali: " + e.getMessage());
        } finally {
            toClose.forEach(Secret::close);
        }
    }

    private RouteSecrets secrets(NetworkProfileStore.Resolved route, List<Secret> toClose)
            throws CredentialException, MissingException {
        ConnectionProfile p = route.profile();
        CredentialKeys.RouteKeys keys = route.keys();
        SshSettings ssh = p.options().ssh();
        Secret sshSecret = Secret.of("");
        List<Secret> jumps = new ArrayList<>();
        if (ssh.enabled()) {
            for (int i = 0; i < ssh.jumpHosts().size(); i++) {
                Secret s = ssh.jumpHosts().get(i).needsSecret() ? stored(keys.jump(i), "del jump host " + (i + 1))
                        : Secret.of("");
                toClose.add(s);
                jumps.add(s);
            }
            if (ssh.auth() != SshSettings.SshAuth.AGENT) {
                sshSecret = stored(keys.ssh(), "SSH");
                toClose.add(sshSecret);
            }
        }
        Secret proxySecret = Secret.of("");
        ProxySettings proxy = p.options().proxy();
        if (proxy.enabled() && proxy.authenticated()) {
            proxySecret = stored(keys.proxy(), "del proxy");
            toClose.add(proxySecret);
        }
        return new RouteSecrets(sshSecret, jumps, proxySecret);
    }

    private Secret stored(String key, String what) throws CredentialException, MissingException {
        return credentials.secret(key).orElseThrow(() -> new MissingException("Il segreto " + what
                + " non è nell'archivio delle credenziali: salvalo dall'applicazione"));
    }

    @Override
    public synchronized void close() {
        open.values().forEach(DatabaseSession::close);
        open.clear();
        drivers.close();
    }

    /** Qualcosa che la CLI non trova: connessione, attività, driver o credenziali. */
    public static final class MissingException extends IOException {
        private static final long serialVersionUID = 1L;

        public MissingException(String message) {
            super(message);
        }

        private MissingException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
