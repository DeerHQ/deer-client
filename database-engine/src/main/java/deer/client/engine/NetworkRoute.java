package deer.client.engine;

import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.core.ProxySettings;
import deer.client.core.SshHop;
import deer.client.core.SshSettings;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExplainedDatabaseException;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * La strada di rete di un profilo: diretta, attraverso un proxy (SOCKS 5 o
 * HTTP {@code CONNECT}, con o senza password), attraverso un tunnel SSH, o
 * il tunnel attraverso il proxy. Il tunnel può passare da una catena di jump
 * host: il primo si raggiunge (eventualmente dal proxy), ognuno inoltra una
 * porta locale verso il successivo, e l'ultimo verso il server SSH del
 * tunnel, ognuno con la sua autenticazione e il controllo della sua chiave
 * in {@code known_hosts}.
 *
 * <p>Apre ciò che serve al primo uso e lo riapre se è caduto;
 * {@link #close()} chiude tutto e cancella i segreti tenuti in memoria per
 * riaprire la strada.
 */
public final class NetworkRoute implements AutoCloseable {
    private final ConnectionProfile profile;
    private final DatabasePlugin plugin;
    private final char[] sshSecret;
    private final List<char[]> jumpSecrets;
    private final char[] proxySecret;
    private final Path knownHosts;
    private final String agent;
    private final java.time.Duration timeout;
    private final HostKeyPrompt hostKeyPrompt;
    private SocksForwarder proxyForwarder;
    private final List<SshTunnel> jumps = new ArrayList<>();
    private SshTunnel tunnel;
    private boolean closed;

    /**
     * @param secrets i segreti della strada: si copiano, e chi chiama chiude i suoi
     * @param agent il socket o la pipe dell'agente SSH, {@code null} se non c'è
     * @param timeout quanto aspettare proxy e server SSH a ogni apertura
     */
    NetworkRoute(ConnectionProfile profile, DatabasePlugin plugin, RouteSecrets secrets, Path knownHosts,
            String agent, java.time.Duration timeout, HostKeyPrompt hostKeyPrompt) {
        RouteSecrets s = secrets == null ? RouteSecrets.none() : secrets;
        this.hostKeyPrompt = hostKeyPrompt;
        this.profile = profile;
        this.plugin = plugin;
        this.sshSecret = s.ssh().chars();
        this.jumpSecrets = s.jumpCopies(profile.options().ssh().jumpHosts().size());
        this.proxySecret = s.proxy().chars();
        this.knownHosts = knownHosts;
        this.agent = agent;
        this.timeout = timeout;
    }

    /** Quanto si aspetta proxy, server SSH e driver a ogni apertura. */
    java.time.Duration timeout() {
        return timeout;
    }

    /** Vero se il profilo non chiede né tunnel né proxy. */
    static boolean direct(ConnectionProfile profile) {
        return !profile.options().ssh().enabled() && !profile.options().proxy().enabled();
    }

    /**
     * Le proprietà del driver per il proxy, quando il driver sa usarlo da sé
     * e non c'è un tunnel SSH: allora non serve un inoltro locale. Solo per un
     * proxy SOCKS senza password: le altre forme passano sempre dall'inoltro.
     */
    Map<String, String> driverProxyProperties() {
        ProxySettings proxy = profile.options().proxy();
        if (!proxy.enabled() || profile.options().ssh().enabled() || proxy.type() != ProxySettings.ProxyType.SOCKS5
                || proxy.authenticated()) {
            return Map.of();
        }
        return plugin.socksProperties(proxy.host(), proxy.effectivePort());
    }

    /** Cerca in tutto un registro, leggendolo a flusso. */
    public synchronized SystemProbe.Reading search(SystemProbe probe, String wanted) throws DatabaseException {
        return onTunnel(t -> t.search(probe, wanted, 1000, timeout.multipliedBy(6)));
    }

    /** Sostituisce il crontab dell'utente collegato con il testo dato. */
    public synchronized SystemProbe.Reading writeCrontab(String content) throws DatabaseException {
        return onTunnel(t -> t.writeCrontab(content, timeout));
    }

    private interface TunnelCall {
        SystemProbe.Reading on(SshTunnel tunnel) throws java.io.IOException;
    }

    private SystemProbe.Reading onTunnel(TunnelCall call) throws DatabaseException {
        effectiveProfile();
        if (tunnel == null) {
            throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.TUNNEL_INCOMPLETE));
        }
        try {
            return call.on(tunnel);
        } catch (java.io.IOException e) {
            throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.TUNNEL_FAILED,
                    profile.options().ssh().host(), e.getMessage()), e);
        }
    }

    /** Una lettura di sistema sul server SSH del tunnel; chiede che il profilo ne abbia uno. */
    public synchronized SystemProbe.Reading run(SystemProbe probe) throws DatabaseException {
        effectiveProfile();
        if (tunnel == null) {
            throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.TUNNEL_INCOMPLETE));
        }
        try {
            return tunnel.run(probe, timeout);
        } catch (java.io.IOException e) {
            throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.TUNNEL_FAILED,
                    profile.options().ssh().host(), e.getMessage()), e);
        }
    }

    /**
     * Il profilo da usare per collegarsi: lo stesso, o una copia che punta
     * all'inoltro locale. Apre (o riapre) tunnel e inoltri.
     */
    public synchronized ConnectionProfile effectiveProfile() throws DatabaseException {
        if (closed) {
            throw new ExplainedDatabaseException(Explanation.of(EngineProblem.CONNECTION_CLOSED));
        }
        if (direct(profile)) {
            return profile;
        }
        SshSettings ssh = profile.options().ssh();
        ProxySettings proxy = profile.options().proxy();
        String dbHost = profile.host().isEmpty() ? "localhost" : profile.host();
        int dbPort = profile.port() > 0 ? profile.port() : plugin.defaultPort();
        if (!ssh.enabled()) {
            if (!driverProxyProperties().isEmpty()) {
                return profile;
            }
            requireProxy(proxy);
            if (proxyForwarder == null || !proxyForwarder.isOpen()) {
                closeForwarder();
                proxyForwarder = forwarder(proxy, proxySecret, dbHost, dbPort, timeout);
            }
            return profile.withEndpoint("127.0.0.1", proxyForwarder.localPort());
        }
        if (!tunnelOpen()) {
            closeTunnel();
            List<SshHop> hops = ssh.jumpHosts();
            // Il primo server da raggiungere: il primo jump host, o il server del tunnel.
            String firstHost = hops.isEmpty() ? ssh.host() : hops.getFirst().host();
            int firstPort = hops.isEmpty() ? ssh.effectivePort() : hops.getFirst().effectivePort();
            String connectHost = firstHost;
            int connectPort = firstPort;
            if (proxy.enabled()) {
                requireProxy(proxy);
                proxyForwarder = forwarder(proxy, proxySecret, firstHost, firstPort, timeout);
                connectHost = "127.0.0.1";
                connectPort = proxyForwarder.localPort();
            }
            try {
                for (int i = 0; i < hops.size(); i++) {
                    SshHop hop = hops.get(i);
                    String nextHost = i + 1 < hops.size() ? hops.get(i + 1).host() : ssh.host();
                    int nextPort = i + 1 < hops.size() ? hops.get(i + 1).effectivePort() : ssh.effectivePort();
                    if (hop.host().isEmpty() || hop.user().isEmpty()) {
                        throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.JUMP_HOST_INCOMPLETE,
                                i + 1));
                    }
                    SshTunnel jump = SshTunnel.open(hop.asSettings(), connectHost, connectPort, jumpSecrets.get(i),
                            knownHosts, nextHost, nextPort, agent, timeout, hostKeyPrompt);
                    jumps.add(jump);
                    connectHost = "127.0.0.1";
                    connectPort = jump.localPort();
                    if (closed) {
                        break;
                    }
                }
                if (!closed) {
                    tunnel = SshTunnel.open(ssh, connectHost, connectPort, sshSecret, knownHosts, dbHost, dbPort,
                            agent, timeout, hostKeyPrompt);
                }
            } catch (DatabaseException | RuntimeException e) {
                closeTunnel();
                throw e;
            }
            if (closed) {
                // Chiusa (annullata) mentre il tunnel si apriva: non resta aperto niente.
                closeTunnel();
                throw new ExplainedDatabaseException(Explanation.of(EngineProblem.CONNECTION_CLOSED));
            }
        }
        return profile.withEndpoint("127.0.0.1", tunnel.localPort());
    }

    private boolean tunnelOpen() {
        return tunnel != null && tunnel.isOpen() && jumps.stream().allMatch(SshTunnel::isOpen);
    }

    /** Quanti jump host sono aperti ora: per le prove. */
    synchronized int openJumps() {
        return (int) jumps.stream().filter(SshTunnel::isOpen).count();
    }

    private static void requireProxy(ProxySettings proxy) throws DatabaseException {
        if (proxy.host().isEmpty()) {
            throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.PROXY_ADDRESS_MISSING));
        }
    }

    private static SocksForwarder forwarder(ProxySettings proxy, char[] secret, String host, int port,
            java.time.Duration timeout) throws DatabaseException {
        try {
            return new SocksForwarder(proxy, secret, host, port, timeout);
        } catch (IOException e) {
            throw new ExplainedDatabaseException(Explanation.of(NetworkProblem.FORWARDER_FAILED,
                    Explanation.detail(e)), e);
        }
    }

    private void closeForwarder() {
        if (proxyForwarder != null) {
            proxyForwarder.close();
            proxyForwarder = null;
        }
    }

    private void closeTunnel() {
        if (tunnel != null) {
            tunnel.close();
            tunnel = null;
        }
        for (SshTunnel jump : jumps.reversed()) {
            jump.close();
        }
        jumps.clear();
        closeForwarder();
    }

    @Override
    public synchronized void close() {
        closed = true;
        closeTunnel();
        Arrays.fill(sshSecret, '\0');
        Arrays.fill(proxySecret, '\0');
        jumpSecrets.forEach(s -> Arrays.fill(s, '\0'));
    }
}
