package deer.client.app.objects;

import deer.client.app.save.WriteBehind;
import deer.client.core.JsonFileStore;
import deer.client.db.MetaNode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Ciò che il navigator ricorda tra un avvio e l'altro, in
 * {@code navigator.json} nella cartella di configurazione: i segnalibri
 * sugli oggetti e i filtri di schemi e tabelle di ogni connessione. Il file
 * non contiene credenziali: solo l'identificatore del profilo e i nomi.
 *
 * <p>I metodi con {@code Later} cambiano la memoria subito e scrivono il file
 * fuori dal thread che chiede, con lo stato più recente: un file fermo
 * non accumula scritture. Gli altri aspettano che il file sia scritto.
 *
 * <p>Il lucchetto dell'oggetto protegge solo la memoria: il file si scrive
 * senza tenerlo, così un file fermo non ferma chi legge.
 */
public final class NavigatorStore {
    private static final Logger LOG = LoggerFactory.getLogger(NavigatorStore.class);
    /** Il nome del file nella cartella di configurazione. */
    public static final String FILE_NAME = "navigator.json";

    /**
     * Un segnalibro: un oggetto di una connessione.
     *
     * @param profileId identificatore del profilo della connessione
     * @param node l'oggetto
     */
    public record Bookmark(String profileId, MetaNode node) {
        /** Conserva l'identità dell'oggetto prima di togliere il dettaglio. */
        public Bookmark {
            Objects.requireNonNull(profileId, "profileId");
            Objects.requireNonNull(node, "node");
            node = new MetaNode(node.kind(), node.name(), node.catalog(), node.schema(), objectTable(node),
                    node.folderOf(), "", node.leaf(), node.parentSchema());
        }

        /** Vero se il segnalibro indica lo stesso oggetto, a prescindere dal dettaglio mostrato. */
        public boolean sameObject(String profile, MetaNode other) {
            return profileId.equals(profile) && sameObject(node, other);
        }

        /** Vero se i due nodi indicano lo stesso oggetto: tipo, catalogo, schema, tabella e nome. */
        public static boolean sameObject(MetaNode a, MetaNode b) {
            return a.kind() == b.kind() && Objects.equals(a.name(), b.name()) && Objects.equals(blank(a.catalog()),
                    blank(b.catalog())) && Objects.equals(blank(a.schema()), blank(b.schema()))
                    && Objects.equals(blank(objectTable(a)), blank(objectTable(b)));
        }

        private static String objectTable(MetaNode node) {
            return node.table() == null ? node.triggerTable() : node.table();
        }

        private static String blank(String s) {
            return s == null || s.isEmpty() ? null : s;
        }
    }

    /**
     * Il contenuto del file.
     *
     * @param bookmarks i segnalibri, nell'ordine in cui sono stati aggiunti
     * @param filters i filtri per identificatore di profilo
     */
    public record Data(List<Bookmark> bookmarks, Map<String, ConnectionFilter> filters) {
        /** Sostituisce le parti mancanti con collezioni vuote. */
        public Data {
            bookmarks = bookmarks == null ? List.of() : List.copyOf(bookmarks);
            filters = filters == null ? Map.of() : Map.copyOf(filters);
        }
    }

    /** Come si scrive il file: le prove lo fermano o lo fanno fallire. */
    @FunctionalInterface
    interface Disk {
        void write(JsonFileStore<Data> file, Data data) throws IOException;
    }

    private final JsonFileStore<Data> file;
    private final Disk disk;
    /** Le scritture del file, una alla volta. Chi lo tiene può prendere il lucchetto dell'oggetto, mai il contrario. */
    private final Object writing = new Object();
    private static final Map<Path, NavigatorStore> OPEN = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Il file della cartella di configurazione, letto una volta sola: chi lo
     * apre più volte riceve lo stesso oggetto, così due finestre non si
     * sovrascrivono a vicenda.
     */
    public static NavigatorStore open(Path configDirectory) {
        return OPEN.computeIfAbsent(configDirectory.resolve(FILE_NAME).toAbsolutePath().normalize(), NavigatorStore::new);
    }

    private final List<Bookmark> bookmarks = new ArrayList<>();
    private final List<Runnable> bookmarkRenameListeners = new CopyOnWriteArrayList<>();
    private final Map<String, ConnectionFilter> filters = new LinkedHashMap<>();
    /** Da quando qualcuno scrive con un {@code Later}, tutte le scritture passano di qui. */
    private WriteBehind writes;

