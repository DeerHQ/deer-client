package deer.client.connections;

import com.fasterxml.jackson.annotation.JsonInclude;
import deer.client.core.ClearSecrets;
import deer.client.core.ConnectionProfile;
import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.core.FileProblem;
import deer.client.core.JsonFileStore;
import deer.client.platform.AppDirectories;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * I profili di connessione, in {@code connections.json} nella cartella di
 * configurazione. Il file non contiene mai password: un profilo che ne ha
 * una in chiaro, nell'URL o tra le proprietà, non si salva, e l'esportazione
 * la toglie. Un file esportato non rivela segreti; chi lo <em>riceve</em>
 * invece non deve fidarsene: vedi {@link ConnectionImport}.
 */
public final class ConnectionStore {
    /** Versione del formato del file: cresce quando cambia in modo incompatibile. */
    public static final int FORMAT = 1;

    /**
     * Il contenuto del file.
     *
     * @param home la cartella portatile in cui il file è stato scritto: se poi è
     *     un'altra, i percorsi interni si correggono ({@link PortablePaths}).
     *     {@code null} fuori dalla modalità portatile
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Document(int format, String home, List<ConnectionProfile> connections) {
        public Document(int format, List<ConnectionProfile> connections) {
            this(format, null, connections);
        }
    }

    private final JsonFileStore<Document> file;
    /** La cartella portatile in uso, o {@code null}. */
    private final Path home;
    /**
     * Chi scrive il file, uno alla volta. Può aspettare il disco: chi cambia
     * solo la memoria non lo prende, e così non lo aspetta mai.
     */
    private final Object writing = new Object();
    /**
     * L'elenco, immutabile: ogni modifica ne pubblica uno nuovo in un colpo
     * solo, così chi legge senza lucchetto da un altro thread vede il vecchio
     * o il nuovo, mai uno a metà.
     */
    private volatile List<ConnectionProfile> profiles = List.of();
    /** Ciò che il file aveva quando è stato letto o scritto l'ultima volta. */
    private List<ConnectionProfile> onDisk = List.of();
    /** Se il file non si è letto all'avvio, resta intatto fino al riavvio. */
    private volatile Explanation recoveryProblem;

    public ConnectionStore(Path configDir) {
        this(configDir, null);
    }

    /** I profili dell'applicazione: in modalità portatile i file dentro la cartella la seguono. */
    public ConnectionStore(AppDirectories directories) {
        this(directories.config(), directories.portable() ? directories.data().getParent() : null);
    }

    private ConnectionStore(Path configDir, Path home) {
        this.home = home;
        this.file = new JsonFileStore<>(configDir.resolve("connections.json"), Document.class);
    }

    public void load() throws IOException {
        replace(read());
    }

    /** Legge i profili all'avvio. Se il file è illeggibile, sospende i salvataggi fino al riavvio. */
    public void loadForRecovery() {
        try {
            load();
        } catch (IOException e) {
            recoveryProblem = Explanation.of(ConnectionProblem.PROFILES_UNREADABLE, file());
        }
    }

    public Optional<Explanation> recoveryProblem() {
        return Optional.ofNullable(recoveryProblem);
    }

    /** Il file dei profili. */
    public Path file() {
        return file.file();
    }

    /**
     * Legge i profili dal file e lascia quelli in memoria come sono: chi
     * rilegge un file cambiato da fuori lo fa fuori dal thread
     * dell'interfaccia, poi usa {@link #replace}.
     */
    public List<ConnectionProfile> read() throws IOException {
        Optional<Document> doc = file.read();
        if (doc.isPresent() && doc.get().format() > FORMAT) {
            throw new ExplainedIOException(Explanation.of(FileProblem.NEWER_VERSION, "connections.json"));
        }
        return doc.map(this::connections).map(List::copyOf).orElse(List.of());
    }

