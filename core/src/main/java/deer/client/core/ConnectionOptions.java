package deer.client.core;

import java.util.List;

/**
 * Le impostazioni avanzate di un profilo: rete (SSH, proxy, SSL), avvio,
 * keep-alive, transazioni e driver personalizzato. Ogni campo è facoltativo
 * nel file {@code connections.json}: un profilo scritto prima che esistessero
 * li riceve con i valori di {@link #DEFAULTS}.
 *
 * @param ssh tunnel SSH
 * @param proxy proxy SOCKS
 * @param ssl impostazioni SSL
 * @param bootstrapQueries istruzioni eseguite a ogni apertura della connessione, in ordine
 * @param defaultCatalog catalogo da impostare all'apertura, vuoto per nessuno
 * @param defaultSchema schema da impostare all'apertura, vuoto per nessuno
 * @param keepAliveSeconds ogni quanti secondi tenere viva la connessione; zero per mai
 * @param autoReconnect vero per riaprire da sé una connessione caduta prima di eseguire
 * @param isolation livello di isolamento
 * @param smartCommit modalità smart: auto-commit finché non si esegue una modifica, poi
 *     manuale fino al commit o al rollback
 * @param driverJars file JAR del driver personalizzato
 * @param driverClass classe del driver personalizzato
 * @param connectTimeoutSeconds quanti secondi aspettare l'apertura della connessione (tunnel,
 *     proxy e driver); zero per il valore predefinito delle preferenze
 * @param editorConnection se ogni editor SQL apre una connessione sua, con la sua transazione
 * @param hooks comandi della shell prima e dopo la connessione, e quello che dà la password
 * @param networkProfile id del profilo di rete condiviso ({@link NetworkProfile}) che sostituisce SSH e
 *     proxy di queste opzioni; vuoto per usare i loro
 * @param statementTimeoutSeconds la durata massima di un'istruzione in secondi; zero per il valore
 *     dell'ambiente, {@link #NO_STATEMENT_TIMEOUT} per nessun limite
 * @param signIn come si accede: password o gettone
 */
