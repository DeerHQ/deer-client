package deer.client.connections;

import deer.client.core.ConnectionCommand;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * I comandi della shell delle connessioni che l'utente ha visto e approvato,
 * in {@code command-approvals.json} nella cartella di configurazione. Il
 * file tiene solo le impronte ({@link ConnectionCommand#fingerprint}) di
 * uso, connessione e testo esatto: un comando cambiato, o arrivato con un
 * file di connessioni importato, non ha l'impronta e si chiede di nuovo.
 * L'approvazione sta qui e non nel profilo proprio perché un file di
 * connessioni ricevuto da altri non possa portarla con sé.
 */
public final class CommandApprovals {
    /** Il contenuto del file. */
    public record Document(int format, List<String> approved) {}

    private final JsonFileStore<Document> file;
    private final Set<String> approved = new LinkedHashSet<>();
    /** Una scrittura alla volta, senza fermare chi legge o cambia la memoria. */
    private final Object writing = new Object();

    public CommandApprovals(Path configDir) {
        this.file = new JsonFileStore<>(configDir.resolve("command-approvals.json"), Document.class);
    }

    public synchronized void load() throws IOException {
        approved.clear();
        Optional<Document> doc = file.read();
        doc.ifPresent(d -> approved.addAll(d.approved() == null ? List.of() : d.approved()));
    }

    /**
     * Vero se l'utente ha approvato questo testo per questo uso e questa connessione.
     *
     * @param scope l'id della connessione
     */
    public synchronized boolean approved(ConnectionCommand.Kind kind, String scope, String command) {
        return approved.contains(ConnectionCommand.fingerprint(kind, scope, command));
    }

    /** Il file delle approvazioni. */
    public Path file() {
        return file.file();
    }

    /**
     * Ricorda in memoria che l'utente ha approvato il testo. Non aspetta il
     * file: chi approva fa poi scrivere {@link #save()} fuori dal thread
     * dell'interfaccia.
     */
    public synchronized void approve(ConnectionCommand.Kind kind, String scope, String command) {
        approved.add(ConnectionCommand.fingerprint(kind, scope, command));
    }

    /** Come {@link #approve}, per dimenticare l'approvazione di un testo. */
    public synchronized void revoke(ConnectionCommand.Kind kind, String scope, String command) {
        approved.remove(ConnectionCommand.fingerprint(kind, scope, command));
    }

    /** Scrive il file con le approvazioni in memoria. */
    public void save() throws IOException {
        synchronized (writing) {
            file.write(new Document(1, snapshot()));
        }
    }

    private synchronized List<String> snapshot() {
        return List.copyOf(approved);
    }
}
