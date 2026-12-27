package deer.client.connections;

import deer.client.core.ConnectionProfile;
import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.core.FileProblem;
import deer.client.core.JsonFileStore;
import deer.client.core.NetworkProfile;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * I profili di rete ({@link NetworkProfile}), in {@code network-profiles.json}
 * nella cartella di configurazione. Il file non contiene segreti: quelli
 * stanno nell'archivio credenziali sotto {@link CredentialKeys#forNetwork}.
 */
public final class NetworkProfileStore {
    /** Versione del formato del file. */
    public static final int FORMAT = 1;

    /** Il contenuto del file. */
    public record Document(int format, List<NetworkProfile> profiles) {}

    /**
     * La strada di rete con cui si apre una connessione: SSH e proxy del
     * profilo di rete scelto, o quelli della connessione.
     *
     * @param profile la connessione con SSH e proxy da usare al posto dei suoi
     * @param keys le chiavi dei segreti di quella strada
     * @param network il profilo di rete usato, o {@code null}
     */
    public record Resolved(ConnectionProfile profile, CredentialKeys.RouteKeys keys, NetworkProfile network) {}

    private final JsonFileStore<Document> file;
    private volatile List<NetworkProfile> profiles = List.of();
    /** Una scrittura alla volta, senza fermare chi legge o cambia la memoria. */
    private final Object writing = new Object();

    public NetworkProfileStore(Path configDir) {
        this.file = new JsonFileStore<>(configDir.resolve("network-profiles.json"), Document.class);
    }

    public synchronized void load() throws IOException {
        profiles = List.of();
        Optional<Document> doc = file.read();
        if (doc.isPresent()) {
            if (doc.get().format() > FORMAT) {
                throw new ExplainedIOException(Explanation.of(FileProblem.NEWER_VERSION, "network-profiles.json"));
            }
            profiles = doc.get().profiles() == null ? List.of() : List.copyOf(doc.get().profiles());
        }
    }

    public List<NetworkProfile> all() {
        return profiles;
    }

    public Optional<NetworkProfile> byId(String id) {
        return profiles.stream().filter(p -> p.id().equals(id)).findFirst();
    }

    /** Il file dei profili. */
    public Path file() {
        return file.file();
    }

    /**
     * Aggiunge o sostituisce in memoria il profilo con lo stesso id. Non tocca
     * il file e non lo aspetta: è per il thread dell'interfaccia, che poi fa
     * scrivere {@link #save()} a un altro.
     */
    public synchronized void keep(NetworkProfile profile) {
        List<NetworkProfile> next = new ArrayList<>(profiles);
        int at = -1;
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).id().equals(profile.id())) {
                at = i;
            }
        }
        if (at >= 0) {
            next.set(at, profile);
        } else {
            next.add(profile);
        }
        profiles = List.copyOf(next);
    }

    /** Come {@link #keep}, per togliere il profilo con questo id. */
    public synchronized void drop(String id) {
        List<NetworkProfile> next = new ArrayList<>(profiles);
        next.removeIf(p -> p.id().equals(id));
        profiles = List.copyOf(next);
    }

    /** Scrive il file con i profili in memoria. */
    public void save() throws IOException {
        synchronized (writing) {
            file.write(new Document(FORMAT, profiles));
        }
    }

    /** Le connessioni che usano il profilo di rete. */
    public static List<ConnectionProfile> users(String networkId, List<ConnectionProfile> connections) {
        return connections.stream().filter(c -> c.options().networkProfile().equals(networkId)).toList();
    }

    /**
     * La strada con cui aprire la connessione. Un profilo di rete che non
     * esiste più dà un errore: aprire senza tunnel né proxy una connessione
     * che li chiedeva manderebbe i dati per una strada diversa da quella scelta.
     *
     * @throws IOException se la connessione chiede un profilo di rete che non c'è
     */
    public Resolved resolve(ConnectionProfile connection) throws IOException {
        String id = connection.options().networkProfile();
        if (id.isEmpty()) {
            return new Resolved(connection, CredentialKeys.forConnection(connection), null);
        }
        NetworkProfile net = byId(id).orElseThrow(() -> new ExplainedIOException(
                Explanation.of(ConnectionProblem.NETWORK_MISSING, connection.name())));
        ConnectionProfile effective = connection.withOptions(connection.options().withSsh(net.ssh())
                .withProxy(net.proxy()));
        return new Resolved(effective, CredentialKeys.forNetwork(net), net);
    }
}
