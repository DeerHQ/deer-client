package deer.client.engine;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.core.SshSettings;
import deer.client.db.DatabaseException;
import deer.client.db.ExplainedDatabaseException;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketAddress;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PublicKey;
import java.time.Duration;
import java.util.Collection;
import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.config.hosts.KnownHostEntry;
import org.apache.sshd.client.future.AuthFuture;
import org.apache.sshd.client.keyverifier.AcceptAllServerKeyVerifier;
import org.apache.sshd.client.keyverifier.KnownHostsServerKeyVerifier;
import org.apache.sshd.client.keyverifier.ServerKeyVerifier;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.common.NamedResource;
import org.apache.sshd.common.config.keys.FilePasswordProvider;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.util.net.SshdSocketAddress;
import org.apache.sshd.common.util.security.SecurityUtils;
import org.apache.sshd.core.CoreModuleProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Un tunnel SSH con inoltro locale: ascolta su {@code 127.0.0.1} su una
 * porta libera e porta le connessioni al server del database attraverso il
 * server SSH. Usa Apache MINA SSHD.
 *
 * <p>La chiave del server SSH si controlla con un file {@code known_hosts}:
 * una chiave diversa da quella registrata per lo stesso server fa fallire la
 * connessione; per un server mai visto si mostra l'impronta della chiave
 * all'utente ({@link HostKeyPrompt}) e la si registra solo dopo un sì, come
 * fa {@code ssh} alla prima connessione. Senza nessuno a cui chiedere un
 * server mai visto si rifiuta.
 *
 * <p>Con {@link SshSettings.SshAuth#AGENT} le chiavi le tiene l'agente SSH
 * in esecuzione ({@link SshAgentConnector}): qui arrivano solo le chiavi
 * pubbliche e le firme.
 *
 * <p>Password e passphrase arrivano come {@code char[]} e non si scrivono da
 * nessuna parte; l'API della libreria le vuole come stringhe solo per il
 * tempo dell'autenticazione.
 */
final class SshTunnel implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(SshTunnel.class);

    private final SshClient client;
    private final ClientSession session;
    private final SshdSocketAddress local;

    private SshTunnel(SshClient client, ClientSession session, SshdSocketAddress local) {
        this.client = client;
        this.session = session;
        this.local = local;
    }

    /**
     * Apre il tunnel.
     *
     * @param ssh le impostazioni
     * @param connectHost dove aprire la connessione TCP verso il server SSH (diverso
     *     da {@code ssh.host()} quando si passa da un proxy)
     * @param connectPort la porta di quella connessione
     * @param secret password SSH o passphrase della chiave; vuota se non serve
     * @param knownHosts il file {@code known_hosts}, o {@code null} per non controllare la chiave del server
     * @param targetHost server del database, visto dal server SSH
     * @param targetPort porta del database
     * @param agent il socket o la pipe dell'agente SSH, per {@link SshSettings.SshAuth#AGENT}; {@code null} se
     *     non c'è
     * @param timeout quanto aspettare la connessione al server SSH, e poi l'autenticazione
     * @param prompt chiede all'utente se fidarsi di un server mai visto; {@code null} per rifiutarlo
     */
    static SshTunnel open(SshSettings ssh, String connectHost, int connectPort, char[] secret, Path knownHosts,
            String targetHost, int targetPort, String agent, Duration timeout, HostKeyPrompt prompt)
            throws DatabaseException {
        if (ssh.host().isEmpty() || ssh.user().isEmpty()) {
            throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.TUNNEL_INCOMPLETE));
        }
        if (ssh.auth() == SshSettings.SshAuth.AGENT && (agent == null || agent.isBlank())) {
            throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.NO_AGENT));
        }
        SshClient client = SshClient.setUpDefaultClient();
        if (ssh.auth() == SshSettings.SshAuth.AGENT) {
            client.setAgentFactory(new SshAgentConnector(agent));
        }
        CoreModuleProperties.HEARTBEAT_INTERVAL.set(client, Duration.ofSeconds(30));
        CoreModuleProperties.IDLE_TIMEOUT.set(client, Duration.ZERO);
        UnknownHost unknown = new UnknownHost(ssh, prompt);
        client.setServerKeyVerifier(verifier(knownHosts, ssh, unknown));
        client.start();
        ClientSession session = null;
        try {
            session = client.connect(ssh.user(), connectHost, connectPort).verify(timeout).getSession();
            switch (ssh.auth()) {
                case KEY -> {
                    for (KeyPair kp : keys(session, ssh, secret)) {
                        session.addPublicKeyIdentity(kp);
                    }
                }
                case PASSWORD -> session.addPasswordIdentity(new String(secret == null ? new char[0] : secret));
                case AGENT -> {
                    // Le chiavi arrivano dall'agente, attraverso la fabbrica impostata sul client.
                }
            }
            AuthFuture auth = session.auth();
            boolean done = auth.await(timeout);
            // Il tempo passato davanti alla domanda sull'impronta non conta come attesa del server.
            while (!done && unknown.askedSinceLastCheck()) {
                done = auth.await(timeout);
            }
            if (!done) {
                throw new ExplainedIOException(Explanation.of(NetworkProblem.SSH_TIMEOUT));
            }
            auth.verify(timeout);
            if (targetHost == null) {
                // Solo la sessione, per trasferire file.
                return new SshTunnel(client, session, null);
            }
            SshdSocketAddress bound = session.startLocalPortForwarding(new SshdSocketAddress("127.0.0.1", 0),
                    new SshdSocketAddress(targetHost, targetPort));
            LOG.info("Tunnel SSH aperto: 127.0.0.1:{} → {} → {}:{}", bound.getPort(), ssh.host(), targetHost,
                    targetPort);
            return new SshTunnel(client, session, bound);
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            closeQuietly(session);
            client.stop();
            Explanation refused = unknown.refusal();
            if (refused != null) {
                throw new ExplainedDatabaseException(refused, e);
            }
            throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.TUNNEL_FAILED, ssh.host(), message(e)),
                    e);
        }
    }

    /** Esegue una lettura fissa sul server SSH del tunnel. */
    ClientSession session() {
        return session;
    }

    SystemProbe.Reading run(SystemProbe probe, Duration timeout) throws IOException {
        var out = new java.io.ByteArrayOutputStream();
        int[] exit = new int[1];
        String err = exec(probe.command(), null, out, exit, timeout);
        return new SystemProbe.Reading(exit[0], out.toString(java.nio.charset.StandardCharsets.UTF_8), err);
    }

    /** Le ultime {@code max} righe di un registro che contengono il testo, senza tenere in memoria il file. */
    SystemProbe.Reading search(SystemProbe probe, String wanted, int max, Duration timeout) throws IOException {
        var matches = new MatchingLines(wanted, max);
        int[] exit = new int[1];
        String err = exec(probe.whole(), null, matches, exit, timeout);
        return new SystemProbe.Reading(exit[0], matches.text(), err);
    }

    /** Sostituisce il crontab dell'utente collegato. */
    SystemProbe.Reading writeCrontab(String content, Duration timeout) throws IOException {
        var out = new java.io.ByteArrayOutputStream();
        int[] exit = new int[1];
        String err = exec(SystemProbe.WRITE_CRONTAB,
                new java.io.ByteArrayInputStream(content.getBytes(java.nio.charset.StandardCharsets.UTF_8)), out, exit,
                timeout);
        return new SystemProbe.Reading(exit[0], out.toString(java.nio.charset.StandardCharsets.UTF_8), err);
    }

    private String exec(String command, java.io.InputStream in, java.io.OutputStream out, int[] status,
            Duration timeout) throws IOException {
        var err = new java.io.ByteArrayOutputStream();
        try (var channel = session.createExecChannel(command)) {
            if (in != null) {
                channel.setIn(in);
            }
            channel.setOut(out);
            channel.setErr(err);
            channel.open().verify(timeout);
            var events = channel.waitFor(java.util.EnumSet.of(org.apache.sshd.client.channel.ClientChannelEvent.CLOSED),
                    timeout);
            if (events.contains(org.apache.sshd.client.channel.ClientChannelEvent.TIMEOUT)) {
                throw new ExplainedIOException(Explanation.of(NetworkProblem.SSH_TIMEOUT));
            }
            Integer exit = channel.getExitStatus();
            status[0] = exit == null ? -1 : exit;
            return err.toString(java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private static Iterable<KeyPair> keys(ClientSession session, SshSettings ssh, char[] passphrase)
            throws IOException, GeneralSecurityException, DatabaseException {
        if (ssh.privateKey().isEmpty()) {
            throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.NO_KEY_FILE));
        }
        Path file = Path.of(ssh.privateKey());
        if (!Files.isRegularFile(file)) {
            throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.KEY_FILE_MISSING, file));
        }
        FilePasswordProvider provider = passphrase == null || passphrase.length == 0 ? FilePasswordProvider.EMPTY
                : FilePasswordProvider.of(new String(passphrase));
        try (InputStream in = Files.newInputStream(file)) {
            Iterable<KeyPair> keys = SecurityUtils.loadKeyPairIdentities(session, NamedResource.ofName(file.toString()),
                    in, provider);
            if (keys == null || !keys.iterator().hasNext()) {
                throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.NO_READABLE_KEY,
                        file.getFileName()));
            }
            return keys;
        }
    }

    /**
     * Il controllo della chiave del server: sempre per il nome scritto
     * dall'utente, anche quando la connessione TCP passa da un inoltro locale.
     */
    private static ServerKeyVerifier verifier(Path knownHosts, SshSettings ssh, UnknownHost unknown) {
        if (knownHosts == null) {
            return AcceptAllServerKeyVerifier.INSTANCE;
        }
        // Il verificatore chiama «unknown» solo per un server che non è nel file, e
        // registra la chiave solo se risponde di sì.
        KnownHostsServerKeyVerifier known = new KnownHosts(unknown, knownHosts, ssh);
        SocketAddress named = new SshdSocketAddress(ssh.host(), ssh.effectivePort());
        return (session, remote, key) -> known.verifyServerKey(session, named, key);
    }

    /** Il file {@code known_hosts}: si crea al primo consenso, e dice quando non si riesce a scrivere. */
    private static final class KnownHosts extends KnownHostsServerKeyVerifier {
        /** Due connessioni che si aprono insieme non registrano due volte lo stesso server. */
        private static final Object WRITING = new Object();
        private final UnknownHost unknown;
        private final SshSettings ssh;

        KnownHosts(UnknownHost unknown, Path file, SshSettings ssh) {
            super(unknown, file);
            this.unknown = unknown;
            this.ssh = ssh;
        }

        @Override
        protected KnownHostEntry updateKnownHostsFile(ClientSession session, SocketAddress remote, PublicKey key,
                Path file, Collection<HostEntryPair> entries) throws Exception {
            synchronized (WRITING) {
                create(file);
                for (HostEntryPair now : findKnownHostEntries(session, remote, reloadKnownHosts(session, file))) {
                    if (KeyUtils.compareKeys(now.getServerKey(), key)) {
                        return now.getHostEntry();
                    }
                }
                return super.updateKnownHostsFile(session, remote, key, file, entries);
            }
        }

        @Override
        protected void handleKnownHostsFileUpdateFailure(ClientSession session, SocketAddress remote, PublicKey key,
                Path file, Collection<HostEntryPair> entries, Throwable reason) {
            LOG.warn("Chiave del server SSH {}:{} non registrata in {}: {}", ssh.host(), ssh.effectivePort(), file,
                    reason.toString());
            if (unknown.prompt != null) {
                unknown.prompt.notRecorded(ssh.host(), ssh.effectivePort(), file, reason);
            }
        }

        /** Crea cartella e file come {@code ssh}: li legge e li scrive solo l'utente. */
        private static void create(Path file) throws IOException {
            if (Files.exists(file)) {
                return;
            }
            Path folder = file.toAbsolutePath().getParent();
            boolean posix = file.getFileSystem().supportedFileAttributeViews().contains("posix");
            if (!Files.isDirectory(folder)) {
                Files.createDirectories(folder, only(posix, "rwx------"));
            }
            try {
                Files.createFile(file, only(posix, "rw-------"));
            } catch (FileAlreadyExistsException e) {
                // Creato intanto da un altro programma: va bene così.
            }
        }

        private static FileAttribute<?>[] only(boolean posix, String permissions) {
            return posix ? new FileAttribute<?>[] {
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString(permissions))}
                    : new FileAttribute<?>[0];
        }
    }

    /**
     * Che cosa fare della chiave di un server che non è in {@code known_hosts}:
     * chiedere all'utente mostrando l'impronta, o rifiutare se non c'è nessuno
     * a cui chiedere. Ricorda il motivo del rifiuto, per il messaggio d'errore.
     */
    private static final class UnknownHost implements ServerKeyVerifier {
        private final SshSettings ssh;
        private final HostKeyPrompt prompt;
        private volatile boolean asking;
        private volatile boolean asked;
        private volatile Explanation refusal;

        UnknownHost(SshSettings ssh, HostKeyPrompt prompt) {
            this.ssh = ssh;
            this.prompt = prompt;
        }

        @Override
        public boolean verifyServerKey(ClientSession session, SocketAddress remote, PublicKey key) {
            String fingerprint = KeyUtils.getFingerPrint(key);
            String type = KeyUtils.getKeyType(key);
            String where = ssh.host() + ":" + ssh.effectivePort();
            if (prompt == null) {
                refusal = Explanation.of(NetworkProblem.UNKNOWN_HOST, where, type, fingerprint);
                return false;
            }
            asking = true;
            asked = true;
            try {
                boolean ok = prompt.accept(ssh.host(), ssh.effectivePort(), type, fingerprint);
                if (!ok) {
                    refusal = Explanation.of(NetworkProblem.HOST_KEY_REFUSED, where, type, fingerprint);
                }
                return ok;
            } catch (RuntimeException e) {
                refusal = Explanation.of(NetworkProblem.HOST_KEY_UNCONFIRMED, where, type, fingerprint);
                return false;
            } finally {
                asking = false;
            }
        }

        /** Vero se la domanda è aperta, o lo è stata dall'ultima volta che lo si è chiesto. */
        boolean askedSinceLastCheck() {
            boolean was = asked;
            asked = false;
            return asking || was;
        }

        Explanation refusal() {
            return refusal;
        }
    }

    /** Il motivo di un errore del client, anche avvolto dalla libreria SSH; altrimenti il messaggio. */
    private static Object message(Throwable e) {
        if (Explanation.detail(e) instanceof Explanation reason) {
            return reason;
        }
        String m = e.getMessage();
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : m;
    }

    /** La porta locale a cui si collega il driver. */
    int localPort() {
        return local.getPort();
    }

    /** Vero finché la sessione SSH è aperta. */
    boolean isOpen() {
        return session.isOpen() && client.isOpen();
    }

    private static void closeQuietly(ClientSession session) {
        if (session != null) {
            try {
                session.close();
            } catch (IOException ignored) {
                // Già chiusa.
            }
        }
    }

    @Override
    public void close() {
        try {
            session.stopLocalPortForwarding(local);
        } catch (IOException | RuntimeException ignored) {
            // La sessione è già chiusa.
        }
        closeQuietly(session);
        client.stop();
        LOG.info("Tunnel SSH chiuso");
    }
}
