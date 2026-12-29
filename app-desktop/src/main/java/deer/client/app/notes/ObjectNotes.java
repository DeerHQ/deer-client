package deer.client.app.notes;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.analysis.keys.ObjectRename;
import deer.client.app.I18n;
import deer.client.app.automation.FileQueue;
import deer.client.app.save.FileTurns;
import deer.client.app.save.WriteBehind;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Dove stanno le note sugli oggetti e come si leggono da ogni parte
 * dell'interfaccia. Una connessione che viene da un progetto condiviso
 * (aperto con «Apri progetto») scrive le sue note in
 * {@value NoteBook#PROJECT_FILE}, nella cartella del progetto, così viaggiano
 * con Git; le altre in {@code notes.json}, nella cartella della
 * configurazione, e restano di chi le scrive. Il legame tra connessione e
 * progetto sta in {@code notes-projects.json}.
 *
 * <p>Il file si rilegge quando cambia sul disco (dopo un {@code git pull}),
 * al massimo una volta ogni {@link #RECHECK_MILLIS}. Navigator e completamento
 * chiedono le note sul thread dell'interfaccia: usano {@link #peek}, che
 * risponde con ciò che è già in memoria e rilegge fuori.
 */
public final class ObjectNotes {
    private static final Logger LOG = LoggerFactory.getLogger(ObjectNotes.class);
    /** Il file delle note di chi non ha un progetto, nella cartella della configurazione. */
    public static final String LOCAL_FILE = "notes.json";
    /** Il file dei legami tra connessioni e progetti, nella cartella della configurazione. */
    public static final String LINKS_FILE = "notes-projects.json";
    /** Ogni quanto, al più, si controlla se un file delle note è cambiato. */
    static final long RECHECK_MILLIS = 2_000;

    private static final ObjectMapper JSON = JsonFileStore.newMapper();

    private static volatile Path config;
    private static volatile Predicate<String> caseSensitiveNames = id -> false;
    private static final Map<String, Path> links = new TreeMap<>();
    private static final Map<Path, Cached> cache = new HashMap<>();
    private static final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    private record Cached(NoteBook book, FileTime modified, long checked) {}

    /** Le ultime note lette per una connessione: {@link #peek} le legge senza lucchetti. */
    private record View(NoteBook book, long checked) {}

    private static final Map<String, View> views = new ConcurrentHashMap<>();
    private static final Set<String> refreshing = ConcurrentHashMap.newKeySet();
    private static final FileQueue reader = new FileQueue("deer-notes");

    private ObjectNotes() {}

    /** Legge i legami con i progetti dalla cartella della configurazione. */
    public static void init(Path configDir) {
        init(configDir, id -> false);
    }

    /** Legge i legami e usa la regola dei nomi di ogni connessione, disponibile in memoria. */
    public static synchronized void init(Path configDir, Predicate<String> caseSensitiveNames) {
        config = configDir;
        ObjectNotes.caseSensitiveNames = caseSensitiveNames;
        links.clear();
        cache.clear();
        views.clear();
        Path file = configDir.resolve(LINKS_FILE);
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            JsonNode root = JSON.readTree(file.toFile());
            if (root != null) {
                root.path("projects").properties().forEach(e -> {
                    String folder = e.getValue().asText("");
                    if (!folder.isBlank()) {
                        links.put(e.getKey(), Path.of(folder));
                    }
                });
            }
        } catch (IOException | RuntimeException e) {
            LOG.warn("{} illeggibile, note solo locali: {}", LINKS_FILE, e.getMessage());
        }
    }

    /** Vero dopo {@link #init}. */
    public static boolean ready() {
        return config != null;
    }

    /**
     * Lega le connessioni di un progetto alla sua cartella: da qui in poi le
     * loro note si leggono e si scrivono nel file delle note del progetto.
     */
    public static synchronized void linkProject(Path folder, Collection<String> connectionIds) throws IOException {
        if (config == null || connectionIds.isEmpty()) {
            return;
        }
        Path abs = folder.toAbsolutePath().normalize();
        for (String id : connectionIds) {
            links.put(id, abs);
        }
        ObjectNode root = JSON.createObjectNode();
        root.put("format", 1);
        ObjectNode projects = root.putObject("projects");
        links.forEach((id, dir) -> projects.put(id, dir.toString()));
        new JsonFileStore<>(config.resolve(LINKS_FILE), JsonNode.class).write(root);
        cache.clear();
        expireViews();
        changed();
    }

    /** La cartella del progetto della connessione, se è legata a un progetto che c'è ancora. */
    public static synchronized Optional<Path> project(String connectionId) {
        Path dir = links.get(connectionId);
        return dir != null && Files.isDirectory(dir) ? Optional.of(dir) : Optional.empty();
    }

    /** Il file in cui stanno le note della connessione. */
    public static synchronized Optional<Path> file(String connectionId) {
        Optional<Path> project = project(connectionId);
        if (project.isPresent()) {
            return Optional.of(project.get().resolve(NoteBook.PROJECT_FILE));
        }
        return config == null ? Optional.empty() : Optional.of(config.resolve(LOCAL_FILE));
    }

    /** La nota di un oggetto, o vuoto. Non lancia: un file illeggibile vale come nessuna nota. */
    public static synchronized Optional<String> get(String connectionId, NoteKey key) {
        return book(connectionId).flatMap(b -> b.get(connectionId, key, caseSensitiveNames.test(connectionId)));
    }

    /**
     * La nota già in memoria, senza toccare il disco né aspettare chi lo sta
     * usando: per il thread dell'interfaccia. Se non è ancora letta, o è di più
     * di {@link #RECHECK_MILLIS} fa, parte una rilettura fuori da quel thread, e
     * se trova note diverse avvisa gli ascoltatori di {@link #onChange}.
     */
    public static Optional<String> peek(String connectionId, NoteKey key) {
        View view = views.get(connectionId);
        if (view == null || System.currentTimeMillis() - view.checked() >= RECHECK_MILLIS) {
            refresh(connectionId);
        }
        return view == null ? Optional.empty() : view.book().get(connectionId, key, caseSensitiveNames.test(connectionId));
    }

    /** Legge le note di una connessione fuori dal thread che chiede, per averle pronte. */
    public static void refresh(String connectionId) {
        if (config == null || !refreshing.add(connectionId)) {
            return;
        }
        reader.submit(() -> {
            boolean different = false;
            try {
                // Lettura e pubblicazione sotto lo stesso lucchetto di put: una rilettura
                // cominciata prima di una nota nuova non la sostituisce con quella vecchia.
                synchronized (ObjectNotes.class) {
                    NoteBook book = book(connectionId).orElseGet(NoteBook::new);
                    View old = views.put(connectionId, new View(book, System.currentTimeMillis()));
                    different = old == null ? !book.all(connectionId).isEmpty()
                            : !old.book().all(connectionId).equals(book.all(connectionId));
                }
            } finally {
                refreshing.remove(connectionId);
            }
            if (different) {
                changed();
            }
            return null;
        });
    }

    /** Le note in memoria restano visibili, ma la prossima richiesta le rilegge. */
    private static void expireViews() {
        views.replaceAll((id, view) -> new View(view.book(), 0));
    }

    /** Il testo della nota, o la stringa vuota. */
    public static String text(String connectionId, NoteKey key) {
        return get(connectionId, key).orElse("");
    }

    /** Tutte le note della connessione, in ordine. */
    public static synchronized NavigableMap<NoteKey, String> all(String connectionId) {
        return book(connectionId).map(b -> b.all(connectionId)).orElse(java.util.Collections.emptyNavigableMap());
    }

    /**
     * Scrive o toglie una nota. Rilegge il file subito prima, così non si
     * perdono le note arrivate nel frattempo (da Git o da un'altra finestra).
     *
     * @param text la nota in Markdown; vuota per toglierla
     * @return il file scritto
     */
    public static Path put(String connectionId, NoteKey key, String text) throws IOException {
        return put(connectionId, key, text, null);
    }

    /**
     * Come sopra, ma non copre una versione che chi scrive non ha visto.
     *
     * @param seen la nota da cui è partito chi scrive; {@code null} per scrivere comunque
     * @throws Changed se nel file c'è ora un'altra nota; il file resta com'è
     */
    static Path put(String connectionId, NoteKey key, String text, String seen) throws IOException {
        Path file;
        synchronized (ObjectNotes.class) {
            file = file(connectionId).orElseThrow(() -> new IOException("Note non inizializzate"));
            NoteBook book = NoteBook.read(file);
            if (seen != null) {
                String current = book.get(connectionId, key, caseSensitiveNames.test(connectionId)).orElse("");
                if (!current.equals(NoteBook.clean(seen)) && !current.equals(NoteBook.clean(text))) {
                    throw new Changed(current);
                }
            }
            book.put(connectionId, key, text);
            write(file, connectionId, book);
        }
        changed();
        return file;
    }

    /** Con il lucchetto di questa classe. */
    private static void write(Path file, String connectionId, NoteBook book) throws IOException {
        book.write(file);
        cache.put(file, new Cached(book, Files.getLastModifiedTime(file), System.currentTimeMillis()));
        // Le altre connessioni possono avere lo stesso file di progetto.
        expireViews();
        views.put(connectionId, new View(book, System.currentTimeMillis()));
    }

    /** Porta le note della connessione sui nomi nuovi; se non ne riguarda nessuna il file resta com'è. */
    static void rename(String connectionId, ObjectRename rename) throws IOException {
        synchronized (ObjectNotes.class) {
            Path file = file(connectionId).orElse(null);
            if (file == null) {
                return;
            }
            NoteBook book = NoteBook.read(file);
            if (!book.rename(connectionId, rename)) {
                return;
            }
            write(file, connectionId, book);
        }
        changed();
    }

    /** Come {@link #rename}, fuori dal thread che chiede e dopo le note scritte prima. */
    public static CompletableFuture<?> renaming(WriteBehind writes, String connectionId, ObjectRename rename) {
        return FileTurns.submit(writes, turns(), () -> {
            rename(connectionId, rename);
            return true;
        });
    }

    /** La nota nel file non è più quella da cui è partito chi scrive. */
    static final class Changed extends IOException {
        private static final long serialVersionUID = 1L;
        private final String current;

        Changed(String current) {
            super(I18n.t("notes.changed"));
            this.current = current;
        }

        /** La nota che c'è ora nel file; vuota se è stata tolta. */
        String current() {
            return current;
        }
    }

    /**
     * Ciò che serve alla finestra di una nota.
     *
     * @param text la nota in Markdown, vuota se non c'è
     * @param project la cartella del progetto che la tiene, se c'è
     */
    record Loaded(String text, Optional<Path> project) {}

    /**
     * La coda delle letture e scritture chieste dalle finestre: una sola per le
     * note locali e quelle dei progetti, così restano in ordine e per sceglierla
     * non si tocca il disco.
     */
    static Path turns() {
        Path dir = config;
        return dir == null ? Path.of(LOCAL_FILE) : dir.resolve(LOCAL_FILE);
    }

    /** Come {@link #text} e {@link #project}, fuori dal thread che chiede. */
    static CompletableFuture<Loaded> loading(WriteBehind writes, String connectionId, NoteKey key) {
        return FileTurns.submit(writes, turns(), () -> new Loaded(text(connectionId, key), project(connectionId)));
    }

    /** Come {@link #put(String, NoteKey, String, String)}, fuori dal thread che chiede; l'app alla chiusura lo aspetta. */
    static CompletableFuture<Path> saving(WriteBehind writes, String connectionId, NoteKey key, String text,
            String seen) {
        return FileTurns.submit(writes, turns(), () -> put(connectionId, key, text, seen));
    }

    /**
     * Le note di una connessione com'erano quando si sono lette: chi compone un
     * testo da più note le prende tutte dallo stesso momento, senza toccare il disco.
     */
    public static final class Snapshot {
        /** Nessuna nota. */
        public static final Snapshot NONE = new Snapshot("", new NoteBook(), false);

        private final String connectionId;
        private final boolean caseSensitive;
        /** Un quaderno letto non cambia più: {@link ObjectNotes#put} ne scrive un altro. */
        private final NoteBook book;

        private Snapshot(String connectionId, NoteBook book, boolean caseSensitive) {
            this.connectionId = connectionId;
            this.book = book;
            this.caseSensitive = caseSensitive;
        }

        /** Il testo della nota, o la stringa vuota. */
        public String text(NoteKey key) {
            return book.get(connectionId, key, caseSensitive).orElse("");
        }

        /** Vero se le note sono le stesse. */
        public boolean same(Snapshot other) {
            return caseSensitive == other.caseSensitive
                    && (book == other.book || book.all(connectionId).equals(other.book.all(other.connectionId)));
        }
    }

    /** Come {@link #text} per tutte le note di una connessione, sul thread che chiede. */
    public static synchronized Snapshot snapshot(String connectionId) {
        return new Snapshot(connectionId, book(connectionId).orElseGet(NoteBook::new),
                caseSensitiveNames.test(connectionId));
    }

    /**
     * Come {@link #snapshot}, fuori dal thread che chiede e dopo le note scritte
     * prima: per l'assistente, che non può accontentarsi di {@link #peek}.
     */
    public static CompletableFuture<Snapshot> reading(WriteBehind writes, String connectionId) {
        return FileTurns.submit(writes, turns(), () -> snapshot(connectionId));
    }

    /** Chiamato sul thread di chi cambia o rilegge le note: il navigator si ridisegna. */
    public static void onChange(Runnable listener) {
        listeners.add(listener);
    }

    /** Toglie un ascoltatore di {@link #onChange}: una finestra chiusa non resta in elenco. */
    public static void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    private static void changed() {
        for (Runnable r : listeners) {
            try {
                r.run();
            } catch (RuntimeException e) {
                LOG.warn("Aggiornamento dopo una nota non riuscito: {}", e.getMessage());
            }
        }
    }

    private static Optional<NoteBook> book(String connectionId) {
        Optional<Path> file = file(connectionId);
        if (file.isEmpty()) {
            return Optional.empty();
        }
        Path f = file.get();
        long now = System.currentTimeMillis();
        Cached c = cache.get(f);
        if (c != null && now - c.checked() < RECHECK_MILLIS) {
            return Optional.of(c.book());
        }
        try {
            FileTime modified = Files.isRegularFile(f) ? Files.getLastModifiedTime(f) : FileTime.fromMillis(0);
            if (c != null && c.modified().equals(modified)) {
                cache.put(f, new Cached(c.book(), modified, now));
                return Optional.of(c.book());
            }
            NoteBook book = NoteBook.read(f);
            cache.put(f, new Cached(book, modified, now));
            return Optional.of(book);
        } catch (IOException | RuntimeException e) {
            LOG.warn("Note in {} illeggibili: {}", f.getFileName(), e.getMessage());
            NoteBook empty = new NoteBook();
            cache.put(f, new Cached(empty, FileTime.fromMillis(-1), now));
            return Optional.of(empty);
        }
    }

    /** Per i test: dimentica la cache, così il file si rilegge subito. */
    static synchronized void forgetCache() {
        cache.clear();
        views.clear();
    }
}