    /** I profili del file, con i percorsi della cartella portatile in uso. */
    private List<ConnectionProfile> connections(Document doc) {
        return home == null || doc.connections() == null ? doc.connections()
                : PortablePaths.moved(doc.connections(), doc.home(), home);
    }

    /** Mette in memoria questi profili, appena letti con {@link #read}, senza toccare il file. */
    public synchronized void replace(List<ConnectionProfile> read) {
        profiles = List.copyOf(read);
        onDisk = profiles;
    }

    /**
     * Mette in memoria questi profili, che il file non ha ancora tutti: chi
     * chiama li scrive poi con {@link #save()}.
     */
    public synchronized void replaceUnsaved(List<ConnectionProfile> next) {
        profiles = List.copyOf(next);
    }

    /**
     * Aggiunge o sostituisce in memoria il profilo con lo stesso id. Non tocca
     * il file e non lo aspetta: è per il thread dell'interfaccia, che poi fa
     * scrivere {@link #save()} a un altro.
     *
     * @throws ClearSecretException se il profilo ha una password in chiaro nell'URL o tra le proprietà
     */
    public void keep(ConnectionProfile profile) throws ClearSecretException {
        requireNoClearSecret(profile);
        synchronized (this) {
            profiles = List.copyOf(with(profiles, profile));
        }
    }

    /** Come {@link #keep}, per togliere il profilo con questo id. */
    public synchronized void drop(String id) {
        profiles = List.copyOf(without(profiles, id));
    }

    /**
     * Come {@link #importProfiles}, ma solo in memoria: vedi {@link #keep}.
     *
     * @throws ClearSecretException se un profilo ha una password in chiaro; allora non ne entra nessuno
     */
    public List<ConnectionProfile> keepImported(List<ConnectionProfile> chosen) throws ClearSecretException {
        return keepImported(chosen, null);
    }

    /**
     * Come {@link #keepImported(List)}; un profilo con il nome di un altro lo riceve
     * con il suffisso {@code (copyWord)}, numerato se serve.
     *
     * @param copyWord la parola nella lingua dell'interfaccia, o {@code null} per lasciare i nomi
     */
    public List<ConnectionProfile> keepImported(List<ConnectionProfile> chosen, String copyWord)
            throws ClearSecretException {
        requireNoClearSecrets(chosen);
        List<ConnectionProfile> imported = new ArrayList<>();
        synchronized (this) {
            profiles = List.copyOf(withImported(profiles, chosen, copyWord, imported));
        }
        return imported;
    }

    /** Scrive il file con i profili in memoria, e con ciò che nel file è cambiato da fuori. */
    public void save() throws IOException {
        change(UnaryOperator.identity());
    }

    public List<ConnectionProfile> all() {
        return profiles;
    }

    public Optional<ConnectionProfile> byId(String id) {
        return profiles.stream().filter(p -> p.id().equals(id)).findFirst();
    }

    /**
     * Un profilo che porta una password in chiaro, nell'URL o tra le
     * proprietà, e che per questo non si salva.
     */
    public static final class ClearSecretException extends ExplainedIOException {
        private static final long serialVersionUID = 1L;

        ClearSecretException(Explanation explanation) {
            super(explanation);
        }
    }

    /**
     * Aggiunge o sostituisce il profilo con lo stesso id, e salva.
     *
     * @throws ClearSecretException se il profilo ha una password in chiaro nell'URL o tra le proprietà
     */
    public void save(ConnectionProfile profile) throws IOException {
        requireNoClearSecret(profile);
        change(now -> with(now, profile));
    }

    private static List<ConnectionProfile> with(List<ConnectionProfile> now, ConnectionProfile profile) {
        List<ConnectionProfile> next = without(now, profile.id());
        next.add(profile);
        return next;
    }

    private static List<ConnectionProfile> without(List<ConnectionProfile> now, String id) {
        List<ConnectionProfile> next = new ArrayList<>(now);
        next.removeIf(p -> p.id().equals(id));
        return next;
    }

