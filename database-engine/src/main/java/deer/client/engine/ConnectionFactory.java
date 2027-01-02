package deer.client.engine;

import deer.client.core.ConnectionCommand;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Explained;
import deer.client.core.Explanation;
import deer.client.core.IsolationLevel;
import deer.client.core.Secret;
import deer.client.core.SignIn;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExplainedDatabaseException;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.trace.TraceMasking;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Duration;
import java.sql.Driver;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Apre le connessioni JDBC di un profilo: strada di rete (tunnel SSH, proxy
 * SOCKS), proprietà SSL del plugin, poi le impostazioni d'avvio (isolamento,
 * catalogo e schema predefiniti, query d'avvio).
 *
 * <p>L'apertura ha un tempo massimo: quello del profilo
 * ({@link ConnectionOptions#connectTimeoutSeconds()}) o, se è zero, quello
 * predefinito ({@link #setDefaultConnectTimeout}). Vale per il proxy, per il
 * tunnel SSH e per il driver (con {@link DatabasePlugin#connectTimeoutProperties});
 * allo scadere l'apertura si ferma comunque, anche se il driver non ha
 * rinunciato. Un'apertura si può anche annullare con un {@link ConnectAttempt}.
 */
public final class ConnectionFactory {
    /** Il tempo d'apertura predefinito, finché le preferenze non ne danno un altro. */
    public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(20);
    private static final Logger LOG = LoggerFactory.getLogger(ConnectionFactory.class);

    private final PluginRegistry plugins;
    private final DriverLibrary drivers;
    private volatile Path knownHosts = Path.of(System.getProperty("user.home"), ".ssh", "known_hosts");
    private volatile Duration defaultTimeout = DEFAULT_CONNECT_TIMEOUT;
    private volatile String sshAgent = SshAgentConnector.locate();
    private volatile HostKeyPrompt hostKeyPrompt;
    private volatile CommandGate commandGate;

    public ConnectionFactory(PluginRegistry plugins, DriverLibrary drivers) {
        this.plugins = plugins;
        this.drivers = drivers;
    }

    /** Apre una connessione JDBC nuova con le stesse impostazioni. */
    @FunctionalInterface
    public interface Opener {
        Connection open() throws DatabaseException;
    }

    /**
     * Il file {@code known_hosts} con cui si controllano le chiavi dei
     * server SSH. Il predefinito è quello dell'utente, {@code ~/.ssh/known_hosts}.
     *
     * @param file il file, o {@code null} per non controllare (solo per le prove)
     */
    public void setKnownHostsFile(Path file) {
        this.knownHosts = file;
    }

    /**
     * Chi chiede all'utente se fidarsi di un server SSH mai visto, mostrando
     * l'impronta della chiave. Senza ({@code null}, il predefinito) un server
     * che non è in {@code known_hosts} si rifiuta: non si accetta mai in
     * silenzio.
     */
    public void setHostKeyPrompt(HostKeyPrompt prompt) {
        this.hostKeyPrompt = prompt;
    }

    /**
     * Chi dice se i comandi della shell di una connessione sono stati
     * approvati dall'utente. Senza ({@code null}, il predefinito) nessun
     * comando si esegue: la connessione che ne ha uno non si apre.
     */
    public void setCommandGate(CommandGate gate) {
        this.commandGate = gate;
    }

    /** Chi procura il gettone dei profili che accedono con l'identità aziendale. */
    public interface TokenProvider {
        /**
         * @param interactive falso per le connessioni aperte dopo la prima: non si apre il browser
         * @param cancelled vero quando chi apre non aspetta più
         * @return il gettone; chi lo riceve cancella i caratteri
         */
        char[] token(ConnectionProfile profile, boolean interactive, java.util.function.BooleanSupplier cancelled)
                throws DatabaseException;

        /** L'account con cui si è entrati, vuoto se non si sa. */
        String account(ConnectionProfile profile);
    }

    private volatile TokenProvider tokens;

    public void setTokenProvider(TokenProvider provider) {
        this.tokens = provider;
    }

    private TokenProvider tokens(ConnectionProfile profile) throws DatabaseException {
        TokenProvider provider = tokens;
        DatabasePlugin plugin = plugin(profile);
        SignIn.Kind kind = profile.options().signIn().kind();
        if (provider == null || !plugin.signInKinds().contains(kind)) {
            throw new ExplainedDatabaseException(Explanation.of(EngineProblem.SIGN_IN_UNSUPPORTED,
                    plugin.displayName()));
        }
        return provider;
    }

    /** Il gettone è passato e il server ha detto no: il problema è il permesso, non l'identità. */
    private DatabaseException denied(ConnectionProfile profile, DatabaseException e) {
        TokenProvider provider = tokens;
        boolean refused = e.sqlState() != null && e.sqlState().startsWith("28") || e.vendorCode() == 18456;
        if (provider == null || !profile.options().signIn().token() || !refused) {
            return e;
        }
        return new ExplainedDatabaseException(Explanation.of(EngineProblem.SIGN_IN_DENIED,
                provider.account(profile), String.valueOf(e.getMessage())),
                e.sqlState(), e.vendorCode(), e);
    }

    /**
     * Il tempo d'apertura dei profili che non ne chiedono uno loro.
     *
     * @param timeout il tempo, maggiore di zero
     */
    public void setDefaultConnectTimeout(Duration timeout) {
        if (timeout == null || timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("tempo d'apertura non valido: " + timeout);
        }
        this.defaultTimeout = timeout;
    }

    /**
     * Il tempo d'apertura di un profilo: il suo, o quello predefinito.
     *
     * @param profile il profilo
     * @return il tempo massimo
     */
    public Duration connectTimeout(ConnectionProfile profile) {
        int seconds = profile.options().connectTimeoutSeconds();
        return seconds > 0 ? Duration.ofSeconds(seconds) : defaultTimeout;
    }

    /**
     * L'agente SSH da usare per i tunnel con {@link deer.client.core.SshSettings.SshAuth#AGENT}. Il
     * predefinito si legge da {@code SSH_AUTH_SOCK} (su Windows, se manca, la
     * pipe dell'agente OpenSSH).
     *
     * @param address il socket Unix o la pipe, {@code null} per nessun agente
     */
    public void setSshAgent(String address) {
        this.sshAgent = address;
    }

    public DatabasePlugin plugin(ConnectionProfile profile) throws DatabaseException {
        return plugins.byId(profile.driverId())
                .orElseThrow(() -> new ExplainedDatabaseException(Explanation.of(EngineProblem.NO_DRIVER,
                        profile.driverId())));
    }

    /**
     * Apre la sessione. La password resta in memoria finché la sessione è
     * aperta, per la seconda connessione dei metadati; non viene scritta altrove.
     */
    public DatabaseSession open(ConnectionProfile profile, Secret password) throws DatabaseException {
        return open(profile, password, null);
    }

    /**
     * Apre la sessione, con il tunnel SSH se il profilo lo chiede. Il tunnel
     * si apre qui e si chiude con la sessione.
     *
     * @param sshSecret password SSH o passphrase della chiave privata, {@code null} se non serve
     */
    public DatabaseSession open(ConnectionProfile profile, Secret password, Secret sshSecret)
            throws DatabaseException {
        return open(profile, password, sshSecret, new ConnectAttempt());
    }

    /**
     * Apre la sessione, con il tunnel SSH se il profilo lo chiede, entro il
     * tempo d'apertura del profilo. Se {@code attempt} si annulla, ciò che si
     * è aperto si chiude e il metodo finisce subito con
     * {@link ConnectCancelledException}.
     *
     * @param sshSecret password SSH o passphrase della chiave privata, {@code null} se non serve
     * @param attempt l'apertura, da annullare da un altro thread
     */
    public DatabaseSession open(ConnectionProfile profile, Secret password, Secret sshSecret,
            ConnectAttempt attempt) throws DatabaseException {
        return openRoute(profile, password, RouteSecrets.ofSsh(sshSecret), attempt);
    }

    /**
     * Apre la sessione con la strada di rete del profilo (proxy, jump host,
     * tunnel SSH), entro il tempo d'apertura del profilo. Prima esegue il
     * comando «prima della connessione» del profilo e legge la password dal
     * suo comando, se li ha e se sono approvati ({@link #setCommandGate});
     * il comando «dopo la disconnessione» si esegue alla chiusura della
     * sessione, o subito se l'apertura fallisce dopo il primo comando.
     *
     * @param password la password; ignorata se il profilo ha un comando della password
     * @param secrets i segreti della strada; restano di chi chiama, che li chiude
     * @param attempt l'apertura, da annullare da un altro thread
     * @throws PasswordExpiredException se il server dice che la password è scaduta
     */
    public DatabaseSession openRoute(ConnectionProfile profile, Secret password, RouteSecrets secrets,
            ConnectAttempt attempt) throws DatabaseException {
        DatabasePlugin plugin = plugin(profile);
        var unavailable = plugin.unavailableHere();
        if (unavailable.isPresent()) {
            throw plugin.unavailableReason().<DatabaseException>map(ExplainedDatabaseException::new)
                    .orElseGet(() -> new DatabaseException(unavailable.get()));
        }
        Driver driver = drivers.driver(plugin.driverSource(profile));
        boolean before = beforeConnect(profile);
        char[] pw;
        try {
            pw = password(profile, password, attempt::isCancelled);
        } catch (DatabaseException | RuntimeException e) {
            if (before) {
                afterDisconnect(profile);
            }
            throw e;
        }
        NetworkRoute route = route(profile, plugin, secrets);
        Opener raw = () -> open(profile, driver, plugin, route, pw, Map.of());
        AtomicInteger isolation = new AtomicInteger(Connection.TRANSACTION_NONE);
        // Il livello del driver si legge solo se il profilo lo cambia: altrove basta quello della sessione aperta.
        Opener rawMain = profile.options().isolation() == IsolationLevel.DEFAULT ? raw : () -> {
            Connection c = raw.open();
            isolation.set(isolationOf(c));
            return c;
        };
        Opener prepared = later(profile, plugin, route, rawMain, true);
        Connection main;
        try {
            main = expired(plugin, () -> bounded(profile, route, attempt, true,
                    run -> decorate(profile, prepare(rawMain.open(), profile, plugin, true, run), true)));
        } catch (DatabaseException | RuntimeException e) {
            route.close();
            Arrays.fill(pw, '\0');
            if (before) {
                afterDisconnect(profile);
            }
            if (e instanceof DatabaseException refused) {
                throw denied(profile, refused);
            }
            throw e;
        }
        Opener metadata = later(profile, plugin, route, raw, false);
        Map<String, String> catalogProps = plugin.catalogConnectionProperties();
        Opener catalog = catalogProps.isEmpty() ? metadata
                : later(profile, plugin, route, () -> open(profile, driver, plugin, route, pw, catalogProps), false);
        DatabaseSession session = new DatabaseSession(profile, plugin, main, prepared, metadata, catalog, () -> {
            route.close();
            Arrays.fill(pw, '\0');
            afterDisconnect(profile);
        }, isolation::get);
        if (plugin.listsDatabases()) {
            // Dove il database non si cambia restando connessi (certi servizi gestiti) se ne apre una per database.
            session.otherDatabases(database -> later(profile, plugin, route,
                    () -> onDatabase(open(profile.withDatabase(database), driver, plugin, route, pw,
                            Map.of("databaseName", database), database), database), true));
        }
        return session;
    }

    /** La connessione, se è davvero sul database chiesto: un URL scritto a mano può portare altrove. */
    private static Connection onDatabase(Connection connection, String database) throws DatabaseException {
        try {
            if (database.equalsIgnoreCase(connection.getCatalog())) {
                return connection;
            }
            connection.close();
        } catch (SQLException e) {
            throw new DatabaseException(e.getMessage(), e);
        }
        throw new DatabaseException(database);
    }

    /** Il livello di isolamento della connessione; {@code TRANSACTION_NONE} se il driver non lo dice. */
    static int isolationOf(Connection connection) {
        try {
            return connection.getTransactionIsolation();
        } catch (SQLException e) {
            LOG.debug("Livello di isolamento non letto: {}", e.getMessage());
            return Connection.TRANSACTION_NONE;
        }
    }

    /**
     * Chi può avvolgere le connessioni appena aperte, per esempio la traccia
     * JDBC ({@link deer.client.engine.trace.JdbcTrace}).
     */
    @FunctionalInterface
    public interface ConnectionDecorator {
        /**
         * @param profile il profilo della connessione
         * @param connection la connessione già preparata
         * @param main vero per la connessione dell'editor, falso per quella dei metadati
         * @return la connessione da usare, anche la stessa
         */
        Connection decorate(ConnectionProfile profile, Connection connection, boolean main);
    }

    private volatile ConnectionDecorator decorator;

    /** Avvolge le connessioni aperte da qui in poi; {@code null} per smettere. */
    public void setConnectionDecorator(ConnectionDecorator decorator) {
        this.decorator = decorator;
    }

    private Connection decorate(ConnectionProfile profile, Connection connection, boolean main) {
        ConnectionDecorator d = decorator;
        Connection decorated = d == null ? connection : d.decorate(profile, connection, main);
        if (main) {
            // La connessione dell'editor non riceve istruzioni con la simulazione accesa.
            decorated = SimulationBarrier.wrap(decorated, profile.id());
        }
        // La guardia del thread JavaFX sta fuori da tutto: vede ogni chiamata, anche quelle della traccia.
        return deer.client.core.perf.FxThreadGuard.wrap(decorated);
    }

    /** Un passo d'apertura che può dire che la password è scaduta. */
    @FunctionalInterface
    private interface Step<T> {
        T run() throws DatabaseException;
    }

    /** Riconosce, con il plugin, l'errore della password scaduta. */
    private static <T> T expired(DatabasePlugin plugin, Step<T> step) throws DatabaseException {
        try {
            return step.run();
        } catch (ConnectCancelledException | PasswordExpiredException e) {
            throw e;
        } catch (DatabaseException e) {
            if (plugin.passwordExpired(e.sqlState(), e.vendorCode(), e.getMessage())) {
                throw new PasswordExpiredException(e, plugin.canChangeExpiredPassword());
            }
            throw e;
        }
    }

    /**
     * Esegue il comando «prima della connessione», se il profilo ne ha uno.
     *
     * @return vero se lo ha eseguito
     */
    private boolean beforeConnect(ConnectionProfile profile) throws DatabaseException {
        ConnectionCommand c = profile.options().hooks().beforeConnect();
        if (!c.present()) {
            return false;
        }
        requireApproved(ConnectionCommand.Kind.BEFORE_CONNECT, profile, c);
        ShellCommands.run(c, profile, Explanation.of(EngineProblem.HOOK_BEFORE));
        return true;
    }

    /** Esegue il comando «dopo la disconnessione», se c'è ed è approvato; un errore va solo nel log. */
    private void afterDisconnect(ConnectionProfile profile) {
        ConnectionCommand c = profile.options().hooks().afterDisconnect();
        if (!c.present()) {
            return;
        }
        try {
            requireApproved(ConnectionCommand.Kind.AFTER_DISCONNECT, profile, c);
            ShellCommands.run(c, profile, Explanation.of(EngineProblem.HOOK_AFTER));
        } catch (DatabaseException e) {
            LOG.warn("Comando dopo la disconnessione di {}: {}", profile.name(), e.getMessage());
        }
    }

    private java.util.function.Function<ConnectionProfile, Optional<Secret>> walletPasswords = p -> Optional.empty();

    /** Da dove prendere la password del wallet di un profilo; si chiede a ogni apertura, fuori dall'interfaccia. */
    public void setWalletPasswords(java.util.function.Function<ConnectionProfile, Optional<Secret>> passwords) {
        this.walletPasswords = passwords;
    }

    private Map<String, String> withWallet(ConnectionProfile profile, DatabasePlugin plugin,
            Map<String, String> extra) {
        if (!plugin.usesWalletPassword(profile)) {
            return extra;
        }
        Secret secret = walletPasswords.apply(profile).orElse(null);
        if (secret == null) {
            return extra;
        }
        char[] chars = secret.chars();
        try (secret) {
            Map<String, String> all = new java.util.HashMap<>(plugin.walletProperties(chars));
            all.putAll(extra);
            return all;
        } finally {
            Arrays.fill(chars, '\0');
        }
    }

    /** Proprietà che valgono solo finché l'applicazione è aperta, per connessione: possono avere segreti. */
    private final Map<String, Map<String, String>> sessionProperties =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Aggiunge, o con {@code null} toglie, le proprietà delle prossime aperture di una connessione. */
    public void sessionProperties(String profileId, Map<String, String> properties) {
        if (properties == null) {
            sessionProperties.remove(profileId);
        } else {
            sessionProperties.put(profileId, Map.copyOf(properties));
        }
    }

    /** Una connessione dopo la prima: con l'accesso aziendale il gettone si rinnova qui, senza chiedere nulla. */
    private Connection open(ConnectionProfile profile, Driver driver, DatabasePlugin plugin, NetworkRoute route,
            char[] pw, Map<String, String> extra) throws DatabaseException {
        return open(profile, driver, plugin, route, pw, extra, null);
    }

    private Connection open(ConnectionProfile profile, Driver driver, DatabasePlugin plugin, NetworkRoute route,
            char[] pw, Map<String, String> extra, String database) throws DatabaseException {
        Map<String, String> session = sessionProperties.get(profile.id());
        if (session != null) {
            Map<String, String> all = new java.util.HashMap<>(session);
            all.putAll(extra);
            extra = all;
        }
        extra = withWallet(profile, plugin, extra);
        if (!profile.options().signIn().token()) {
            return connect(driver, plugin, route, pw, extra, database);
        }
        char[] now = tokens(profile).token(profile, false, () -> false);
        try {
            return connect(driver, plugin, route, now, extra, database);
        } finally {
            Arrays.fill(now, '\0');
        }
    }

    /** La password: il gettone, o quella del comando, o altrimenti quella data. */
    private char[] password(ConnectionProfile profile, Secret given,
            java.util.function.BooleanSupplier cancelled) throws DatabaseException {
        if (profile.options().signIn().token()) {
            return tokens(profile).token(profile, true, cancelled);
        }
        ConnectionCommand c = profile.options().hooks().credentialCommand();
        if (!c.present()) {
            return given == null ? new char[0] : given.chars();
        }
        requireApproved(ConnectionCommand.Kind.PASSWORD, profile, c);
        return ShellCommands.readSecret(c, profile);
    }

    private void requireApproved(ConnectionCommand.Kind kind, ConnectionProfile profile, ConnectionCommand c)
            throws DatabaseException {
        CommandGate gate = commandGate;
        if (gate == null || !gate.approved(kind, profile, c.command())) {
            throw new ExplainedDatabaseException(Explanation.of(EngineProblem.COMMAND_NOT_APPROVED, profile.name()));
        }
    }

    /**
     * La strada di rete di un profilo, per chi deve raggiungere il server
     * fuori da JDBC (per esempio gli strumenti di backup): da chiudere dopo l'uso.
     *
     * @param sshSecret password SSH o passphrase della chiave privata, {@code null} se non serve
     */
    public NetworkRoute route(ConnectionProfile profile, Secret sshSecret) throws DatabaseException {
        return route(profile, plugin(profile), RouteSecrets.ofSsh(sshSecret));
    }

    /**
     * La strada di rete di un profilo con tutti i suoi segreti (jump host,
     * proxy): da chiudere dopo l'uso.
     *
     * @param secrets i segreti; restano di chi chiama
     */
    public NetworkRoute route(ConnectionProfile profile, RouteSecrets secrets) throws DatabaseException {
        return route(profile, plugin(profile), secrets);
    }

    private NetworkRoute route(ConnectionProfile profile, DatabasePlugin plugin, RouteSecrets secrets) {
        return new NetworkRoute(profile, plugin, secrets, knownHosts, sshAgent, connectTimeout(profile),
                hostKeyPrompt);
    }

    /**
     * Le impostazioni d'avvio, a ogni apertura (anche dopo una
     * riconnessione): auto-commit (per la connessione principale), sola
     * lettura, isolamento, catalogo e schema predefiniti, query d'avvio. Se
     * una fallisce la connessione si chiude e l'errore dice quale.
     *
     * <p>Le query d'avvio che cambiano righe, anche dopo dei SET, stanno in una
     * transazione, dove il motore lo permette: si conferma solo se chi aspetta
     * non ha rinunciato ({@link StartupRun#transactionFrom}). Se il server non
     * ne ammette una in una transazione si annulla e si ripetono fuori.
     */
    private static Connection prepare(Connection connection, ConnectionProfile profile, DatabasePlugin plugin,
            boolean main, StartupRun run) throws DatabaseException {
        ConnectionOptions o = profile.options();
        boolean profileAutoCommit = o.smartCommit() || profile.autoCommit();
        Explanation step = null;
        boolean secret = false;
        try {
            if (main) {
                step = Explanation.of(EngineProblem.STEP_AUTO_COMMIT);
                connection.setAutoCommit(profileAutoCommit);
                if (profile.readOnly()) {
                    readOnlyHint(connection);
                }
            }
            if (o.isolation() != IsolationLevel.DEFAULT) {
                step = Explanation.of(EngineProblem.STEP_ISOLATION, o.isolation());
                connection.setTransactionIsolation(o.isolation().jdbcLevel());
            }
            if (!o.defaultCatalog().isEmpty()) {
                step = Explanation.of(EngineProblem.STEP_CATALOG, o.defaultCatalog());
                connection.setCatalog(o.defaultCatalog());
            }
            if (!o.defaultSchema().isEmpty()) {
                step = Explanation.of(EngineProblem.STEP_SCHEMA, o.defaultSchema());
                connection.setSchema(o.defaultSchema());
            }
            List<String> queries = o.bootstrapQueries();
            // In sola lettura resta com'è: una transazione può cambiare ciò che il driver rifiuta.
            int from = !profile.readOnly() && plugin.startupDmlInTransaction()
                    ? StartupRun.transactionFrom(queries) : -1;
            boolean certain = plugin.startupRollbackIsCertain();
            boolean opened = false;
            run.atomic(from >= 0 && certain);
            for (int i = 0; i < queries.size(); i++) {
                String sql = queries.get(i);
                if (i == from && connection.getAutoCommit()) {
                    step = Explanation.of(EngineProblem.STEP_AUTO_COMMIT);
                    connection.setAutoCommit(false);
                    opened = true;
                }
                boolean hidden = TraceMasking.carriesSecret(sql);
                secret |= hidden;
                step = hidden ? Explanation.of(EngineProblem.STEP_SECRET_QUERY, i + 1)
                        : Explanation.of(EngineProblem.STEP_QUERY, sql);
                try (Statement st = connection.createStatement()) {
                    run.begin(st, sql);
                    try {
                        if (st.execute(plugin.serverText(sql))) {
                            st.getResultSet().close();
                        }
                    } finally {
                        run.end();
                    }
                } catch (SQLException e) {
                    if (!opened || !certain || !plugin.startupRefusedInTransaction(e)) {
                        throw e;
                    }
                    connection.rollback();
                    connection.setAutoCommit(true);
                    opened = false;
                    run.restartWithoutTransaction();
                    LOG.info("Query d'avvio di {}: il server non le ammette in una transazione, si ripetono fuori",
                            profile.name());
                    i = from - 1;
                    from = -1;
                    continue;
                }
                UsedDatabase.follow(plugin, connection, sql);
            }
            boolean autoCommit = connection.getAutoCommit();
            if (!autoCommit) {
                // Le query d'avvio non lasciano una transazione aperta a nome dell'utente.
                run.commit();
                connection.commit();
            }
            // Una query d'avvio può aver cambiato la modalità che la sessione mostra dal profilo.
            boolean sessionAutoCommit = main && !queries.isEmpty() ? profileAutoCommit : autoCommit || opened;
            if (sessionAutoCommit != autoCommit) {
                step = Explanation.of(EngineProblem.STEP_AUTO_COMMIT);
                connection.setAutoCommit(sessionAutoCommit);
            }
            return connection;
        } catch (SQLException | RuntimeException e) {
            try {
                // Prima di chiudere: alcuni driver (Oracle) confermano alla chiusura.
                if (!connection.getAutoCommit()) {
                    connection.rollback();
                }
            } catch (SQLException | RuntimeException ignored) {
                // Senza conferma il server annulla quando la connessione si chiude.
            }
            try {
                connection.close();
            } catch (SQLException ignored) {
                // La connessione è già inutilizzabile.
            }
            // Con una password in una query d'avvio il testo del server può ripeterla, anche dopo un commit
            // fallito: restano SQLState e codice, senza la causa, che finirebbe in un log.
            if (secret) {
                String state = e instanceof SQLException s && s.getSQLState() != null ? s.getSQLState() : null;
                int code = e instanceof SQLException s ? s.getErrorCode() : 0;
                throw new ExplainedDatabaseException(warned(Explanation.of(EngineProblem.STARTUP_FAILED, step,
                        Explanation.of(EngineProblem.SERVER_TEXT_HIDDEN, state == null ? "-" : state, code)),
                        run.uncertainAfter(e)), state, code, null);
            }
            Explanation failed = Explanation.of(EngineProblem.STARTUP_FAILED, step, Explanation.detail(e));
            if (run.uncertainAfter(e)) {
                throw new ExplainedDatabaseException(warned(failed, true), e instanceof SQLException s
                        ? s.getSQLState() : null, e instanceof SQLException s ? s.getErrorCode() : 0, e);
            }
            throw new ExplainedDatabaseException(failed, e);
        }
    }

    /**
     * Chiede al driver la sola lettura. Non tutti la accettano dopo
     * l'apertura: la garanzia vera è il controllo delle istruzioni in
     * {@link DatabaseSession}, e il plugin può chiederla già all'apertura.
     */
    static void readOnlyHint(Connection connection) {
        try {
            connection.setReadOnly(true);
        } catch (SQLException e) {
            // Il driver non lo permette a connessione aperta.
        }
    }

    /** Prova la connessione e restituisce prodotto e versione del server. */
    public String test(ConnectionProfile profile, Secret password) throws DatabaseException {
        return test(profile, password, null);
    }

    /**
     * Prova la connessione, con tunnel, proxy e impostazioni d'avvio, e
     * restituisce prodotto e versione del server. Il tunnel si chiude subito dopo.
     *
     * @param sshSecret password SSH o passphrase della chiave privata, {@code null} se non serve
     */
    public String test(ConnectionProfile profile, Secret password, Secret sshSecret) throws DatabaseException {
        return test(profile, password, sshSecret, new ConnectAttempt());
    }

    /**
     * Prova la connessione come {@link #test(ConnectionProfile, Secret, Secret)}, entro il tempo
     * d'apertura del profilo e con la possibilità di annullare.
     *
     * @param attempt l'apertura, da annullare da un altro thread
     */
    public String test(ConnectionProfile profile, Secret password, Secret sshSecret, ConnectAttempt attempt)
            throws DatabaseException {
        return testRoute(profile, password, RouteSecrets.ofSsh(sshSecret), attempt);
    }

    /**
     * Prova la connessione con tutta la strada di rete e i comandi del
     * profilo, come {@link #openRoute(ConnectionProfile, Secret, RouteSecrets, ConnectAttempt)}, e chiude tutto
     * subito dopo (eseguendo il comando «dopo la disconnessione»).
     */
    public String testRoute(ConnectionProfile profile, Secret password, RouteSecrets secrets, ConnectAttempt attempt)
            throws DatabaseException {
        DatabasePlugin plugin = plugin(profile);
        Driver driver = drivers.driver(plugin.driverSource(profile));
        boolean needsCleanup = beforeConnect(profile);
        char[] pw = new char[0];
        try {
            pw = password(profile, password, attempt::isCancelled);
            char[] use = pw;
            try (NetworkRoute route = route(profile, plugin, secrets);
                    Connection c = expired(plugin, () -> bounded(profile, route, attempt, true,
                            run -> prepare(connect(driver, plugin, route, use, Map.of()), profile, plugin, true,
                                    run)))) {
                needsCleanup = true;
                ConnectionCounter.opened(profile.id(), ConnectionCounter.Role.OTHER);
                return plugin.serverVersion(c);
            } catch (SQLException e) {
                throw refusal(plugin, e);
            } catch (DatabaseException e) {
                throw denied(profile, e);
            }
        } finally {
            Arrays.fill(pw, '\0');
            if (needsCleanup) {
                afterDisconnect(profile);
            }
        }
    }

    /**
     * Cambia una password scaduta con il meccanismo del plugin: apre una
     * connessione con le proprietà di {@link DatabasePlugin#changePasswordProperties} e, se il
     * plugin ne ha una, esegue {@link DatabasePlugin#changePasswordSql}; poi
     * la chiude. L'istruzione contiene la password e non si scrive mai nei log.
     *
     * @param oldPassword la password scaduta
     * @param newPassword la password nuova
     * @param secrets i segreti della strada; restano di chi chiama
     * @throws DatabaseException se il plugin non sa cambiarla o il server rifiuta
     */
    public void changeExpiredPassword(ConnectionProfile profile, Secret oldPassword, Secret newPassword,
            RouteSecrets secrets) throws DatabaseException {
        ReadOnlyModeException.check("password", "il cambio della password");
        DatabasePlugin plugin = plugin(profile);
        if (!plugin.canChangeExpiredPassword()) {
            throw new ExplainedDatabaseException(Explanation.of(EngineProblem.CANNOT_CHANGE_PASSWORD,
                    plugin.displayName()));
        }
        Driver driver = drivers.driver(plugin.driverSource(profile));
        char[] pw = oldPassword == null ? new char[0] : oldPassword.chars();
        char[] next = newPassword.chars();
        Map<String, String> extra = plugin.changePasswordProperties(next);
        try (NetworkRoute route = route(profile, plugin, secrets);
                Connection c = bounded(profile, route, new ConnectAttempt(), true,
                        run -> connect(driver, plugin, route, pw, extra))) {
            ConnectionCounter.opened(profile.id(), ConnectionCounter.Role.OTHER);
            var sql = plugin.changePasswordSql(profile.user(), next);
            if (sql.isPresent()) {
                try (Statement st = c.createStatement()) {
                    st.execute(sql.get());
                }
            }
            LOG.info("Password di {} cambiata", profile.name());
        } catch (SQLException e) {
            throw DatabaseException.of(e);
        } finally {
            Arrays.fill(pw, '\0');
            Arrays.fill(next, '\0');
        }
    }

    /** Una connessione fuori dalle sessioni, da chiudere dopo l'uso. */
    public record Bare(Connection connection, NetworkRoute route) implements AutoCloseable {
        @Override
        public void close() throws SQLException {
            try {
                connection.close();
            } finally {
                route.close();
            }
        }
    }

    /**
     * Apre una connessione senza preparazione né letture: l'unica che un'istanza spenta accetta.
     *
     * @param extra proprietà del driver in più
     */
    public Bare openBare(ConnectionProfile profile, Secret password, Map<String, String> extra)
            throws DatabaseException {
        DatabasePlugin plugin = plugin(profile);
        Driver driver = drivers.driver(plugin.driverSource(profile));
        NetworkRoute route = route(profile, plugin, RouteSecrets.ofSsh(null));
        try {
            ConnectionProfile target = route.effectiveProfile();
            Properties props = new Properties();
            props.putAll(plugin.sslProperties(target.options().ssl()));
            props.putAll(route.driverProxyProperties());
            props.putAll(plugin.connectionProperties(target, password.chars()));
            props.putAll(extra);
            Connection connection = driver.connect(plugin.jdbcUrl(target), props);
            if (connection == null) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.URL_REFUSED, plugin.displayName()));
            }
            return new Bare(connection, route);
        } catch (SQLException e) {
            route.close();
            throw refusal(plugin, e);
        } catch (DatabaseException | RuntimeException e) {
            route.close();
            throw e;
        }
    }

    private static Connection connect(Driver driver, DatabasePlugin plugin, NetworkRoute route, char[] pw,
            Map<String, String> extra) throws DatabaseException {
        return connect(driver, plugin, route, pw, extra, null);
    }

    private static Connection connect(Driver driver, DatabasePlugin plugin, NetworkRoute route, char[] pw,
            Map<String, String> extra, String database) throws DatabaseException {
        ConnectionProfile target = database == null ? route.effectiveProfile()
                : route.effectiveProfile().withDatabase(database);
        String url;
        try {
            url = plugin.jdbcUrl(target);
        } catch (IllegalArgumentException e) {
            throw new DatabaseException(e.getMessage(), e);
        }
        Properties props = new Properties();
        long seconds = Math.max(1, route.timeout().toSeconds());
        props.putAll(plugin.connectTimeoutProperties((int) Math.min(Integer.MAX_VALUE, seconds)));
        props.putAll(plugin.sslProperties(target.options().ssl()));
        props.putAll(route.driverProxyProperties());
        // Le proprietà consigliate per leggere a blocchi: quelle del profilo, messe dopo, vincono.
        props.putAll(plugin.fetchStrategy().driverProperties());
        props.putAll(plugin.connectionProperties(target, pw));
        if (target.options().signIn().token()) {
            plugin.applyToken(props, new String(pw));
        }
        props.putAll(extra);
        try {
            Connection connection = driver.connect(url, props);
            if (connection == null) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.URL_REFUSED, plugin.displayName()));
            }
            try {
                plugin.onConnect(connection, target);
                return connection;
            } catch (SQLException | RuntimeException | LinkageError e) {
                closeQuietly(connection);
                throw e;
            }
        } catch (SQLException | LinkageError e) {
            Optional<String> blocked = blockedLibrary(e);
            if (blocked.isPresent()) {
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.NATIVE_LIBRARY,
                        plugin.displayName(), blocked.get()), e);
            }
            if (e instanceof SQLException refused) {
                throw refusal(plugin, refused);
            }
            throw new DatabaseException(String.valueOf(e), e);
        } finally {
            props.remove("password");
            props.remove("accessToken");
            props.remove("token");
            props.remove("access_token");
            props.remove("oracle.jdbc.accessToken");
            extra.keySet().forEach(props::remove);
        }
    }

    /**
     * La causa, se il driver non apre perché la sua libreria nativa non si
     * carica: manca per questo sistema, o il sistema l'ha bloccata.
     * SQLite usa le stesse parole per i due casi, con una {@code SQLException}
     * la prima volta e con un {@code UnsatisfiedLinkError} le altre; una classe
     * che la carica quando nasce, con un errore che lo nomina. Una classe che
     * manca è un altro guasto.
     */
    private static Optional<String> blockedLibrary(Throwable error) {
        int depth = 0;
        for (Throwable t = error; t != null && depth < 20; t = t.getCause(), depth++) {
            String message = String.valueOf(t.getMessage());
            if (t instanceof UnsatisfiedLinkError || message.contains("UnsatisfiedLinkError")
                    || message.toLowerCase(Locale.ROOT).contains("native library")) {
                return Optional.of(message);
            }
        }
        return Optional.empty();
    }

    /** L'errore, con l'avviso di controllare il database se l'esito di una scrittura non si sa. */
    private static Explanation warned(Explanation error, boolean uncertain) {
        return uncertain ? Explanation.of(EngineProblem.STARTUP_UNCERTAIN, error) : error;
    }

    /** L'avviso di {@link #warned} in un errore di apertura, se c'è. */
    static Optional<Explanation> startupUncertain(Throwable error) {
        for (Throwable t = error; t != null && t.getCause() != t; t = t.getCause()) {
            if (t instanceof Explained e && e.explanation().code() == EngineProblem.STARTUP_UNCERTAIN) {
                return Optional.of(e.explanation());
            }
        }
        return Optional.empty();
    }

    /**
     * Le aperture successive alla prima: riconnessione, metadati, cataloghi.
     * Con query d'avvio hanno lo stesso tempo d'apertura e lo stesso
     * annullamento della prima; il percorso di rete resta, è della sessione.
     */
    private Opener later(ConnectionProfile profile, DatabasePlugin plugin, NetworkRoute route, Opener raw,
            boolean main) {
        Startup open = run -> decorate(profile, prepare(raw.open(), profile, plugin, main, run), main);
        return profile.options().bootstrapQueries().isEmpty() ? () -> open.open(new StartupRun())
                : () -> bounded(profile, route, new ConnectAttempt(), false, open);
    }

    /** Un'apertura con le sue query d'avvio. */
    @FunctionalInterface
    private interface Startup {
        Connection open(StartupRun run) throws DatabaseException;
    }

    /**
     * Apre la connessione su un thread virtuale e la aspetta al massimo per il
     * tempo d'apertura. Allo scadere, o se {@code attempt} si annulla, prima si
     * annulla la query d'avvio in corso ({@link StartupRun#abort}), poi il
     * thread si interrompe (le socket di un thread virtuale si chiudono) e, con
     * {@code closeRoute}, si chiude la strada di rete; una connessione arrivata
     * dopo si chiude da sé.
     */
    private Connection bounded(ConnectionProfile profile, NetworkRoute route, ConnectAttempt attempt,
            boolean closeRoute, Startup opener) throws DatabaseException {
        Duration timeout = route.timeout();
        StartupRun run = new StartupRun();
        attempt.startup(run);
        CompletableFuture<Connection> work = new CompletableFuture<>();
        Thread worker = Thread.ofVirtual().name("apertura-" + profile.name()).unstarted(() -> {
            try {
                Connection c = opener.open(run);
                if (!work.complete(c)) {
                    closeQuietly(c);
                }
            } catch (DatabaseException | RuntimeException | Error e) {
                // Anche un Error: se no chi aspetta lo scopre solo allo scadere, come un server muto.
                work.completeExceptionally(e);
            }
        });
        Runnable abort = () -> {
            run.abort(worker);
            worker.interrupt();
            if (closeRoute) {
                // Chiudere la strada può aspettare che il tunnel finisca di aprirsi: non qui.
                Thread.ofVirtual().name("chiusura-" + profile.name()).start(route::close);
            }
        };
        // Si chiama anche dall'interfaccia: sveglia solo chi aspetta, che poi ferma l'apertura.
        attempt.onCancel(() -> {
            run.stop();
            work.completeExceptionally(new ConnectCancelledException("Apertura di " + profile.name() + " annullata"));
        });
        worker.start();
        try {
            Connection c = work.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!attempt.finish()) {
                closeQuietly(c);
                abort.run();
                throw cancelled(profile, "annullata", run);
            }
            return c;
        } catch (TimeoutException e) {
            if (!work.completeExceptionally(e)) {
                // Arrivata proprio allo scadere: si chiude comunque.
                work.thenAccept(ConnectionFactory::closeQuietly);
            }
            abort.run();
            attempt.finish();
            throw new ExplainedDatabaseException(warned(Explanation.of(EngineProblem.OPEN_TIMEOUT,
                    timeout.toSeconds()), run.uncertain()));
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof ConnectCancelledException) {
                abort.run();
                throw cancelled(profile, "annullata", run);
            }
            attempt.finish();
            if (cause instanceof DatabaseException d) {
                throw d;
            }
            if (cause instanceof RuntimeException r) {
                throw r;
            }
            throw new DatabaseException(String.valueOf(cause), cause);
        } catch (InterruptedException e) {
            attempt.cancel();
            abort.run();
            Thread.currentThread().interrupt();
            throw cancelled(profile, "interrotta", run);
        }
    }

    private static ConnectCancelledException cancelled(ConnectionProfile profile, String how, StartupRun run) {
        return new ConnectCancelledException("Apertura di " + profile.name() + " " + how,
                run.uncertain() ? Explanation.of(EngineProblem.STARTUP_CANCELLED_UNCERTAIN) : null);
    }

    private static void closeQuietly(Connection c) {
        try {
            c.close();
        } catch (SQLException | RuntimeException ignored) {
            // La connessione non serve più.
        }
    }

    private static DatabaseException refusal(DatabasePlugin plugin, SQLException e) {
        return plugin.connectionAdvice(e)
                .<DatabaseException>map(why -> new ExplainedDatabaseException(why, e.getSQLState(),
                        e.getErrorCode(), e))
                .orElseGet(() -> DatabaseException.of(e));
    }
}
