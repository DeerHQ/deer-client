package deer.client.app.automation;

import deer.client.core.ConnectionProfile;
import deer.client.core.JsonFileStore;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.trace.JdbcTrace;
import deer.client.engine.trace.TraceEvent;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * La traccia JDBC dell'applicazione: per quali connessioni è accesa (spenta
 * per tutte all'inizio, in {@code jdbc-trace.json}), gli ultimi eventi per il
 * pannello e, se l'utente lo chiede, un file per connessione nella cartella
 * dei log. Vale dall'apertura successiva della connessione.
 */
public final class TraceSupport {
    private static final Logger LOG = LoggerFactory.getLogger(TraceSupport.class);
    /** Eventi tenuti per il pannello. */
    public static final int KEEP = 5_000;

    /**
     * Il file delle impostazioni.
     *
     * @param format versione
     * @param enabled le connessioni tracciate
     * @param toFile vero per scrivere anche su file
     */
    public record Document(int format, List<String> enabled, boolean toFile) {}

    /** Aggiornamenti in memoria. Gli eventi e lo svuotamento arrivano in ordine e non devono attendere il disco. */
    record Listener(Consumer<TraceEvent> event, Runnable cleared, Runnable settingsChanged) {}

    private final JsonFileStore<Document> file;
    private final Path logs;
    private final Deque<TraceEvent> events = new ArrayDeque<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private volatile Document settings;
    /** Tiene insieme lettura e cambio di {@link #settings}; non si tiene mai durante un accesso al disco. */
    private final Object choice = new Object();
    /** Gli errori di scrittura già presi in carico, per tutte le finestre aperte. */
    private final TraceNotices errors = new TraceNotices();

    public TraceSupport(Path configDir, Path logsDir) {
        this.file = new JsonFileStore<>(configDir.resolve("jdbc-trace.json"), Document.class);
        this.logs = logsDir;
        Document d;
        try {
            d = file.read().orElse(new Document(1, List.of(), false));
        } catch (IOException e) {
            LOG.warn("jdbc-trace.json illeggibile: traccia spenta: {}", e.getMessage());
            d = new Document(1, List.of(), false);
        }
        settings = new Document(1, d.enabled() == null ? List.of() : d.enabled(), d.toFile());
    }

    /** Fa avvolgere alla fabbrica le connessioni delle connessioni tracciate. */
    public void install(ConnectionFactory factory) {
        factory.setConnectionDecorator(this::decorate);
    }

    private Connection decorate(ConnectionProfile profile, Connection c, boolean main) {
        if (!isEnabled(profile.id())) {
            return c;
        }
        String label = profile.name() + (main ? "" : " · metadati");
        return JdbcTrace.wrap(c, label, e -> accept(profile, e));
    }

    private void accept(ConnectionProfile profile, TraceEvent e) {
        synchronized (events) {
            events.addLast(e);
            while (events.size() > KEEP) {
                events.removeFirst();
            }
            listeners.forEach(l -> l.event().accept(e));
        }
        if (settings.toFile()) {
            write(profile, e);
        }
    }

    private synchronized void write(ConnectionProfile profile, TraceEvent e) {
        Path f = fileOf(profile);
        try {
            Files.createDirectories(logs);
            try (BufferedWriter w = Files.newBufferedWriter(f, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND)) {
                w.write(e.line());
                w.newLine();
            }
        } catch (IOException ex) {
            LOG.warn("Traccia JDBC non scritta su {}: {}", f, ex.getMessage());
        }
    }

    /** Il file della traccia di una connessione, nella cartella dei log. */
    public Path fileOf(ConnectionProfile profile) {
        return logs.resolve("jdbc-trace-" + profile.id().replaceAll("[^A-Za-z0-9-]", "_") + ".log");
    }

    /** Vero se la traccia della connessione è accesa. */
    public boolean isEnabled(String profileId) {
        return settings.enabled().contains(profileId);
    }

    /** Vero se la traccia va anche su file. */
    public boolean toFile() {
        return settings.toFile();
    }

    /** Accende o spegne la traccia di una connessione, e salva. */
    public void setEnabled(String profileId, boolean on) throws IOException {
        store(choose(profileId, on));
    }

    /** Sceglie se scrivere anche su file, e salva. */
    public void setToFile(boolean on) throws IOException {
        store(chooseToFile(on));
    }

    /**
     * Come {@link #setEnabled}, senza toccare il disco: la scelta vale subito
     * per le connessioni aperte dopo, e chi chiama salva quello che riceve con
     * {@link #store}, fuori dal thread JavaFX.
     */
    Document choose(String profileId, boolean on) {
        Document updated;
        synchronized (choice) {
            Set<String> next = new TreeSet<>(settings.enabled());
            if (on) {
                next.add(profileId);
            } else {
                next.remove(profileId);
            }
            updated = new Document(1, List.copyOf(next), settings.toFile());
            settings = updated;
        }
        listeners.forEach(l -> l.settingsChanged().run());
        return updated;
    }

    /** Come {@link #setToFile}, senza toccare il disco. */
    Document chooseToFile(boolean on) {
        Document updated;
        synchronized (choice) {
            updated = new Document(1, settings.enabled(), on);
            settings = updated;
        }
        listeners.forEach(l -> l.settingsChanged().run());
        return updated;
    }

    TraceNotices errors() {
        return errors;
    }

    /** Il file delle impostazioni. */
    Path settingsFile() {
        return file.file();
    }

    /** Scrive le impostazioni: un lucchetto suo, non quello di chi scrive i file di traccia. */
    boolean store(Document d) throws IOException {
        synchronized (file) {
            file.write(d);
        }
        return true;
    }

    /** Gli ultimi eventi, dal più vecchio. */
    public List<TraceEvent> events() {
        synchronized (events) {
            return List.copyOf(events);
        }
    }

    /** Svuota il pannello. */
    public void clear() {
        synchronized (events) {
            events.clear();
            listeners.forEach(l -> l.cleared().run());
        }
    }

    /** Registra il pannello e gli dà gli eventi già raccolti nello stesso turno. */
    List<TraceEvent> addListener(Listener listener) {
        synchronized (events) {
            listeners.add(listener);
            return List.copyOf(events);
        }
    }

    void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    /** L'impostazione letta, per le prove. */
    Optional<Document> document() {
        return Optional.of(settings);
    }
}