    /** Rifiuta un profilo con una password in chiaro: il file delle connessioni non ne contiene. */
    public static void requireNoClearSecret(ConnectionProfile profile) throws ClearSecretException {
        if (ClearSecrets.inUrl(profile.customUrl())) {
            throw new ClearSecretException(Explanation.of(ConnectionProblem.PASSWORD_IN_URL, profile.name()));
        }
        List<String> secret = ClearSecrets.secretProperties(profile.properties());
        if (!secret.isEmpty()) {
            throw new ClearSecretException(Explanation.of(ConnectionProblem.PASSWORD_IN_PROPERTIES, profile.name(),
                    String.join(", ", secret)));
        }
    }

    private static void requireNoClearSecrets(List<ConnectionProfile> chosen) throws ClearSecretException {
        for (ConnectionProfile p : chosen) {
            requireNoClearSecret(p);
        }
    }

    public void delete(String id) throws IOException {
        change(now -> without(now, id));
    }

    /**
     * Esporta i profili scelti in un file, senza password. Un profilo che ne
     * ha una in chiaro (scritto da una versione precedente, o a mano nel file)
     * si esporta ripulito: senza le proprietà segrete e senza l'URL che la
     * contiene.
     *
     * @return i nomi dei profili ripuliti, perché l'utente lo sappia
     */
    public List<String> exportTo(Path target, List<ConnectionProfile> selection) throws IOException {
        List<ConnectionProfile> clean = new ArrayList<>();
        List<String> cleaned = new ArrayList<>();
        for (ConnectionProfile p : selection) {
            ConnectionProfile c = ClearSecrets.strip(p);
            if (c != p) {
                cleaned.add(p.name());
            }
            clean.add(c);
        }
        new JsonFileStore<>(target, Document.class).write(new Document(FORMAT, clean));
        return cleaned;
    }

    /**
     * Legge i profili di un file esportato e li esamina, senza importare
     * nulla: {@link #importProfiles(List)} riceve poi quelli scelti.
     *
     * @param knownDriver dice se un driver è installato
     */
    public List<ConnectionImport.Candidate> readImport(Path source, Predicate<String> knownDriver)
            throws IOException {
        Document doc = new JsonFileStore<>(source, Document.class).read()
                .orElseThrow(() -> new ExplainedIOException(
                        Explanation.of(ConnectionProblem.FILE_NOT_FOUND, source.getFileName())));
        if (doc.format() > FORMAT) {
            throw new ExplainedIOException(Explanation.of(FileProblem.NEWER_VERSION, source.getFileName()));
        }
        return ConnectionImport.inspect(doc.connections(), knownDriver);
    }

    /**
     * Importa i profili di un file esportato nella forma sicura: senza driver
     * personalizzato, URL scritto a mano, query d'avvio, proprietà del driver
     * e comandi della shell ({@link ConnectionImport.Candidate#stripped()}). Chi
     * vuole tenere quei campi li mostra all'utente con
     * {@link #readImport(Path, Predicate)} e passa a
     * {@link #importProfiles(List)} ciò che l'utente ha confermato.
     */
    public List<ConnectionProfile> importFrom(Path source) throws IOException {
        List<ConnectionProfile> safe = new ArrayList<>();
        for (ConnectionImport.Candidate c : readImport(source, id -> true)) {
            if (c.importable()) {
                safe.add(c.stripped());
            }
        }
        return importProfiles(safe);
    }

    /**
     * Aggiunge i profili. Un profilo con un id già presente riceve un id
     * nuovo: l'importazione non sovrascrive mai.
     *
     * @throws ClearSecretException se un profilo ha una password in chiaro
     */
    public List<ConnectionProfile> importProfiles(List<ConnectionProfile> chosen) throws IOException {
        requireNoClearSecrets(chosen);
        List<ConnectionProfile> imported = new ArrayList<>();
        change(now -> withImported(now, chosen, null, imported));
        return imported;
    }