    /** Legge il file, se c'è; un file illeggibile vale come vuoto e non si sovrascrive finché non cambia qualcosa. */
    public NavigatorStore(Path file) {
        this(file, JsonFileStore::write);
    }

    NavigatorStore(Path file, Disk disk) {
        this.disk = disk;
        this.file = new JsonFileStore<>(file, Data.class);
        try {
            this.file.read().ifPresent(d -> {
                bookmarks.addAll(d.bookmarks());
                filters.putAll(d.filters());
            });
        } catch (IOException | RuntimeException e) {
            LOG.warn("{} illeggibile, si riparte senza segnalibri e filtri: {}", file, e.getMessage());
        }
    }

    /** Il percorso del file. */
    public Path file() {
        return file.file();
    }

    /** I segnalibri, nell'ordine in cui sono stati aggiunti. */
    public synchronized List<Bookmark> bookmarks() {
        return List.copyOf(bookmarks);
    }

    /** Vero se l'oggetto ha un segnalibro. */
    public synchronized boolean isBookmarked(String profileId, MetaNode node) {
        return bookmarks.stream().anyMatch(b -> b.sameObject(profileId, node));
    }

    /** Aggiunge un segnalibro, se l'oggetto non ne ha già uno, e salva. */
    public void addBookmark(String profileId, MetaNode node) throws IOException {
        await(change(() -> add(profileId, node)));
    }

    /** Come {@link #addBookmark}, senza aspettare il file. */
    public synchronized CompletableFuture<?> addBookmarkLater(WriteBehind writes, String profileId, MetaNode node) {
        this.writes = writes;
        return change(() -> add(profileId, node));
    }

    /**
     * Aggiunge i segnalibri che mancano con una modifica sola, senza aspettare
     * il file: l'esito è quello della scrittura di tutta la selezione.
     */
    public synchronized CompletableFuture<?> addBookmarksLater(WriteBehind writes, List<Bookmark> items) {
        this.writes = writes;
        return change(() -> {
            boolean changed = false;
            for (Bookmark b : items) {
                changed |= add(b.profileId(), b.node());
            }
            return changed;
        });
    }

    /** Toglie il segnalibro dell'oggetto, se c'è, e salva. */
    public void removeBookmark(String profileId, MetaNode node) throws IOException {
        await(change(() -> remove(profileId, node)));
    }

    /** Come {@link #removeBookmark}, senza aspettare il file. */
    public synchronized CompletableFuture<?> removeBookmarkLater(WriteBehind writes, String profileId,
            MetaNode node) {
        this.writes = writes;
        return change(() -> remove(profileId, node));
    }

    /** Una voce prima e dopo la rinomina, conservata per l'eventuale annullamento. */
    record BookmarkMove(int index, Bookmark before, Bookmark after, boolean joined) {}

    record BookmarkRename(List<BookmarkMove> moves, CompletableFuture<?> saved) {}

    /** Ascolta le rinomine dei segnalibri sul thread JavaFX. */
    public void onBookmarkRename(Runnable listener) {
        bookmarkRenameListeners.add(listener);
    }

    public void removeBookmarkRenameListener(Runnable listener) {
        bookmarkRenameListeners.remove(listener);
    }

    /** Aggiorna subito la memoria e mette in coda una sola scrittura. */
    BookmarkRename renameBookmarks(WriteBehind writes, String profileId, UnaryOperator<MetaNode> rename) {
        List<BookmarkMove> moves = new ArrayList<>();
        CompletableFuture<?> saved;
        synchronized (this) {
            this.writes = writes;
            saved = change(() -> {
                List<Bookmark> updated = new ArrayList<>(bookmarks.size());
                List<Bookmark> unchanged = new ArrayList<>();
                for (Bookmark old : bookmarks) {
                    MetaNode node = old.profileId().equals(profileId) ? rename.apply(old.node()) : old.node();
                    if (node.equals(old.node())) {
                        unchanged.add(old);
                        updated.add(old);
                    } else {
                        updated.add(new Bookmark(profileId, node));
                    }
                }
                for (int i = bookmarks.size() - 1; i >= 0; i--) {
                    Bookmark old = bookmarks.get(i);
                    Bookmark next = updated.get(i);
                    if (old == next) {
                        continue;
                    }
                    Bookmark existing = unchanged.stream().filter(b -> b.sameObject(profileId, next.node()))
                            .findFirst().orElse(null);
                    if (existing == null) {
                        bookmarks.set(i, next);
                        moves.add(new BookmarkMove(i, old, next, false));
                    } else {
                        bookmarks.remove(i);
                        moves.add(new BookmarkMove(i, old, existing, true));
                    }
                }
                return !moves.isEmpty();
            });
        }
        if (!moves.isEmpty()) {
            bookmarkRenameListeners.forEach(Runnable::run);
        }
        return new BookmarkRename(List.copyOf(moves), saved);
    }

