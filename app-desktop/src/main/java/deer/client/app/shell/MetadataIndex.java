package deer.client.app.shell;

import deer.client.app.AppContext;
import deer.client.app.features.MetadataSearchProvider;
import deer.client.app.features.SearchHit;
import deer.client.app.features.SearchProvider;
import deer.client.app.features.SearchQuery;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * I nomi di tabelle, viste e colonne delle connessioni, letti una volta e
 * tenuti in memoria: servono alla ricerca ovunque e ai suggerimenti del
 * mascheramento. Si leggono solo le connessioni già aperte, così cercare non
 * chiede mai una password; per le altre li legge chi lo chiede apposta
 * ({@link #load}).
 */
public final class MetadataIndex {
    /** Quanta memoria si conta per ogni oggetto, per tradurre lo spazio concesso in oggetti. */
    private static final int BYTES_PER_OBJECT = 100;
    private final Set<String> truncated = ConcurrentHashMap.newKeySet();
    private static final Map<AppContext, MetadataIndex> INDEXES = Collections.synchronizedMap(
            new java.util.WeakHashMap<>());

    private final AppContext app;
    private final Searcher searcher;
    private final Map<String, List<SearchHit>> hits = new ConcurrentHashMap<>();
    private final Map<String, Loading> loading = new ConcurrentHashMap<>();

    /** Chi cerca gli oggetti di una connessione: {@link MetadataSearchProvider}, o un finto nei test. */
    @FunctionalInterface
    interface Searcher {
        CompletableFuture<Void> search(ConnectionProfile profile, SearchQuery query, SearchProvider.Sink sink);
    }

    /** Una lettura in corso: {@link #invalidate()} la ferma e il suo risultato non entra. */
    private static final class Loading {
        final CompletableFuture<List<SearchHit>> result = new CompletableFuture<>();
        volatile boolean cancelled;

        void cancel() {
            cancelled = true;
            result.completeExceptionally(new CancellationException("indice dei metadati invalidato"));
        }
    }

    private MetadataIndex(AppContext app) {
        this(app, (profile, query, sink) -> new MetadataSearchProvider(app).search(profile, query, sink));
    }

    MetadataIndex(AppContext app, Searcher searcher) {
        this.app = app;
        this.searcher = searcher;
    }

    /** L'indice dell'applicazione. */
    public static MetadataIndex of(AppContext app) {
        return INDEXES.computeIfAbsent(app, MetadataIndex::new);
    }

    /** Dimentica i risultati del solo profilo che ha cambiato struttura. */
    public static void invalidate(AppContext app, String profileId) {
        MetadataIndex index = INDEXES.get(app);
        if (index != null) {
            index.invalidate(profileId);
        }
    }

    private int limit() {
        int megabytes = app == null || app.settings() == null
                ? deer.client.app.Settings.Connections.DEFAULT_CATALOG_INDEX_MEGABYTES
                : Math.max(1, app.settings().connections().catalogMegabytes());
        return megabytes * (1024 * 1024 / BYTES_PER_OBJECT);
    }

    /** Vero se degli oggetti di questa connessione ne sono stati lasciati fuori. */
    public boolean truncated(String profileId) {
        return truncated.contains(profileId);
    }

    /** Gli oggetti già letti di una connessione; vuoto se non sono ancora stati letti. */
    public List<SearchHit> cached(String profileId) {
        return hits.getOrDefault(profileId, List.of());
    }

    /** Gli oggetti già letti di tutte le connessioni. */
    public List<SearchHit> all() {
        List<SearchHit> out = new ArrayList<>();
        hits.values().forEach(out::addAll);
        return out;
    }

    /** Legge gli oggetti delle connessioni aperte che non ha ancora. */
    public List<CompletableFuture<?>> refreshOpen() {
        List<CompletableFuture<?>> reads = new ArrayList<>();
        for (ConnectionProfile p : app.connections().all()) {
            if (app.sessions().isOpen(p.id()) && !hits.containsKey(p.id())) {
                reads.add(load(p));
            }
        }
        return reads;
    }

    /**
     * Legge gli oggetti di una connessione, aprendola se serve (può chiedere la
     * password). Due richieste insieme condividono la stessa lettura. Se nel
     * frattempo arriva {@link #invalidate()}, la lettura si ferma e il future
     * finisce con una {@link CancellationException}.
     */
    public CompletableFuture<List<SearchHit>> load(ConnectionProfile profile) {
        String id = profile.id();
        Loading fresh = new Loading();
        Loading current = loading.putIfAbsent(id, fresh);
        if (current != null) {
            return current.result;
        }
        // La ricerca parte fuori da putIfAbsent: può finire subito, e chi finisce toglie la voce.
        List<SearchHit> found = Collections.synchronizedList(new ArrayList<>());
        SearchQuery query = new SearchQuery("*", Set.of(MetaKind.TABLE, MetaKind.VIEW, MetaKind.COLUMN), false,
                limit());
        int limit = query.limit();
        CompletableFuture<Void> search;
        try {
            search = searcher.search(profile, query, new SearchProvider.Sink() {
                @Override
                public boolean accept(SearchHit hit) {
                    if (fresh.cancelled) {
                        return false;
                    }
                    found.add(hit);
                    return found.size() < limit;
                }

                @Override
                public boolean cancelled() {
                    return fresh.cancelled;
                }
            });
        } catch (RuntimeException e) {
            search = CompletableFuture.failedFuture(e);
        }
        search.whenComplete((v, error) -> finish(id, fresh, found, error));
        return fresh.result;
    }

    /** Sotto lo stesso lucchetto di {@link #invalidate()}: un risultato vecchio non entra dopo. */
    private synchronized void finish(String id, Loading fresh, List<SearchHit> found, Throwable error) {
        loading.remove(id, fresh);
        if (fresh.cancelled) {
            fresh.result.completeExceptionally(new CancellationException("indice dei metadati invalidato"));
        } else if (error != null) {
            fresh.result.completeExceptionally(error);
        } else {
            List<SearchHit> copy = List.copyOf(found);
            hits.put(id, copy);
            if (copy.size() >= limit()) {
                truncated.add(id);
            } else {
                truncated.remove(id);
            }
            fresh.result.complete(copy);
        }
    }

    private synchronized void invalidate(String profileId) {
        hits.remove(profileId);
        Loading read = loading.remove(profileId);
        if (read != null) {
            read.cancel();
        }
    }

    /**
     * Dimentica tutto: le connessioni sono cambiate. Le letture in corso si
     * fermano (la ricerca vede {@link SearchProvider.Sink#cancelled()}) e ciò
     * che hanno trovato non entra nell'indice.
     */
    public synchronized void invalidate() {
        for (var it = loading.values().iterator(); it.hasNext();) {
            Loading l = it.next();
            it.remove();
            l.cancel();
        }
        hits.clear();
    }

    /** I nomi delle colonne letti per una connessione, come {@code tabella.colonna}. */
    public List<String> columnNames(String profileId) {
        List<String> out = new ArrayList<>();
        for (SearchHit h : cached(profileId)) {
            if (h.kind() == MetaKind.COLUMN) {
                out.add((h.node().table() == null ? "" : h.node().table() + ".") + h.name());
            }
        }
        return out;
    }
}