    /** L'elenco con i profili scelti in fondo; quelli aggiunti, con il loro id, vanno anche in {@code imported}. */
    private static List<ConnectionProfile> withImported(List<ConnectionProfile> now, List<ConnectionProfile> chosen,
            String copyWord, List<ConnectionProfile> imported) {
        List<ConnectionProfile> next = new ArrayList<>(now);
        for (ConnectionProfile p : chosen) {
            boolean taken = next.stream().anyMatch(e -> e.id().equals(p.id()));
            ConnectionProfile copy = taken ? p.withId(java.util.UUID.randomUUID().toString()) : p;
            if (copyWord != null && named(next, copy.name())) {
                String name = copy.name() + " (" + copyWord + ")";
                for (int n = 2; named(next, name); n++) {
                    name = copy.name() + " (" + copyWord + " " + n + ")";
                }
                copy = copy.withName(name);
            }
            next.add(copy);
            imported.add(copy);
        }
        return next;
    }

    private static boolean named(List<ConnectionProfile> profiles, String name) {
        return profiles.stream().anyMatch(p -> p.name().equalsIgnoreCase(name));
    }

    /**
     * Scrive l'elenco cambiato, con ciò che nel file è cambiato da fuori; se la
     * scrittura fallisce la memoria resta com'è. Mentre si aspetta il disco la
     * memoria si può cambiare: quelle modifiche restano, e aspettano la loro
     * scrittura.
     */
    private void change(UnaryOperator<List<ConnectionProfile>> change) throws IOException {
        synchronized (writing) {
            if (recoveryProblem != null) {
                throw new ExplainedIOException(recoveryProblem);
            }
            List<ConnectionProfile> now;
            List<ConnectionProfile> before;
            synchronized (this) {
                now = profiles;
                before = onDisk;
            }
            List<ConnectionProfile> written = List.copyOf(withArrived(before, change.apply(now)));
            file.write(new Document(FORMAT, home == null ? null : home.toString(), written));
            synchronized (this) {
                profiles = profiles == now ? written : merged(now, profiles, written);
                onDisk = written;
            }
        }
    }

    /**
     * Una sincronizzazione può aver scritto il file senza che la memoria lo
     * sappia ancora: scriverci sopra la memoria cancellerebbe le connessioni
     * arrivate. Un profilo che l'utente non ha toccato è allora quello
     * del file, anche se lì non c'è più; uno che ha toccato resta il suo.
     */
    private List<ConnectionProfile> withArrived(List<ConnectionProfile> before, List<ConnectionProfile> next) {
        List<ConnectionProfile> found;
        try {
            Optional<Document> doc = file.read();
            if (doc.isEmpty()) {
                return next;
            }
            found = connections(doc.get());
        } catch (IOException e) {
            // Illeggibile: si riscrive con ciò che si ha, come se non fosse cambiato.
            return next;
        }
        return found == null || found.equals(before) ? next : merged(before, next, found);
    }

    /** Da {@code before}: ciò che è cambiato in {@code mine} vale così, il resto è come in {@code theirs}. */
    private static List<ConnectionProfile> merged(List<ConnectionProfile> before, List<ConnectionProfile> mine,
            List<ConnectionProfile> theirs) {
        Map<String, ConnectionProfile> old = byId(before);
        Map<String, ConnectionProfile> changed = byId(mine);
        Map<String, ConnectionProfile> found = byId(theirs);
        Set<String> ids = new LinkedHashSet<>(found.keySet());
        ids.addAll(changed.keySet());
        return ids.stream().map(id -> Objects.equals(old.get(id), changed.get(id)) ? found.get(id) : changed.get(id))
                .filter(Objects::nonNull).toList();
    }

    private static Map<String, ConnectionProfile> byId(List<ConnectionProfile> list) {
        Map<String, ConnectionProfile> out = new LinkedHashMap<>();
        list.forEach(p -> out.putIfAbsent(p.id(), p));
        return out;
    }
}