    /** Ripristina le voci ancora presenti dopo una rinomina annullata. */
    CompletableFuture<?> undoBookmarkRename(WriteBehind writes, BookmarkRename rename) {
        if (rename.moves().isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<?> saved;
        synchronized (this) {
            this.writes = writes;
            saved = change(() -> {
                boolean changed = false;
                for (BookmarkMove move : rename.moves().reversed()) {
                    int current = bookmarks.indexOf(move.after());
                    if (current < 0 || bookmarks.get(current) != move.after()) {
                        continue;
                    }
                    if (!move.joined()) {
                        bookmarks.remove(current);
                    }
                    if (!isBookmarked(move.before().profileId(), move.before().node())) {
                        int index = move.joined() ? Math.min(move.index(), bookmarks.size()) : current;
                        bookmarks.add(index, move.before());
                    }
                    changed = true;
                }
                return changed;
            });
        }
        bookmarkRenameListeners.forEach(Runnable::run);
        return saved;
    }

    /** Toglie i segnalibri e il filtro di una connessione eliminata, e salva. */
    public void forgetProfile(String profileId) throws IOException {
        await(change(() -> {
            boolean changed = bookmarks.removeIf(b -> b.profileId().equals(profileId));
            changed |= filters.remove(profileId) != null;
            return changed;
        }));
    }

    /** Il filtro della connessione, {@link ConnectionFilter#NONE} se non ne ha. */
    public synchronized ConnectionFilter filter(String profileId) {
        return filters.getOrDefault(profileId, ConnectionFilter.NONE);
    }

    /** Imposta il filtro della connessione (uno vuoto lo toglie) e salva. */
    public void setFilter(String profileId, ConnectionFilter filter) throws IOException {
        await(change(() -> put(profileId, filter)));
    }

    /** Come {@link #setFilter}, senza aspettare il file. */
    public synchronized CompletableFuture<?> setFilterLater(WriteBehind writes, String profileId,
            ConnectionFilter filter) {
        this.writes = writes;
        return change(() -> put(profileId, filter));
    }

    private boolean add(String profileId, MetaNode node) {
        if (isBookmarked(profileId, node)) {
            return false;
        }
        return bookmarks.add(new Bookmark(profileId, node));
    }

    private boolean remove(String profileId, MetaNode node) {
        return bookmarks.removeIf(b -> b.sameObject(profileId, node));
    }

    private boolean put(String profileId, ConnectionFilter filter) {
        if (filter == null || filter.isEmpty()) {
            filters.remove(profileId);
        } else {
            filters.put(profileId, filter);
        }
        return true;
    }

    /**
     * Cambia la memoria sotto il lucchetto dell'oggetto e, se serve, scrive il
     * file fuori. Senza {@code writes} scrive subito, nel filo di chi chiede.
     */
    private CompletableFuture<?> change(BooleanSupplier edit) {
        synchronized (this) {
            if (!edit.getAsBoolean()) {
                return CompletableFuture.completedFuture(null);
            }
            if (writes != null) {
                return writes.save(file.file(), snapshot(), old -> persist());
            }
        }
        try {
            persist();
            return CompletableFuture.completedFuture(null);
        } catch (IOException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private synchronized Data snapshot() {
        return new Data(bookmarks, filters);
    }

    /**
     * Scrive lo stato di adesso: lo si copia dopo aver avuto il turno, quindi
     * una scrittura successiva non rimette sul file uno stato più vecchio.
     */
    private boolean persist() throws IOException {
        synchronized (writing) {
            disk.write(file, snapshot());
        }
        return true;
    }

    /** Fuori da ogni lucchetto: una scrittura ferma non deve fermare chi legge. */
    private static void await(CompletableFuture<?> written) throws IOException {
        try {
            written.join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof IOException io) {
                throw io;
            }
            throw e;
        }
    }
}
