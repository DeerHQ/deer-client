package deer.client.engine.discovery;

import deer.client.db.DatabasePlugin;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Trova i database sul computer, per proporli come connessioni: le porte
 * note aperte su {@code 127.0.0.1} e {@code ::1} (solo lì: nessun altro
 * computer si interroga), i container Docker in esecuzione, e in una cartella
 * scelta i file di database, i file {@code .env} e Compose. Che cosa cercare
 * lo dicono i plugin ({@code discoveryPorts}, {@code dockerImages},
 * {@code fileExtensions}, {@code knownNames}): qui non si nomina un motore.
 *
 * <p>Niente si apre né si salva: le proposte vanno all'interfaccia, che le
 * mostra e crea i profili scelti.
 */
public final class LocalDiscovery {
    private final List<DatabasePlugin> plugins;
    private final Map<String, String> environment;
    private final Duration connectTimeout;

    /** Con l'ambiente del processo e un tempo di connessione breve. */
    public LocalDiscovery(List<DatabasePlugin> plugins) {
        this(plugins, System.getenv(), Duration.ofMillis(400));
    }

    /**
     * @param plugins i plugin installati
     * @param environment le variabili d'ambiente da cui leggere il PATH
     * @param connectTimeout il tempo massimo per ogni prova di porta
     */
    public LocalDiscovery(List<DatabasePlugin> plugins, Map<String, String> environment, Duration connectTimeout) {
        this.plugins = List.copyOf(plugins);
        this.environment = Map.copyOf(environment);
        this.connectTimeout = connectTimeout;
    }

    /** Le porte da provare: l'unione di quelle dei plugin. */
    public List<Integer> ports() {
        TreeSet<Integer> ports = new TreeSet<>();
        for (DatabasePlugin p : plugins) {
            for (Integer port : p.discoveryPorts()) {
                if (port != null && port > 0 && port <= 65_535) {
                    ports.add(port);
                }
            }
        }
        return List.copyOf(ports);
    }

    /** Le porte dei plugin aperte sul computer, provate in parallelo. */
    public List<Proposal> scanPorts() {
        List<Integer> ports = ports();
        List<Proposal> out = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Optional<String>>> results = new ArrayList<>();
            for (int port : ports) {
                results.add(pool.submit(() -> open(port)));
            }
            for (int i = 0; i < ports.size(); i++) {
                Optional<String> host;
                try {
                    host = results.get(i).get();
                } catch (ExecutionException e) {
                    continue;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
                int port = ports.get(i);
                if (host.isPresent()) {
                    List<DatabasePlugin> candidates = plugins.stream()
                            .filter(p -> p.discoveryPorts().contains(port)).toList();
                    out.add(new Proposal(host.get() + ":" + port, candidates, host.get(), port, "", "", "",
                            Proposal.Origin.PORT, host.get() + ":" + port, null));
                }
            }
        }
        return out;
    }

    /** L'indirizzo di loopback su cui la porta risponde, se risponde. */
    private Optional<String> open(int port) {
        for (String host : List.of("127.0.0.1", "::1")) {
            InetAddress address;
            try {
                address = InetAddress.getByName(host);
            } catch (UnknownHostException e) {
                continue;
            }
            if (!address.isLoopbackAddress()) {
                continue;
            }
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(address, port), (int) connectTimeout.toMillis());
                return Optional.of(host);
            } catch (IOException e) {
                // Chiusa: si prova l'altro indirizzo.
            }
        }
        return Optional.empty();
    }

    /** Vero se il programma {@code docker} è nel PATH. */
    public boolean dockerAvailable() {
        return DockerProbe.executable(environment).isPresent();
    }

    /** I container Docker con l'immagine di un plugin; vuoto se Docker non c'è. */
    public List<Proposal> scanDocker() throws IOException {
        return DockerProbe.scan(plugins, environment, Duration.ofSeconds(8));
    }

    /** Porte e container insieme, senza le porte già spiegate da un container. */
    public List<Proposal> scanComputer() throws IOException {
        List<Proposal> ports = scanPorts();
        List<Proposal> docker;
        try {
            docker = scanDocker();
        } catch (IOException e) {
            if (ports.isEmpty()) {
                throw e;
            }
            docker = List.of();
        }
        return merge(ports, docker);
    }

    /** I file di database, {@code .env} e Compose nella cartella. */
    public List<Proposal> scanFolder(Path folder) throws IOException {
        return FolderProbe.scan(folder, plugins, true, true);
    }

    /** Le porte aperte meno quelle già trovate come container, seguite dai container. */
    public static List<Proposal> merge(List<Proposal> ports, List<Proposal> docker) {
        List<Proposal> out = new ArrayList<>();
        for (Proposal p : ports) {
            if (docker.stream().noneMatch(d -> d.port() == p.port())) {
                out.add(p);
            }
        }
        out.addAll(docker);
        return out;
    }
}