public record ConnectionOptions(
        SshSettings ssh,
        ProxySettings proxy,
        SslSettings ssl,
        List<String> bootstrapQueries,
        String defaultCatalog,
        String defaultSchema,
        int keepAliveSeconds,
        boolean autoReconnect,
        IsolationLevel isolation,
        boolean smartCommit,
        List<String> driverJars,
        String driverClass,
        int connectTimeoutSeconds,
        EditorConnection editorConnection,
        ConnectionHooks hooks,
        String networkProfile,
        int statementTimeoutSeconds,
        SignIn signIn) {

    /** Il tempo d'apertura massimo che si può chiedere, in secondi. */
    public static final int MAX_CONNECT_TIMEOUT_SECONDS = 3600;

    /** La durata massima di un'istruzione che si può chiedere, in secondi: un giorno. */
    public static final int MAX_STATEMENT_TIMEOUT_SECONDS = 86_400;

    /** {@link #statementTimeoutSeconds()} per non avere limite, neanche quello dell'ambiente. */
    public static final int NO_STATEMENT_TIMEOUT = -1;

    /**
     * Come gli editor SQL usano la connessione del profilo.
     */
    public enum EditorConnection {
        /** Come dicono le preferenze. */
        DEFAULT,
        /** Una connessione per profilo, condivisa dagli editor: una sola transazione. */
        SHARED,
        /** Una connessione per editor, con la sua transazione, chiusa con l'editor. */
        PER_EDITOR
    }

    /** Nessuna impostazione avanzata. */
    public static final ConnectionOptions DEFAULTS = new ConnectionOptions(null, null, null, null, null, null, 0,
            false, null, false, null, null, 0, null, null, null, 0, null);

    /**
     * Le opzioni senza tempo d'apertura né scelta della connessione degli
     * editor, che prendono i valori predefiniti.
     *
     * @param ssh tunnel SSH
     * @param proxy proxy SOCKS
     * @param ssl impostazioni SSL
     * @param bootstrapQueries istruzioni d'avvio
     * @param defaultCatalog catalogo predefinito
     * @param defaultSchema schema predefinito
     * @param keepAliveSeconds keep-alive in secondi
     * @param autoReconnect riconnessione automatica
     * @param isolation livello di isolamento
     * @param smartCommit modalità smart
     * @param driverJars file JAR del driver personalizzato
     * @param driverClass classe del driver personalizzato
     */
    public ConnectionOptions(SshSettings ssh, ProxySettings proxy, SslSettings ssl, List<String> bootstrapQueries,
            String defaultCatalog, String defaultSchema, int keepAliveSeconds, boolean autoReconnect,
            IsolationLevel isolation, boolean smartCommit, List<String> driverJars, String driverClass) {
        this(ssh, proxy, ssl, bootstrapQueries, defaultCatalog, defaultSchema, keepAliveSeconds, autoReconnect,
                isolation, smartCommit, driverJars, driverClass, 0, null, null, null, 0, null);
    }

    /**
     * Le opzioni senza comandi né profilo di rete: la forma usata prima che
     * esistessero.
     *
     * @param ssh tunnel SSH
     * @param proxy proxy
     * @param ssl impostazioni SSL
     * @param bootstrapQueries istruzioni d'avvio
     * @param defaultCatalog catalogo predefinito
     * @param defaultSchema schema predefinito
     * @param keepAliveSeconds keep-alive in secondi
     * @param autoReconnect riconnessione automatica
     * @param isolation livello di isolamento
     * @param smartCommit modalità smart
     * @param driverJars file JAR del driver personalizzato
     * @param driverClass classe del driver personalizzato
     * @param connectTimeoutSeconds tempo d'apertura
     * @param editorConnection connessione degli editor
     */
    public ConnectionOptions(SshSettings ssh, ProxySettings proxy, SslSettings ssl, List<String> bootstrapQueries,
            String defaultCatalog, String defaultSchema, int keepAliveSeconds, boolean autoReconnect,
            IsolationLevel isolation, boolean smartCommit, List<String> driverJars, String driverClass,
            int connectTimeoutSeconds, EditorConnection editorConnection) {
        this(ssh, proxy, ssl, bootstrapQueries, defaultCatalog, defaultSchema, keepAliveSeconds, autoReconnect,
                isolation, smartCommit, driverJars, driverClass, connectTimeoutSeconds, editorConnection, null, null, 0, null);
    }

    public ConnectionOptions {
        ssh = ssh == null ? SshSettings.NONE : ssh;
        proxy = proxy == null ? ProxySettings.NONE : proxy;
        ssl = ssl == null ? SslSettings.NONE : ssl;
        bootstrapQueries = bootstrapQueries == null ? List.of()
                : bootstrapQueries.stream().map(Strings::clean).filter(s -> !s.isEmpty()).toList();
        defaultCatalog = Strings.clean(defaultCatalog);
        defaultSchema = Strings.clean(defaultSchema);
        if (keepAliveSeconds < 0) {
            throw new IllegalArgumentException("keep-alive negativo: " + keepAliveSeconds);
        }
        isolation = isolation == null ? IsolationLevel.DEFAULT : isolation;
        driverJars = driverJars == null ? List.of()
                : driverJars.stream().map(Strings::clean).filter(s -> !s.isEmpty()).toList();
        driverClass = Strings.clean(driverClass);
        if (connectTimeoutSeconds < 0 || connectTimeoutSeconds > MAX_CONNECT_TIMEOUT_SECONDS) {
            throw new IllegalArgumentException("tempo d'apertura fuori intervallo: " + connectTimeoutSeconds);
        }
        editorConnection = editorConnection == null ? EditorConnection.DEFAULT : editorConnection;
        hooks = hooks == null ? ConnectionHooks.NONE : hooks;
        networkProfile = Strings.clean(networkProfile);
        if (statementTimeoutSeconds < NO_STATEMENT_TIMEOUT
                || statementTimeoutSeconds > MAX_STATEMENT_TIMEOUT_SECONDS) {
            throw new IllegalArgumentException("durata massima fuori intervallo: " + statementTimeoutSeconds);
        }
        signIn = signIn == null ? SignIn.STANDARD : signIn;
    }

    /**
     * Copia con un altro tunnel SSH.
     *
     * @param value il tunnel
     * @return le opzioni cambiate
     */
    public ConnectionOptions withSsh(SshSettings value) {
        return new ConnectionOptions(value, proxy, ssl, bootstrapQueries, defaultCatalog, defaultSchema,
                keepAliveSeconds, autoReconnect, isolation, smartCommit, driverJars, driverClass,
                connectTimeoutSeconds, editorConnection, hooks, networkProfile, statementTimeoutSeconds, signIn);
    }

    /**
     * Copia con un altro proxy.
     *
     * @param value il proxy
     * @return le opzioni cambiate
     */
    public ConnectionOptions withProxy(ProxySettings value) {
        return new ConnectionOptions(ssh, value, ssl, bootstrapQueries, defaultCatalog, defaultSchema,
                keepAliveSeconds, autoReconnect, isolation, smartCommit, driverJars, driverClass,
                connectTimeoutSeconds, editorConnection, hooks, networkProfile, statementTimeoutSeconds, signIn);
    }

    /**
     * Copia con altre impostazioni SSL.
     *
     * @param value le impostazioni
     * @return le opzioni cambiate
     */
    public ConnectionOptions withSsl(SslSettings value) {
        return new ConnectionOptions(ssh, proxy, value, bootstrapQueries, defaultCatalog, defaultSchema,
                keepAliveSeconds, autoReconnect, isolation, smartCommit, driverJars, driverClass,
                connectTimeoutSeconds, editorConnection, hooks, networkProfile, statementTimeoutSeconds, signIn);
    }

    /**
     * Copia con un'altra modalità smart.
     *
     * @param value vero per la modalità smart
     * @return le opzioni cambiate
     */
    public ConnectionOptions withSmartCommit(boolean value) {
        return new ConnectionOptions(ssh, proxy, ssl, bootstrapQueries, defaultCatalog, defaultSchema,
                keepAliveSeconds, autoReconnect, isolation, value, driverJars, driverClass,
                connectTimeoutSeconds, editorConnection, hooks, networkProfile, statementTimeoutSeconds, signIn);
    }

    /**
     * Copia con un altro livello di isolamento.
     *
     * @param value il livello
     * @return le opzioni cambiate
     */
    public ConnectionOptions withIsolation(IsolationLevel value) {
        return new ConnectionOptions(ssh, proxy, ssl, bootstrapQueries, defaultCatalog, defaultSchema,
                keepAliveSeconds, autoReconnect, value, smartCommit, driverJars, driverClass,
                connectTimeoutSeconds, editorConnection, hooks, networkProfile, statementTimeoutSeconds, signIn);
    }

    /**
     * Copia con altre impostazioni di keep-alive e riconnessione.
     *
     * @param seconds ogni quanti secondi, zero per mai
     * @param reconnect riconnessione automatica
     * @return le opzioni cambiate
     */
    public ConnectionOptions withKeepAlive(int seconds, boolean reconnect) {
        return new ConnectionOptions(ssh, proxy, ssl, bootstrapQueries, defaultCatalog, defaultSchema, seconds,
                reconnect, isolation, smartCommit, driverJars, driverClass,
                connectTimeoutSeconds, editorConnection, hooks, networkProfile, statementTimeoutSeconds, signIn);
    }

    /**
     * Copia con altre istruzioni d'avvio, catalogo e schema predefiniti.
     *
     * @param queries istruzioni d'avvio
     * @param catalog catalogo predefinito
     * @param schema schema predefinito
     * @return le opzioni cambiate
     */
    public ConnectionOptions withStartup(List<String> queries, String catalog, String schema) {
        return new ConnectionOptions(ssh, proxy, ssl, queries, catalog, schema, keepAliveSeconds, autoReconnect,
                isolation, smartCommit, driverJars, driverClass,
                connectTimeoutSeconds, editorConnection, hooks, networkProfile, statementTimeoutSeconds, signIn);
    }

    /**
     * Copia con un altro driver personalizzato.
     *
     * @param jars i file JAR
     * @param className la classe del driver
     * @return le opzioni cambiate
     */
    public ConnectionOptions withDriver(List<String> jars, String className) {
        return new ConnectionOptions(ssh, proxy, ssl, bootstrapQueries, defaultCatalog, defaultSchema,
                keepAliveSeconds, autoReconnect, isolation, smartCommit, jars, className,
                connectTimeoutSeconds, editorConnection, hooks, networkProfile, statementTimeoutSeconds, signIn);
    }

    /**
     * Copia con un altro tempo d'apertura.
     *
     * @param seconds i secondi, zero per il valore delle preferenze
     * @return le opzioni cambiate
     */
    public ConnectionOptions withConnectTimeout(int seconds) {
        return new ConnectionOptions(ssh, proxy, ssl, bootstrapQueries, defaultCatalog, defaultSchema,
                keepAliveSeconds, autoReconnect, isolation, smartCommit, driverJars, driverClass, seconds,
                editorConnection, hooks, networkProfile, statementTimeoutSeconds, signIn);
    }

    /**
     * Copia con un altro uso della connessione da parte degli editor.
     *
     * @param value la scelta
     * @return le opzioni cambiate
     */
    public ConnectionOptions withEditorConnection(EditorConnection value) {
        return new ConnectionOptions(ssh, proxy, ssl, bootstrapQueries, defaultCatalog, defaultSchema,
                keepAliveSeconds, autoReconnect, isolation, smartCommit, driverJars, driverClass,
                connectTimeoutSeconds, value, hooks, networkProfile, statementTimeoutSeconds, signIn);
    }

    /**
     * Copia con altri comandi della shell.
     *
     * @param value i comandi
     * @return le opzioni cambiate
     */
    public ConnectionOptions withHooks(ConnectionHooks value) {
        return new ConnectionOptions(ssh, proxy, ssl, bootstrapQueries, defaultCatalog, defaultSchema,
                keepAliveSeconds, autoReconnect, isolation, smartCommit, driverJars, driverClass,
                connectTimeoutSeconds, editorConnection, value, networkProfile, statementTimeoutSeconds, signIn);
    }

    /**
     * Copia con un altro profilo di rete.
     *
     * @param id l'id del profilo di rete, vuoto per nessuno
     * @return le opzioni cambiate
     */
    public ConnectionOptions withNetworkProfile(String id) {
        return new ConnectionOptions(ssh, proxy, ssl, bootstrapQueries, defaultCatalog, defaultSchema,
                keepAliveSeconds, autoReconnect, isolation, smartCommit, driverJars, driverClass,
                connectTimeoutSeconds, editorConnection, hooks, id, statementTimeoutSeconds, signIn);
    }

    /**
     * Copia con un'altra durata massima delle istruzioni.
     *
     * @param seconds i secondi, zero per il valore dell'ambiente, {@link #NO_STATEMENT_TIMEOUT} per nessun limite
     * @return le opzioni cambiate
     */
    public ConnectionOptions withStatementTimeout(int seconds) {
        return new ConnectionOptions(ssh, proxy, ssl, bootstrapQueries, defaultCatalog, defaultSchema,
                keepAliveSeconds, autoReconnect, isolation, smartCommit, driverJars, driverClass,
                connectTimeoutSeconds, editorConnection, hooks, networkProfile, seconds, signIn);
    }

    /**
     * Copia con un altro tipo di accesso.
     *
     * @param value l'accesso
     * @return le opzioni cambiate
     */
    public ConnectionOptions withSignIn(SignIn value) {
        return new ConnectionOptions(ssh, proxy, ssl, bootstrapQueries, defaultCatalog, defaultSchema,
                keepAliveSeconds, autoReconnect, isolation, smartCommit, driverJars, driverClass,
                connectTimeoutSeconds, editorConnection, hooks, networkProfile, statementTimeoutSeconds, value);
    }
}
