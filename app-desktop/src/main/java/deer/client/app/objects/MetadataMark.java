package deer.client.app.objects;

import deer.client.app.AppContext;
import deer.client.engine.MetadataCache;
import java.lang.ref.WeakReference;

/**
 * Il punto a cui erano i metadati condivisi di una connessione quando una scheda li ha letti. Dopo
 * «Aggiorna» nel navigator o un DDL dell'app il punto è passato, e la scheda può mostrare una
 * tabella che non c'è più, o che ora è un'altra.
 */
final class MetadataMark {
    private final AppContext app;
    private final String profileId;
    /** Una connessione chiusa e riaperta ha una cache nuova, che riparte da zero. */
    private final WeakReference<MetadataCache> cache;
    private final long generation;

    private MetadataMark(AppContext app, String profileId, MetadataCache cache) {
        this.app = app;
        this.profileId = profileId;
        this.cache = new WeakReference<>(cache);
        this.generation = cache.generation();
    }

    static MetadataMark now(AppContext app, String profileId) {
        return new MetadataMark(app, profileId, app.sessions().metadataCache(profileId));
    }

    /** Vero se da allora i metadati della connessione sono stati dimenticati, tutti o in parte. */
    boolean passed() {
        MetadataCache now = app.sessions().metadataCache(profileId);
        return now != cache.get() || now.generation() != generation;
    }
}
